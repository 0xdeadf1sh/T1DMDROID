package com.polyphemus.analyze.client

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import java.io.IOException
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest

class PolyphemusApiTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private var offline = false
    private var token: BoundToken? = null
    private var cleartextHost: String? = null

    @Before
    fun start() {
        server = MockWebServer()
        server.start()
        cleartextHost = server.hostName.lowercase()
        token = BoundToken(originOf(server.url("/").toString())!!, TOKEN)
    }

    @After
    fun stop() = server.shutdown()

    private fun api(url: String = server.url("/").toString()) = PolyphemusApi(
        config = { ServerConfig(url, cleartextHost) },
        token = { token },
        offline = { offline },
        io = Dispatchers.Unconfined,
    )

    private fun json(code: Int, body: String) = MockResponse().setResponseCode(code).setBody(body).setHeader("Content-Type", "application/json")

    private suspend fun refused(block: suspend () -> Unit): RefusedException.Reason {
        try {
            block()
        } catch (e: RefusedException) {
            return e.reason
        }
        fail("not refused")
        error("unreachable")
    }

    @Test
    fun `redeem posts the code without a token and returns the new one`() = runTest {
        server.enqueue(json(200, """{"token":"$TOKEN","jobs_left":5}"""))
        val r = api().redeem("123456")
        assertEquals(TOKEN, r.token)
        assertEquals(5, r.jobsLeft)
        assertEquals(originOf(server.url("/").toString()), r.origin)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/v1/redeem", req.path)
        assertEquals("""{"code":"123456"}""", req.body.readUtf8())
        assertEquals(null, req.getHeader("Authorization"))
    }

    @Test
    fun `error bodies surface their code`() = runTest {
        server.enqueue(json(403, """{"error":"bad_code","detail":"no"}"""))
        try {
            api().redeem("000000")
            fail()
        } catch (e: ApiException) {
            assertEquals(403, e.status)
            assertEquals("bad_code", e.code)
            assertEquals("", e.serverMessage)
        }
        server.enqueue(json(503, """{"error":"maintenance","detail":"x","message":" Down for maintenance until 14:00 "}"""))
        try {
            api().redeem("000000")
            fail()
        } catch (e: ApiException) {
            assertEquals("maintenance", e.code)
            assertEquals("Down for maintenance until 14:00", e.serverMessage)
        }
    }

    @Test
    fun `a server message loses control, format and bidi characters and is cut on code points`() {
        assertEquals("a b c", PolyphemusApi.cleanMessage("  a\n\n\tb c\u0000 "))
        assertEquals("evil.example", PolyphemusApi.cleanMessage("‮evil​.example⁦"))
        assertEquals("", PolyphemusApi.cleanMessage("‮\u0007 \n"))
        val emoji = "😀"
        val cut = PolyphemusApi.cleanMessage(emoji.repeat(PolyphemusApi.MESSAGE_MAX + 5))
        assertEquals(emoji.repeat(PolyphemusApi.MESSAGE_MAX), cut)
        val longer = "x".repeat(PolyphemusApi.MESSAGE_MAX - 1) + emoji + "y"
        assertEquals("x".repeat(PolyphemusApi.MESSAGE_MAX - 1) + emoji, PolyphemusApi.cleanMessage(longer))
    }

    @Test
    fun `a stored address with userinfo, query or fragment sends nothing`() = runTest {
        for (bad in listOf("https://trusted.example@evil.example", "https://host.example/?x", "https://host.example#a")) {
            val reason = refused { PolyphemusApi({ ServerConfig(bad) }, { token }, { false }).redeem("123456") }
            assertEquals(bad, RefusedException.Reason.BAD_URL, reason)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `offline, switch off, plain http and missing token send nothing`() = runTest {
        offline = true
        assertEquals(RefusedException.Reason.OFFLINE, refused { api().me() })
        offline = false
        assertEquals(RefusedException.Reason.OFF, refused { PolyphemusApi({ null }, { token }, { false }).me() })
        cleartextHost = null
        assertEquals(RefusedException.Reason.CLEARTEXT, refused { api().me() })
        cleartextHost = "some.other.host"
        assertEquals(RefusedException.Reason.CLEARTEXT, refused { api().me() })
        cleartextHost = server.hostName.lowercase()
        token = null
        assertEquals(RefusedException.Reason.NO_TOKEN, refused { api().me() })
        assertEquals(RefusedException.Reason.NO_SERVER, refused { api(" ").me() })
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `the token goes only to the origin it was redeemed against`() = runTest {
        val other = MockWebServer().apply { start() }
        try {
            val elsewhere = other.url("/").toString()
            assertEquals(RefusedException.Reason.ORIGIN, refused { api(elsewhere).me() })
            assertEquals(RefusedException.Reason.ORIGIN, refused { api(elsewhere).deleteKeys() })
            token = BoundToken("", TOKEN)
            assertEquals(RefusedException.Reason.ORIGIN, refused { api().me() })
            assertEquals(0, other.requestCount)
            assertEquals(0, server.requestCount)
        } finally {
            other.shutdown()
        }
    }

    @Test
    fun `origins and stored tokens`() {
        assertEquals("https://a.example:443", originOf("HTTPS://A.example/x/"))
        assertEquals("https://a.example:8443", originOf("https://a.example:8443"))
        assertEquals("http://a.example:80", originOf(" http://a.example "))
        assertEquals(null, originOf("ftp://a.example"))
        assertEquals(null, originOf(null))
        val t = BoundToken("https://a.example:443", TOKEN)
        assertEquals(t, BoundToken.parse(t.encode()))
        assertEquals(BoundToken("", TOKEN), BoundToken.parse(TOKEN))
        assertEquals(null, BoundToken.parse(" "))
    }

    @Test
    fun `Retry-After seconds reach the exception`() = runTest {
        server.enqueue(json(429, """{"error":"too_many_pending","detail":""}""").setHeader("Retry-After", "120"))
        try {
            api().commitKeys(KID, "q128")
            fail()
        } catch (e: ApiException) {
            assertEquals(120L, e.retryAfterS)
        }
        assertEquals(30L, PolyphemusApi.retryAfterSeconds(" 30 "))
        assertEquals(null, PolyphemusApi.retryAfterSeconds("Wed, 21 Oct 2026 07:28:00 GMT"))
        assertEquals(null, PolyphemusApi.retryAfterSeconds("-1"))
    }

    @Test
    fun `only the commit waits past the client's read timeout`() = runBlocking {
        val short = PolyphemusApi.defaultClient().newBuilder().readTimeout(300, java.util.concurrent.TimeUnit.MILLISECONDS).build()
        val a = PolyphemusApi({ ServerConfig(server.url("/").toString(), cleartextHost) }, { token }, { offline }, client = short)
        val slow = { body: String -> json(200, body).setHeadersDelay(800, java.util.concurrent.TimeUnit.MILLISECONDS) }
        server.enqueue(slow("""{"keys":"ready"}"""))
        server.enqueue(slow("""{"jobs_left":4,"jobs_done":1,"keys":"ready"}"""))
        assertEquals("ready", a.commitKeys(KID, "q128").keys)
        try {
            a.me()
            fail("me must keep the short timeout")
        } catch (_: IOException) {
        }
    }

    @Test
    fun `me and models carry the bearer token`() = runTest {
        server.enqueue(json(200, """{"jobs_left":4,"jobs_done":1,"keys":"ready","param_set":"q192"}"""))
        server.enqueue(
            json(
                200,
                """{"param_sets":[{"id":"q128","security":"HEStd_128_quantum","ring_dim":16384,"depth":3,
                    "scale_bits":45,"first_mod_bits":60,"slots":8192},
                  {"id":"q256","security":"HEStd_256_quantum","ring_dim":32768,"depth":3,
                    "scale_bits":45,"first_mod_bits":60,"slots":8192}],
                  "models":[{"id":"face","contract":"face-v2.1","available":true,"param_sets":["q128","q256"],
                  "files":[{"name":"heads_packed.json","size":3,"sha256":"ABC"}]},
                  {"id":"skin","contract":"2","available":false,"param_sets":[],"files":[]}]}""",
            ),
        )
        val a = api()
        assertEquals(Me(4, 1, "ready", null, false, paramSet = "q192"), a.me())
        val manifest = a.models()
        assertEquals(listOf(ParamSetInfo("q128", 16384), ParamSetInfo("q256", 32768)), manifest.paramSets)
        val m = manifest.models
        assertEquals(2, m.size)
        assertTrue(m[0].available)
        assertEquals(listOf("q128", "q256"), m[0].paramSets)
        assertEquals(ModelFile("heads_packed.json", 3, "abc"), m[0].files[0])
        assertFalse(m[1].available)
        assertEquals(emptyList<String>(), m[1].paramSets)
        assertEquals("Bearer $TOKEN", server.takeRequest().getHeader("Authorization"))
        assertEquals("/v1/models", server.takeRequest().path)
    }

    @Test
    fun `download verifies size and sha256`() = runTest {
        val bytes = "hello pack".toByteArray()
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()
        val dest = tmp.newFolder().resolve("heads_packed.json")
        server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
        var last = 0L
        api().download("face", ModelFile("heads_packed.json", bytes.size.toLong(), sha), dest) { n, _ -> last = n }
        assertArrayEquals(bytes, dest.readBytes())
        assertEquals(bytes.size.toLong(), last)
        assertEquals("/v1/models/face/heads_packed.json", server.takeRequest().path)

        server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
        val bad = dest.resolveSibling("other.bin")
        try {
            api().download("face", ModelFile("other.bin", bytes.size.toLong(), "00".repeat(32)), bad)
            fail()
        } catch (_: IntegrityException) {
        }
        assertFalse(bad.exists())
        assertFalse(dest.resolveSibling("other.bin.part").exists())
        assertEquals(RefusedException.Reason.BAD_NAME, refused { api().download("face", ModelFile("../x", 1, sha), bad) })
    }

    @Test
    fun `key part streams the file as octet-stream`() = runTest {
        val f = tmp.newFile("rot.key").apply { writeBytes(ByteArray(700_000) { it.toByte() }) }
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(json(200, """{"keys":"ready"}"""))
        var sent = 0L
        val a = api()
        a.putKey("rot", f) { s, _ -> sent = s }
        assertEquals(Commit("ready", null, false), a.commitKeys(KID, "q128"))
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/v1/keys/rot", put.path)
        assertEquals("application/octet-stream", put.getHeader("Content-Type"))
        assertEquals(700_000L, put.bodySize)
        assertEquals(700_000L, sent)
        assertEquals("/v1/keys/commit?set=q128&id=$KID", server.takeRequest().path)
        assertEquals(RefusedException.Reason.BAD_NAME, refused { a.putKey("secret", f) })
    }

    @Test
    fun `rot is refused locally above 384 MiB only`() = runTest {
        assertEquals(402_653_184L, PolyphemusApi.KEY_LIMITS.getValue("rot"))
        val big = tmp.newFile("rot.key").apply {
            java.io.RandomAccessFile(this, "rw").use { it.setLength(402_653_185L) }
        }
        assertEquals(RefusedException.Reason.TOO_LARGE, refused { api().putKey("rot", big) })
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `job round trip`() = runTest {
        val id = "0123456789abcdef0123456789abcdef"
        server.enqueue(json(202, """{"id":"$id"}"""))
        server.enqueue(json(200, """{"id":"$id","model":"face","state":"running","error":null}""").setHeader("Retry-After", "2"))
        server.enqueue(MockResponse().setBody(Buffer().write(byteArrayOf(1, 2, 3))))
        server.enqueue(MockResponse().setResponseCode(204))
        val a = api()
        assertEquals(id, a.submit("face", "q128", ByteArray(1000)))
        val st = a.job(id, 99)
        assertEquals("running", st.state)
        assertEquals(2L, st.retryAfterS)
        assertFalse(st.finished)
        assertArrayEquals(byteArrayOf(1, 2, 3), a.result(id))
        a.deleteJob(id)
        val post = server.takeRequest()
        assertEquals("/v1/jobs?model=face", post.path)
        assertEquals(1000L, post.bodySize)
        assertEquals("/v1/jobs/$id?wait=30", server.takeRequest().path)
        assertEquals("/v1/jobs/$id/result", server.takeRequest().path)
        assertEquals("DELETE", server.takeRequest().method)
        assertEquals(RefusedException.Reason.TOO_LARGE, refused { a.submit("face", "q128", ByteArray(1_572_865)) })
    }

    @Test
    fun `the ciphertext limit follows the key set's parameter set`() = runTest {
        val id = "0123456789abcdef0123456789abcdef"
        server.enqueue(json(202, """{"id":"$id"}"""))
        val a = api()
        assertEquals(id, a.submit("eye", "q256", ByteArray(2_100_000)))
        assertEquals(RefusedException.Reason.TOO_LARGE, refused { a.submit("eye", "q192", ByteArray(3_145_729)) })
        assertEquals(RefusedException.Reason.TOO_LARGE, refused { a.submit("eye", "q128", ByteArray(2_100_000)) })
        assertEquals(RefusedException.Reason.BAD_NAME, refused { a.submit("eye", "q999", ByteArray(10)) })
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `redirects are not followed`() = runTest {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://elsewhere.example/v1/me"))
        try {
            api().me()
            fail()
        } catch (e: ApiException) {
            assertEquals(302, e.status)
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a POST whose response is lost is not sent again`() = runTest {
        val id = "0123456789abcdef0123456789abcdef"
        server.enqueue(json(200, """{"jobs_left":4,"jobs_done":1,"keys":"ready"}"""))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(json(202, """{"id":"$id"}"""))
        val a = api()
        a.me()
        try {
            a.submit("face", "q128", ByteArray(1000))
            fail("a lost 202 must surface, not be retried")
        } catch (_: IOException) {
        }
        assertEquals(2, server.requestCount)
        assertFalse(PolyphemusApi.defaultClient().retryOnConnectionFailure)
    }

    private fun ioApi() = PolyphemusApi({ ServerConfig(server.url("/").toString(), cleartextHost) }, { token }, { offline })

    @Test
    fun `cancelling the coroutine stops a key upload at the next chunk`() = runBlocking {
        val f = tmp.newFile("rot.key").apply { writeBytes(ByteArray(9_000_000)) }
        server.enqueue(MockResponse().setResponseCode(204))
        var sent = 0L
        val job = launch(Dispatchers.IO) {
            ioApi().putKey("rot", f) { s, _ ->
                sent = s
                cancel()
            }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(256L * 1024, sent)
    }

    @Test
    fun `turning Offline on mid-upload stops it with the refusal`() = runBlocking {
        val f = tmp.newFile("rot.key").apply { writeBytes(ByteArray(9_000_000)) }
        server.enqueue(MockResponse().setResponseCode(204))
        var sent = 0L
        val reason = withContext(Dispatchers.IO) {
            try {
                ioApi().putKey("rot", f) { s, _ ->
                    sent = s
                    offline = true
                }
                null
            } catch (e: RefusedException) {
                e.reason
            }
        }
        assertEquals(RefusedException.Reason.OFFLINE, reason)
        assertEquals(PolyphemusApi.GATE_BYTES, sent)
    }

    @Test
    fun `commit sends the set and key set id and both replies carry keys_id`() = runTest {
        server.enqueue(json(200, """{"keys":"ready","keys_id":"$KID","param_set":"q256"}"""))
        server.enqueue(json(200, """{"jobs_left":4,"jobs_done":1,"keys":"ready","keys_id":"$KID","param_set":"q256"}"""))
        server.enqueue(json(200, """{"jobs_left":4,"jobs_done":1,"keys":"none","keys_id":null,"param_set":null,"committing":true}"""))
        val a = api()
        assertEquals(Commit("ready", KID, true, "q256"), a.commitKeys(KID, "q256"))
        assertEquals(Me(4, 1, "ready", KID, true, committing = false, paramSet = "q256"), a.me())
        assertEquals(Me(4, 1, "none", null, true, committing = true), a.me())
        val commit = server.takeRequest()
        assertEquals("POST", commit.method)
        assertEquals("/v1/keys/commit?set=q256&id=$KID", commit.path)
        try {
            a.commitKeys("XYZ", "q128")
            fail("a malformed id must not be sent")
        } catch (_: IllegalArgumentException) {
        }
        assertEquals(RefusedException.Reason.BAD_NAME, refused { a.commitKeys(KID, "q1&x=2") })
        assertEquals(3, server.requestCount)
        server.enqueue(json(200, """{"jobs_left":4,"jobs_done":1,"keys":"ready"}"""))
        assertEquals(Me(4, 1, "ready", null, false, committing = false), a.me())
    }

    private companion object {
        val TOKEN = "ab".repeat(32)
        val KID = "0f".repeat(16)
    }
}
