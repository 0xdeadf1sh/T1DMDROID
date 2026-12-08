package com.t1dm.analyze

import com.t1dm.analyze.client.PolyphemusApi
import com.t1dm.analyze.client.toHex
import com.t1dm.analyze.store.AnalyzeFiles
import com.t1dm.analyze.store.Sealer
import com.t1dm.fhe.CkksClient
import com.t1dm.sync.InMemoryTokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.Collections

class AnalyzeSetupTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())
    @Volatile private var keys = "none"
    @Volatile private var failRotOnce = false
    private val kv = HashMap<String, String>()
    private val pack = mapOf(
        "heads_packed.json" to javaClass.getResource("/face/heads_packed.json")!!.readBytes(),
        "heads_packed.hdr" to javaClass.getResource("/face/heads_packed.hdr")!!.readBytes(),
        "embedder_qat_int8.pte" to "not a real program".toByteArray(),
    )

    private class FakeFhe : CkksClient {
        var others: List<File> = emptyList()
        override fun keygen(clientDir: File, serverDir: File, primaryLayout: File, otherLayouts: List<File>): ByteArray {
            others = otherLayouts
            listOf("cc.bin", "public.key").forEach { File(clientDir, it).writeText(it) }
            primaryLayout.copyTo(File(clientDir, "layout.txt"), overwrite = true)
            listOf("cc.bin", "mult.key", "rot.key").forEach { File(serverDir, it).writeText("server $it") }
            return byteArrayOf(7, 7, 7)
        }
        override fun encrypt(clientDir: File, layout: File, contract: String, x: DoubleArray) = ByteArray(0)
        override fun decrypt(clientDir: File, secretKey: ByteArray, ciphertext: ByteArray, outputs: Int) = DoubleArray(outputs)
        override fun rotationIndices(layout: File) = IntArray(0)
    }

    private object XorSealer : Sealer {
        override fun seal(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5a).toByte() }
        override fun open(sealed: ByteArray) = seal(sealed)
        override fun destroy() = Unit
    }

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!
                seen += "${request.method} $path"
                fun json(s: String) = MockResponse().setBody(s).setHeader("Content-Type", "application/json")
                return when {
                    path == "/v1/me" -> json("""{"jobs_left":5,"jobs_done":0,"keys":"$keys"}""")
                    path == "/v1/models" -> json(manifest())
                    path.startsWith("/v1/models/face/") -> MockResponse().setBody(Buffer().write(pack.getValue(path.substringAfterLast('/'))))
                    path == "/v1/keys/rot" && failRotOnce -> {
                        failRotOnce = false
                        MockResponse().setResponseCode(502).setBody("""{"error":"fast_down","detail":""}""")
                    }
                    path.startsWith("/v1/keys/") && request.method == "PUT" -> { keys = "uploading"; MockResponse().setResponseCode(204) }
                    path == "/v1/keys/commit" -> { keys = "ready"; json("""{"keys":"ready"}""") }
                    else -> MockResponse().setResponseCode(404).setBody("""{"error":"not_found","detail":""}""")
                }
            }
        }
        server.start()
        kv[AnalyzeKeys.ENABLED] = "1"
        kv[AnalyzeKeys.URL] = server.url("/").toString()
        kv[AnalyzeKeys.CLEARTEXT_HOST] = server.hostName.lowercase()
    }

    @After
    fun stop() = server.shutdown()

    private fun manifest(): String {
        val files = pack.entries.joinToString(",") { (n, b) ->
            """{"name":"$n","size":${b.size},"sha256":"${MessageDigest.getInstance("SHA-256").digest(b).toHex()}"}"""
        }
        return """{"models":[{"id":"face","contract":"face-v2.1","available":true,"files":[$files]},
            {"id":"tongue","contract":"2","available":false,"files":[]}]}"""
    }

    private fun controller(files: AnalyzeFiles, fhe: CkksClient, offline: Boolean = false): AnalyzeController {
        val settings = AnalyzeSettings({ kv[it] }, { k, v, _ -> kv[k] = v })
        return AnalyzeController(
            files = files,
            api = PolyphemusApi({ settings.server() }, { "ab".repeat(32) }, { offline }),
            settings = settings,
            tokens = InMemoryTokenStore(mapOf(AnalyzeKeys.TOKEN_ID to "ab".repeat(32))),
            sealer = XorSealer,
            fhe = fhe,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            unmetered = { true },
            landmarks = { error("no landmarks in a setup test") },
        )
    }

    @Test
    fun `setup downloads the pack, generates one key set, uploads three parts and commits`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val fhe = FakeFhe()
        val c = controller(files, fhe)
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        val s = c.state.value
        assertEquals(null, s.error)
        assertEquals(Keys.READY, s.keys)
        assertTrue(files.hasKeySet())
        assertFalse(files.server.exists())
        assertArrayEquals(XorSealer.seal(byteArrayOf(7, 7, 7)), files.sealedSecret.readBytes())
        pack.forEach { (n, b) -> assertArrayEquals(b, File(files.modelDir("face"), n).readBytes()) }
        assertEquals(listOf("fundus", "eye", "skin", "tongue"), fhe.others.map { it.nameWithoutExtension })
        assertEquals("v2 128 4096 8 128 0", fhe.others.last().readText().trim())
        val puts = seen.filter { it.startsWith("PUT") }
        assertEquals(listOf("PUT /v1/keys/cc", "PUT /v1/keys/mult", "PUT /v1/keys/rot"), puts)
        assertTrue(seen.contains("POST /v1/keys/commit"))
        assertEquals(null, s.models.first { it.id == "face" }.reason)
        assertEquals(Fail.UNAVAILABLE, s.models.first { it.id == "tongue" }.reason)
    }

    @Test
    fun `an interrupted upload resumes with the missing part only`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = controller(files, FakeFhe())
        failRotOnce = true
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        assertEquals(Fail.SERVER, c.state.value.error?.kind)
        assertEquals(setOf("cc", "mult"), files.uploadedParts())
        assertEquals(Keys.LOCAL, c.state.value.keys)
        seen.clear()
        c.setup()
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        assertEquals(listOf("PUT /v1/keys/rot"), seen.filter { it.startsWith("PUT") })
        assertEquals(Keys.READY, c.state.value.keys)
        assertFalse(seen.any { it.startsWith("GET /v1/models/face/") })
    }

    @Test
    fun `offline sends nothing`() = runBlocking {
        val c = controller(AnalyzeFiles(tmp.newFolder()), FakeFhe(), offline = true)
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        assertEquals(Fail.OFFLINE, c.state.value.error?.kind)
        assertEquals(0, server.requestCount)
    }
}
