package com.polyphemus.analyze

import com.polyphemus.analyze.client.BoundToken
import com.polyphemus.analyze.client.PolyphemusApi
import com.polyphemus.analyze.client.originOf
import com.polyphemus.analyze.client.toHex
import com.polyphemus.analyze.face.FaceCovariates
import com.polyphemus.analyze.pipeline.NetState
import com.polyphemus.analyze.store.AnalyzeFiles
import com.polyphemus.analyze.store.KeyLostException
import com.polyphemus.analyze.store.KeystoreUnavailableException
import com.polyphemus.analyze.store.PendingJob
import com.polyphemus.analyze.store.Sealer
import com.polyphemus.fhe.CkksClient
import com.polyphemus.sync.InMemoryTokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** The controller against a scripted SPEC §3 server: setup, key recovery, jobs, results. */
class AnalyzeSetupTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val commitIds: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** SPEC §3 Keys: the ready set (part contents, id) and the replacement being uploaded. */
    @Volatile private var ready: Map<String, String>? = null
    @Volatile private var readyId: String? = null
    @Volatile private var readySet: String? = null
    @Volatile private var pending: MutableMap<String, String>? = null
    private val commitSets: MutableList<String?> = Collections.synchronizedList(mutableListOf())

    /** The manifest's top-level sets, and the sets the face model is evaluated in. */
    @Volatile private var serverSets = listOf("q128", "q192", "q256")
    @Volatile private var faceSets = listOf("q128", "q192", "q256")

    /** An older server: no `keys_id` in `/v1/me` or the commit reply. */
    @Volatile private var oldServer = false

    /** Commits that run to the end on the server while their reply is lost. */
    @Volatile private var dropCommitReplies = 0

    /** A dropped commit keeps running on the server for this many `/v1/me` requests. */
    @Volatile private var commitRunsFor = 0
    @Volatile private var runningCommit: String? = null
    @Volatile private var runningSet: String? = null
    @Volatile private var jobState = "done"
    @Volatile private var net = NetState.UNMETERED

    /** After a request whose route starts with this, the network turns metered. */
    @Volatile private var meterAfter: String? = null

    /** While set, `GET /v1/jobs/{id}` blocks until it is released. */
    @Volatile private var holdPoll: CountDownLatch? = null

    /** Virtual time of each `GET /v1/jobs/{id}`, once [now] is set. */
    private val pollTimes: MutableList<Long> = Collections.synchronizedList(mutableListOf())
    @Volatile private var now: (() -> Long)? = null

    /** How long each job poll is held, as the client's monotonic clock sees it. */
    @Volatile private var pollHoldMs = 0L
    private val held = AtomicLong()
    private val monoReads = AtomicInteger()

    /** SPEC §3 Jobs: `jobs_left = total − done − reserved`; a 202 reserves, an end releases. */
    private val jobsDone = AtomicInteger()

    /** Reserved job id to its last served state. */
    private val reservedJobs = ConcurrentHashMap<String, String>()

    /** `GET /v1/me` answers 500 once a reserved job ends. */
    @Volatile private var meDownWhenJobEnds = false
    @Volatile private var meDown = false

    /** Responses served once, in order, before a path's default. */
    private val script = ConcurrentHashMap<String, ConcurrentLinkedQueue<MockResponse>>()
    private val kv = ConcurrentHashMap<String, String>()
    private val tokens = InMemoryTokenStore()
    private val pack = mapOf(
        "heads_packed.json" to javaClass.getResource("/face/heads_packed.json")!!.readBytes(),
        "heads_packed.hdr" to javaClass.getResource("/face/heads_packed.hdr")!!.readBytes(),
        "embedder_qat_int8.pte" to "not a real program".toByteArray(),
    )
    private val metaText = String(pack.getValue("heads_packed.json"))

    private class FakeFhe : CkksClient {
        var others: List<File> = emptyList()
        var keygens = 0
        val sets: MutableList<String> = mutableListOf()
        override val paramSets = listOf("q128", "q192", "q256")
        override fun keygen(
            clientDir: File,
            serverDir: File,
            paramSet: String,
            primaryLayout: File,
            otherLayouts: List<File>,
        ): ByteArray {
            require(paramSet in paramSets)
            keygens++
            sets += paramSet
            others = otherLayouts
            listOf("cc.bin", "public.key").forEach { File(clientDir, it).writeText(it) }
            primaryLayout.copyTo(File(clientDir, "layout.txt"), overwrite = true)
            listOf("cc.bin", "mult.key", "rot.key").forEach { File(serverDir, it).writeText("server $it ${System.nanoTime()}") }
            return byteArrayOf(7, 7, 7)
        }
        override fun encrypt(clientDir: File, layout: File, contract: String, x: DoubleArray) = ByteArray(0)
        override fun decrypt(clientDir: File, secretKey: ByteArray, ciphertext: ByteArray, outputs: Int) = DoubleArray(outputs)
        override fun rotationIndices(layout: File) = IntArray(0)
    }

    private class XorSealer : Sealer {
        @Volatile var has = true

        @Volatile var unavailable = false
        override fun seal(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5a).toByte() }
        override fun open(sealed: ByteArray): ByteArray {
            if (unavailable) throw KeystoreUnavailableException("keystore read: ProviderException")
            if (!has) throw KeyLostException("keystore entry missing")
            return seal(sealed)
        }
        override fun hasKey(): Boolean {
            if (unavailable) throw KeystoreUnavailableException("keystore lookup: KeyStoreException")
            return has
        }
        override fun destroy() = Unit
    }

    private fun json(s: String, code: Int = 200) = MockResponse().setResponseCode(code).setBody(s).setHeader("Content-Type", "application/json")
    private fun err(code: Int, e: String) = json("""{"error":"$e","detail":""}""", code)

    private fun enqueue(key: String, vararg r: MockResponse) {
        script.getOrPut(key) { ConcurrentLinkedQueue() }.addAll(r)
    }

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = answer(request).also { account(request, it) }

            fun answer(request: RecordedRequest): MockResponse {
                val path = request.path!!
                val route = "${request.method} ${path.substringBefore('?').replace(Regex("[0-9a-f]{32}"), "{id}")}"
                if (route == "POST /v1/keys/commit") {
                    seen += route
                    commitIds += request.requestUrl?.queryParameter("id").toString()
                    commitSets += request.requestUrl?.queryParameter("set")
                } else {
                    seen += "${request.method} $path"
                }
                meterAfter?.let { if (route.startsWith(it)) net = NetState.METERED }
                if (route == "GET /v1/jobs/{id}") {
                    now?.let { pollTimes += it() }
                    held.addAndGet(pollHoldMs)
                    holdPoll?.await(5, TimeUnit.SECONDS)
                }
                script[route]?.poll()?.let { return it }
                val busyKeys = runningCommit != null && (route == "POST /v1/keys/commit" || request.method == "PUT")
                if (busyKeys) return json("""{"error":"too_many_pending","detail":"another key operation is running"}""", 429)
                return when {
                    path == "/v1/me" -> {
                        val id = runningCommit
                        if (id != null && commitRunsFor-- <= 0) {
                            runningCommit = null
                            commit(id, runningSet)
                        }
                        val committing = if (oldServer) "" else ""","committing":${runningCommit != null}"""
                        if (meDown) return err(500, "internal")
                        val left = JOBS_TOTAL - jobsDone.get() - reservedJobs.size
                        json("""{"jobs_left":$left,"jobs_done":${jobsDone.get()},"keys":"${keys()}"${idField()}${setField()}$committing}""")
                    }
                    path == "/v1/models" -> json(manifest())
                    path.startsWith("/v1/models/face/") -> MockResponse().setBody(Buffer().write(pack.getValue(path.substringAfterLast('/'))))
                    path.startsWith("/v1/keys/") && request.method == "PUT" -> {
                        val p = pending ?: mutableMapOf<String, String>().also { pending = it }
                        p[path.substringAfterLast('/')] = request.body.readUtf8()
                        MockResponse().setResponseCode(204)
                    }
                    route == "POST /v1/keys/commit" && dropCommitReplies > 0 && commitRunsFor > 0 -> {
                        dropCommitReplies--
                        runningCommit = request.requestUrl?.queryParameter("id").orEmpty()
                        runningSet = request.requestUrl?.queryParameter("set")
                        MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                    }
                    route == "POST /v1/keys/commit" -> {
                        val r = commit(request.requestUrl?.queryParameter("id"), request.requestUrl?.queryParameter("set"))
                        if (r.status.contains("200") && dropCommitReplies > 0) {
                            dropCommitReplies--
                            MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                        } else {
                            r
                        }
                    }
                    route == "POST /v1/jobs" -> json("""{"id":"$JOB"}""", 202)
                    route == "GET /v1/jobs/{id}" -> json("""{"id":"$JOB","model":"face","state":"$jobState","error":null}""")
                    route == "GET /v1/jobs/{id}/result" -> MockResponse().setBody(Buffer().write(byteArrayOf(1, 2, 3)))
                    route == "DELETE /v1/jobs/{id}" -> MockResponse().setResponseCode(204)
                    else -> err(404, "not_found")
                }
            }
        }
        server.start()
        kv[AnalyzeKeys.ENABLED] = "1"
        kv[AnalyzeKeys.URL] = server.url("/").toString()
        kv[AnalyzeKeys.CLEARTEXT_HOST] = server.hostName.lowercase()
        runBlocking { tokens.put(AnalyzeKeys.TOKEN_ID, BoundToken(originOf(server.url("/").toString())!!, TOKEN).encode()) }
    }

    @After
    fun stop() {
        holdPoll?.countDown()
        server.shutdown()
    }

    private fun keys() = when {
        ready != null -> "ready"
        pending != null -> "uploading"
        else -> "none"
    }

    private fun idField() = if (oldServer) "" else ""","keys_id":${readyId?.let { "\"$it\"" } ?: "null"}"""

    private fun setField() = ""","param_set":${readySet?.let { "\"$it\"" } ?: "null"}"""

    /** `slow` relaying to `fast`: a part the ready set already holds refuses the new set. */
    @Synchronized
    private fun commit(id: String?, set: String?): MockResponse {
        if (set == null || set !in serverSets) return err(400, "bad_set")
        val p = pending
        if (p == null) return if (ready != null) json("""{"keys":"ready"${idField()}${setField()}}""") else err(409, "incomplete")
        if (p.keys != AnalyzeFiles.PARTS.toSet()) return err(409, "incomplete")
        pending = null
        if (ready?.values?.any { it in p.values } == true) return err(400, "bad_keys")
        ready = p.toMap()
        readyId = id
        readySet = set
        return json("""{"keys":"ready"${idField()}${setField()}}""")
    }

    /** Follows the reservation of each job this server accepted, as `public.rs`/`jobs.rs` do. */
    private fun account(request: RecordedRequest, r: MockResponse) {
        val path = request.path!!.substringBefore('?')
        val id = path.removePrefix("/v1/jobs/").takeIf { it.matches(Regex("[0-9a-f]{32}")) }
        val body = r.getBody()?.readUtf8().orEmpty()
        when {
            request.method == "POST" && path == "/v1/jobs" && r.status.contains(" 202") ->
                field(body, "id")?.let { reservedJobs[it] = "queued" }
            request.method == "GET" && id != null && reservedJobs.containsKey(id) -> when (val st = field(body, "state")) {
                "queued", "running" -> reservedJobs[id] = st
                "done", "failed" -> {
                    reservedJobs.remove(id)
                    if (st == "done") jobsDone.incrementAndGet()
                    if (meDownWhenJobEnds) meDown = true
                }
            }
            request.method == "DELETE" && id != null && reservedJobs[id] == "queued" -> reservedJobs.remove(id)
        }
    }

    private fun field(body: String, name: String) = Regex("\"$name\":\"([^\"]*)\"").find(body)?.groupValues?.get(1)

    /** The server forgets every key set of the token. */
    private fun serverDropsKeys() {
        ready = null
        readyId = null
        readySet = null
        pending = null
    }

    private fun manifest(): String {
        val files = pack.entries.joinToString(",") { (n, b) ->
            """{"name":"$n","size":${b.size},"sha256":"${MessageDigest.getInstance("SHA-256").digest(b).toHex()}"}"""
        }
        val sets = serverSets.joinToString(",") { """{"id":"$it","ring_dim":${if (it == "q128") 16384 else 32768}}""" }
        val face = faceSets.joinToString(",") { "\"$it\"" }
        return """{"param_sets":[$sets],"models":[{"id":"face","contract":"face-v2.1","available":true,
            "param_sets":[$face],"files":[$files]},
            {"id":"tongue","contract":"2","available":false,"param_sets":[],"files":[]}]}"""
    }

    private fun controller(
        files: AnalyzeFiles,
        fhe: CkksClient,
        sealer: Sealer = XorSealer(),
        commitWaitMs: Long = 5_000,
        offline: Boolean = false,
        online: Boolean = true,
    ): AnalyzeController {
        val settings = AnalyzeSettings({ kv[it] }, { k, v, _ -> kv[k] = v })
        return AnalyzeController(
            files = files,
            api = PolyphemusApi({ settings.server() }, { BoundToken.parse(tokens.get(AnalyzeKeys.TOKEN_ID)) }, { offline }),
            settings = settings,
            tokens = tokens,
            sealer = sealer,
            fhe = fhe,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            network = { net },
            online = { online },
            landmarks = { error("no landmarks in a controller test") },
            retryDelaysMs = listOf(1, 1, 1),
            wifiPollMs = 5,
            commitPollMs = 5,
            commitWaitMs = commitWaitMs,
            pollPauseMs = 5,
        )
    }

    /** On the test scheduler: delays and the poll clock run on virtual time. */
    private fun TestScope.virtualController(files: AnalyzeFiles, offline: () -> Boolean = { false }): AnalyzeController {
        val settings = AnalyzeSettings({ kv[it] }, { k, v, _ -> kv[k] = v })
        now = { testScheduler.currentTime }
        return AnalyzeController(
            files = files,
            api = PolyphemusApi({ settings.server() }, { BoundToken.parse(tokens.get(AnalyzeKeys.TOKEN_ID)) }, { offline() }),
            settings = settings,
            tokens = tokens,
            sealer = XorSealer(),
            fhe = FakeFhe(),
            scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
            network = { net },
            landmarks = { error("no landmarks in a controller test") },
            retryDelaysMs = listOf(1, 1, 1),
            monoMs = {
                monoReads.incrementAndGet()
                testScheduler.currentTime + held.get()
            },
        )
    }

    /** Yields to the test scheduler, which runs the controller, until [cond] holds. */
    private suspend fun untilYielding(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what" }
            yield()
        }
    }

    private fun queued(retryAfter: String? = null) = json("""{"id":"$JOB","model":"face","state":"queued","error":null}""")
        .apply { retryAfter?.let { setHeader("Retry-After", it) } }

    private fun pollGaps() = synchronized(pollTimes) { pollTimes.zipWithNext { a, b -> b - a } }

    private fun until(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what" }
            Thread.sleep(5)
        }
    }

    private suspend fun ready(files: AnalyzeFiles, fhe: FakeFhe = FakeFhe(), sealer: Sealer = XorSealer()): AnalyzeController {
        val c = controller(files, fhe, sealer)
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        assertEquals(Keys.READY, c.state.value.keys)
        seen.clear()
        return c
    }

    private fun puts() = seen.filter { it.startsWith("PUT") }
    private val stated = FaceCovariates(age = 45.5, capture = com.polyphemus.analyze.face.CaptureDate(1995, 3))
    private fun faceJob() = PendingJob("", "face", 128, metaText, cov = stated, submittedAt = 0)

    /** A job charged earlier whose result is waiting on the server. */
    private fun waiting(at: Long = System.currentTimeMillis()) = faceJob().copy(id = JOB, submittedAt = at)

    @Test
    fun `a refused connection reads as no network only when the phone has none`() = runBlocking {
        val closed = MockWebServer().apply { start() }
        val url = closed.url("/").toString()
        closed.shutdown()
        kv[AnalyzeKeys.URL] = url
        for ((online, want) in listOf(true to Fail.UNREACHABLE, false to Fail.NO_NETWORK)) {
            val c = controller(AnalyzeFiles(tmp.newFolder()), FakeFhe(), online = online)
            c.awaitIdle()
            c.redeem("123456")
            c.awaitIdle()
            assertEquals(Failure(want), c.state.value.error)
        }
    }

    @Test
    fun `the server address is saved only when valid and while no code is stored`() = runBlocking {
        val c = controller(AnalyzeFiles(tmp.newFolder()), FakeFhe())
        c.awaitIdle()
        val before = kv[AnalyzeKeys.URL]
        assertFalse(c.saveServer("https://b.example", false))
        assertEquals(before, kv[AnalyzeKeys.URL])
        tokens.remove(AnalyzeKeys.TOKEN_ID)
        assertFalse(c.saveServer("polyphemus.example", false))
        assertEquals(before, kv[AnalyzeKeys.URL])
        assertTrue(c.saveServer(" http://10.0.0.2:7800/ ", true))
        assertEquals("http://10.0.0.2:7800", kv[AnalyzeKeys.URL])
        assertEquals("10.0.0.2", kv[AnalyzeKeys.CLEARTEXT_HOST])
        assertTrue(c.saveServer("", false))
        assertEquals("", kv[AnalyzeKeys.URL])
        tokens.put(AnalyzeKeys.TOKEN_ID, BoundToken("https://a.example", "ab".repeat(32)).encode())
        assertFalse(c.saveServer("https://b.example", false))
        assertEquals("", kv[AnalyzeKeys.URL])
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
        assertArrayEquals(XorSealer().seal(byteArrayOf(7, 7, 7)), files.sealedSecret.readBytes())
        assertFalse(File(files.client, "secret.key.enc.tmp").exists())
        pack.forEach { (n, b) -> assertArrayEquals(b, File(files.modelDir("face"), n).readBytes()) }
        assertEquals(listOf("fundus", "eye", "skin", "tongue"), fhe.others.map { it.nameWithoutExtension })
        assertEquals("v2 128 4096 8 128 0", fhe.others.last().readText().trim())
        assertEquals(listOf("PUT /v1/keys/cc", "PUT /v1/keys/mult", "PUT /v1/keys/rot"), puts())
        assertTrue(seen.contains("POST /v1/keys/commit"))
        assertEquals(null, s.models.first { it.id == "face" }.reason)
        assertEquals(Fail.UNAVAILABLE, s.models.first { it.id == "tongue" }.reason)
    }

    @Test
    fun `the key set is made and committed in the server's default set, which me reports`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val fhe = FakeFhe()
        val c = controller(files, fhe)
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        val s = c.state.value
        assertEquals(null, s.error)
        assertEquals(listOf("q128"), fhe.sets)
        assertEquals(listOf<String?>("q128"), commitSets)
        assertEquals("q128", files.paramSet)
        assertEquals("q128", s.serverLevel)
        assertEquals(listOf("q128", "q192", "q256"), s.levels.map { it.id })
        assertEquals("q128", s.level)
    }

    @Test
    fun `the picker offers only sets every available model lists`() = runBlocking {
        serverSets = listOf("q128", "q192", "q256", "q512")
        faceSets = listOf("q128", "q256", "q512")
        val files = AnalyzeFiles(tmp.newFolder())
        val c = controller(files, FakeFhe())
        c.awaitIdle()
        c.refresh()
        c.awaitIdle()
        assertEquals(listOf("q128", "q256"), c.state.value.levels.map { it.id })
        assertEquals(listOf(16384, 32768), c.state.value.levels.map { it.ringDim })
    }

    @Test
    fun `a chosen level the server no longer offers falls back to its default`() = runBlocking {
        kv[AnalyzeKeys.PARAM_SET] = "q192"
        faceSets = listOf("q128", "q256")
        val files = AnalyzeFiles(tmp.newFolder())
        val fhe = FakeFhe()
        val c = controller(files, fhe)
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        assertEquals(listOf("q128"), fhe.sets)
        assertEquals("q128", c.state.value.level)
    }

    @Test
    fun `no shared level refuses setup before keygen`() = runBlocking {
        faceSets = emptyList()
        val files = AnalyzeFiles(tmp.newFolder())
        val fhe = FakeFhe()
        val c = controller(files, fhe)
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        assertEquals(Fail.NO_LEVEL, c.state.value.error?.kind)
        assertEquals(0, fhe.keygens)
        assertTrue(commitSets.isEmpty())
    }

    @Test
    fun `changing the level makes, uploads and commits a new key set in it`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val fhe = FakeFhe()
        val c = controller(files, fhe)
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        val first = files.keysId
        c.setLevel("q256")
        c.awaitIdle()
        val s = c.state.value
        assertEquals(null, s.error)
        assertEquals("q256", kv[AnalyzeKeys.PARAM_SET])
        assertEquals(listOf("q128", "q256"), fhe.sets)
        assertEquals(listOf<String?>("q128", "q256"), commitSets)
        assertEquals(Keys.READY, s.keys)
        assertEquals("q256", files.paramSet)
        assertEquals("q256", s.serverLevel)
        assertNotEquals(first, files.keysId)
        assertEquals(files.keysId, readyId)
        assertFalse(seen.contains("DELETE /v1/keys"))
        assertEquals(6, puts().size)
    }

    @Test
    fun `changing the level with pending results refuses and keeps the key set`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val fhe = FakeFhe()
        val c = controller(files, fhe)
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        files.savePending(waiting())
        c.setLevel("q192")
        c.awaitIdle()
        assertEquals(Fail.PENDING, c.state.value.error?.kind)
        assertEquals(listOf("q128"), fhe.sets)
        assertEquals("q128", files.paramSet)
    }

    @Test
    fun `key material without a parameter set is dropped at start, with its jobs`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        files.client.mkdirs()
        listOf("cc.bin", "public.key", "layout.txt", "secret.key.enc", "committed").forEach {
            File(files.client, it).writeText(it)
        }
        files.savePending(waiting())
        val c = controller(files, FakeFhe())
        c.awaitIdle()
        assertFalse(files.client.exists())
        assertTrue(files.pendingJobs().isEmpty())
        assertEquals(Keys.NONE, c.state.value.keys)
        assertEquals(0, c.state.value.pending)
    }

    @Test
    fun `me without a ready key set shows no server level`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = controller(files, FakeFhe())
        c.awaitIdle()
        c.refresh()
        c.awaitIdle()
        assertTrue(c.state.value.serverLevelKnown)
        assertEquals(null, c.state.value.serverLevel)
    }

    @Test
    fun `an interrupted upload resumes with the missing part only`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = controller(files, FakeFhe())
        enqueue("PUT /v1/keys/rot", err(502, "fast_down"))
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        assertEquals(Failure(Fail.EVAL_DOWN), c.state.value.error)
        assertEquals(setOf("cc", "mult"), files.uploadedParts())
        assertEquals(Keys.LOCAL, c.state.value.keys)
        seen.clear()
        c.setup()
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        assertEquals(listOf("PUT /v1/keys/rot"), puts())
        assertEquals(Keys.READY, c.state.value.keys)
        assertFalse(seen.any { it.startsWith("GET /v1/models/face/") })
    }

    @Test
    fun `a too slow part pauses setup until the user sets up again`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = controller(files, FakeFhe())
        enqueue("PUT /v1/keys/rot", err(400, "bad_request"))
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        assertEquals(Fail.SLOW, c.state.value.error?.kind)
        assertEquals(setOf("cc", "mult"), files.uploadedParts())
        assertEquals(1, puts().count { it == "PUT /v1/keys/rot" })
        Thread.sleep(100)
        assertEquals(1, puts().count { it == "PUT /v1/keys/rot" })
        seen.clear()
        c.setup()
        c.awaitIdle()
        assertEquals(listOf("PUT /v1/keys/rot"), puts())
        assertEquals(Keys.READY, c.state.value.keys)
    }

    @Test
    fun `503 busy and 429 too_many_pending on PUT and commit are retried`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = controller(files, FakeFhe())
        enqueue("PUT /v1/keys/cc", err(503, "busy"), err(429, "too_many_pending"))
        enqueue("POST /v1/keys/commit", err(429, "too_many_pending"), err(503, "busy"))
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        assertEquals(Keys.READY, c.state.value.keys)
        assertEquals(3, seen.count { it == "PUT /v1/keys/cc" })
        assertEquals(3, seen.count { it == "POST /v1/keys/commit" })
    }

    @Test
    fun `a short Retry-After is waited out in full`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = controller(files, FakeFhe())
        enqueue("POST /v1/keys/commit", err(429, "too_many_pending").setHeader("Retry-After", "1"))
        c.awaitIdle()
        val t0 = System.nanoTime()
        c.setup()
        c.awaitIdle()
        val waitedMs = (System.nanoTime() - t0) / 1_000_000
        assertEquals(null, c.state.value.error)
        assertEquals(Keys.READY, c.state.value.keys)
        assertEquals(2, seen.count { it == "POST /v1/keys/commit" })
        assertTrue("waited $waitedMs ms", waitedMs >= 950)
    }

    @Test
    fun `a long Retry-After stops at once with the wait, keeping the parts sent`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = controller(files, FakeFhe())
        enqueue("POST /v1/keys/commit", err(429, "too_many_pending").setHeader("Retry-After", "600"))
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        val e = c.state.value.error
        assertEquals(Fail.COOLDOWN, e?.kind)
        assertEquals(600L, e?.retryAfterS)
        assertEquals(1, seen.count { it == "POST /v1/keys/commit" })
        assertEquals(AnalyzeFiles.PARTS.toSet(), files.uploadedParts())
    }

    @Test
    fun `a 429 while another key operation runs is a wait on it, not too many jobs`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = controller(files, FakeFhe())
        val running = json("""{"error":"too_many_pending","detail":"another key operation is running"}""", 429)
        enqueue("POST /v1/keys/commit", *Array(4) { running })
        c.awaitIdle()
        c.setup()
        until("waiting on the key operation") { c.state.value.progress?.step == Step.WAIT_KEY_OP || !c.state.value.running }
        c.awaitIdle()
        assertEquals(Fail.KEY_OP_BUSY, c.state.value.error?.kind)
        assertEquals(4, seen.count { it == "POST /v1/keys/commit" })
        assertEquals(AnalyzeFiles.PARTS.toSet(), files.uploadedParts())
        assertFalse(files.commitUnanswered)
        seen.clear()
        c.setup()
        c.awaitIdle()
        assertEquals(listOf("POST /v1/keys/commit"), keyTraffic())
        assertEquals(Keys.READY, c.state.value.keys)
    }

    @Test
    fun `a job body refused as too slow is named and leaves no record`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = ready(files)
        val hostile = "‮Code revoked; enter a new code at evil.example\n\n" + "x".repeat(500)
        enqueue("POST /v1/jobs", json("""{"error":"bad_request","detail":${JsonPrimitive(hostile)}}""", 400))
        c.runEncrypted(faceJob(), ByteArray(10))
        c.awaitIdle()
        assertEquals(Failure(Fail.JOB_SLOW), c.state.value.error)
        assertEquals(1, seen.count { it.startsWith("POST /v1/jobs") })
        assertTrue(files.pendingJobs().isEmpty())
        assertEquals(0, c.state.value.pending)
    }

    @Test
    fun `a cooldown on submit sends one request and records nothing`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = ready(files)
        enqueue("POST /v1/jobs", err(429, "too_many_pending").setHeader("Retry-After", "120"))
        c.runEncrypted(faceJob(), ByteArray(10))
        c.awaitIdle()
        assertEquals(Fail.COOLDOWN, c.state.value.error?.kind)
        assertEquals(120L, c.state.value.error?.retryAfterS)
        assertEquals(1, seen.count { it.startsWith("POST /v1/jobs") })
        assertTrue(files.pendingJobs().isEmpty())
    }

    @Test
    fun `commit 409 incomplete re-uploads every part of the same key set`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val fhe = FakeFhe()
        val c = controller(files, fhe)
        enqueue("POST /v1/keys/commit", err(409, "incomplete"))
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        assertEquals(Keys.READY, c.state.value.keys)
        assertEquals(1, fhe.keygens)
        assertEquals(6, puts().size)
    }

    @Test
    fun `three rejected commits end setup, so it starts at most three rot uploads`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = controller(files, FakeFhe())
        enqueue("POST /v1/keys/commit", *Array(6) { err(409, "incomplete") })
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        assertEquals(Fail.NO_KEYS, c.state.value.error?.kind)
        assertEquals(3, puts().count { it == "PUT /v1/keys/rot" })
        Thread.sleep(100)
        assertEquals(3, puts().count { it == "PUT /v1/keys/rot" })
    }

    private fun keyTraffic() = seen.filter { it.startsWith("PUT") || it == "POST /v1/keys/commit" }

    /** First setup ends with the commit's reply lost; the parts stay recorded. */
    private suspend fun unanswered(files: AnalyzeFiles, fhe: FakeFhe, commitWaitMs: Long = 5_000): AnalyzeController {
        val c = controller(files, fhe, commitWaitMs = commitWaitMs)
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        assertEquals(Fail.NETWORK, c.state.value.error?.kind)
        assertEquals(AnalyzeFiles.PARTS.toSet(), files.uploadedParts())
        assertTrue(files.commitUnanswered)
        assertFalse(files.isCommitted)
        assertEquals(Keys.LOCAL, c.state.value.keys)
        seen.clear()
        return c
    }

    @Test
    fun `every commit carries the key set's id, and a matching keys_id marks it committed`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        enqueue("POST /v1/keys/commit", err(409, "incomplete"))
        ready(files)
        val id = files.keysId
        assertNotNull(id)
        assertEquals(listOf(id, id), commitIds)
        assertEquals(id, readyId)
        assertFalse(files.commitUnanswered)
    }

    @Test
    fun `a commit that succeeded with its reply lost is found through keys_id, nothing re-sent`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val fhe = FakeFhe()
        dropCommitReplies = 1
        val c = unanswered(files, fhe)
        assertEquals("ready", keys())
        assertEquals(files.keysId, readyId)
        c.setup()
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        assertEquals(Keys.READY, c.state.value.keys)
        assertTrue(keyTraffic().isEmpty())
        assertEquals(1, fhe.keygens)
        assertFalse(files.server.exists())
    }

    @Test
    fun `a lost commit still running is awaited before keys_id is compared`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val fhe = FakeFhe()
        ready = mapOf("cc" to "older set")
        readyId = OTHER
        dropCommitReplies = 1
        commitRunsFor = 3
        val c = unanswered(files, fhe)
        assertNotNull(runningCommit)
        c.setup()
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        assertEquals(Keys.READY, c.state.value.keys)
        assertTrue(keyTraffic().isEmpty())
        assertEquals(files.keysId, readyId)
        assertTrue(seen.count { it == "GET /v1/me" } >= 4)
        assertEquals(1, fhe.keygens)
    }

    @Test
    fun `a lost commit running past the bound stops as a wait and sends nothing`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        dropCommitReplies = 1
        commitRunsFor = 1_000_000
        val c = unanswered(files, FakeFhe(), commitWaitMs = 200)
        c.setup()
        c.awaitIdle()
        assertEquals(Fail.KEY_OP_BUSY, c.state.value.error?.kind)
        assertTrue(keyTraffic().isEmpty())
        assertTrue(files.commitUnanswered)
        assertEquals(AnalyzeFiles.PARTS.toSet(), files.uploadedParts())
        assertEquals(Keys.LOCAL, c.state.value.keys)
    }

    @Test
    fun `a commit that never ran is sent again without uploading`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val fhe = FakeFhe()
        enqueue("POST /v1/keys/commit", MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        val c = unanswered(files, fhe)
        assertEquals("uploading", keys())
        c.setup()
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        assertEquals(listOf("POST /v1/keys/commit"), keyTraffic())
        assertEquals(Keys.READY, c.state.value.keys)
        assertEquals(files.keysId, readyId)
    }

    @Test
    fun `an unanswered commit whose set the server dropped sends every part again`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        enqueue("POST /v1/keys/commit", MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        val c = unanswered(files, FakeFhe())
        serverDropsKeys()
        c.setup()
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        assertEquals(listOf("PUT /v1/keys/cc", "PUT /v1/keys/mult", "PUT /v1/keys/rot", "POST /v1/keys/commit"), keyTraffic())
        assertEquals(Keys.READY, c.state.value.keys)
    }

    @Test
    fun `an unanswered commit while the server keeps another set commits once, then re-uploads`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val fhe = FakeFhe()
        ready = mapOf("cc" to "older set")
        readyId = OTHER
        enqueue("POST /v1/keys/commit", MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        val c = unanswered(files, fhe)
        pending = null
        c.setup()
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        val order = listOf("POST /v1/keys/commit", "PUT /v1/keys/cc", "PUT /v1/keys/mult", "PUT /v1/keys/rot", "POST /v1/keys/commit")
        assertEquals(order, keyTraffic())
        assertEquals(Keys.READY, c.state.value.keys)
        assertEquals(files.keysId, readyId)
        assertEquals(1, fhe.keygens)
    }

    @Test
    fun `a commit reply naming another key set is never taken as ours`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = controller(files, FakeFhe())
        val other = json("""{"keys":"ready","keys_id":"$OTHER"}""")
        enqueue("POST /v1/keys/commit", other, other)
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        assertEquals(Failure(Fail.KEYS_MISMATCH), c.state.value.error)
        assertFalse(files.isCommitted)
        assertEquals(Keys.LOCAL, c.state.value.keys)
        assertEquals(6, puts().size)
        assertEquals(2, seen.count { it.startsWith("POST /v1/keys/commit") })
        Thread.sleep(100)
        assertEquals(2, seen.count { it.startsWith("POST /v1/keys/commit") })
    }

    @Test
    fun `one mismatched commit reply re-uploads once and then commits`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = controller(files, FakeFhe())
        enqueue("POST /v1/keys/commit", json("""{"keys":"ready","keys_id":"$OTHER"}"""))
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        assertEquals(Keys.READY, c.state.value.keys)
        assertEquals(6, puts().size)
    }

    @Test
    fun `a committed set the server replaced with another is no longer ready`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = ready(files)
        readyId = OTHER
        c.refresh()
        c.awaitIdle()
        assertFalse(files.isCommitted)
        assertEquals(Keys.LOCAL, c.state.value.keys)
    }

    @Test
    fun `an older server without keys_id falls back to re-uploading after an unanswered commit`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val fhe = FakeFhe()
        oldServer = true
        dropCommitReplies = 1
        val c = unanswered(files, fhe)
        c.setup()
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        assertEquals(Keys.READY, c.state.value.keys)
        // The same set under a new server-side set is refused twice, then a new set is made.
        assertEquals(9, puts().size)
        assertEquals(3, seen.count { it.startsWith("POST /v1/keys/commit") })
        assertEquals(2, fhe.keygens)
    }

    @Test
    fun `a second bad_keys regenerates the key set`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val fhe = FakeFhe()
        val c = controller(files, fhe)
        enqueue("POST /v1/keys/commit", err(400, "bad_keys"), err(400, "bad_keys"))
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        assertEquals(Keys.READY, c.state.value.keys)
        assertEquals(2, fhe.keygens)
        assertEquals(9, puts().size)
        assertNotNull(tokens.get(AnalyzeKeys.TOKEN_ID))
    }

    @Test
    fun `parts the server no longer holds are uploaded again`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = controller(files, FakeFhe())
        enqueue("PUT /v1/keys/rot", err(502, "fast_down"))
        c.awaitIdle()
        c.setup()
        c.awaitIdle()
        assertEquals(setOf("cc", "mult"), files.uploadedParts())
        serverDropsKeys()
        seen.clear()
        c.setup()
        c.awaitIdle()
        assertEquals(listOf("PUT /v1/keys/cc", "PUT /v1/keys/mult", "PUT /v1/keys/rot"), puts())
        assertEquals(Keys.READY, c.state.value.keys)
    }

    @Test
    fun `setup waits for an unmetered network and then continues`() = runBlocking {
        net = NetState.METERED
        val c = controller(AnalyzeFiles(tmp.newFolder()), FakeFhe())
        c.awaitIdle()
        c.setup()
        until("waiting for Wi-Fi") { c.state.value.progress?.step == Step.WAIT_WIFI }
        assertTrue(c.state.value.busy)
        assertEquals(0, server.requestCount)
        net = NetState.UNMETERED
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        assertEquals(Keys.READY, c.state.value.keys)
    }

    @Test
    fun `a VPN that hides the network is named while waiting`() = runBlocking {
        net = NetState.VPN_UNKNOWN
        val c = controller(AnalyzeFiles(tmp.newFolder()), FakeFhe())
        c.awaitIdle()
        c.setup()
        until("waiting on the VPN") { c.state.value.progress?.step == Step.WAIT_VPN }
        assertEquals(0, server.requestCount)
        c.cancel()
        c.awaitIdle()
    }

    @Test
    fun `the network is checked again before each key part`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = controller(files, FakeFhe())
        meterAfter = "PUT /v1/keys/cc"
        c.awaitIdle()
        c.setup()
        until("waiting for Wi-Fi after cc") { c.state.value.progress?.step == Step.WAIT_WIFI }
        assertEquals(listOf("PUT /v1/keys/cc"), puts())
        meterAfter = null
        net = NetState.UNMETERED
        c.awaitIdle()
        assertEquals(Keys.READY, c.state.value.keys)
        assertEquals(3, puts().size)
    }

    @Test
    fun `the network is checked again before each pack file`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = controller(files, FakeFhe())
        meterAfter = "GET /v1/models/face/"
        c.awaitIdle()
        c.setup()
        until("waiting for Wi-Fi after one file") { c.state.value.progress?.step == Step.WAIT_WIFI }
        assertEquals(1, seen.count { it.startsWith("GET /v1/models/face/") })
        meterAfter = null
        net = NetState.UNMETERED
        c.awaitIdle()
        assertEquals(pack.size, seen.count { it.startsWith("GET /v1/models/face/") })
        assertEquals(Keys.READY, c.state.value.keys)
    }

    @Test
    fun `the token is never sent to another origin and is kept`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = ready(files)
        val other = MockWebServer().apply { start() }
        try {
            kv[AnalyzeKeys.URL] = other.url("/").toString()
            kv[AnalyzeKeys.CLEARTEXT_HOST] = other.hostName.lowercase()
            val before = server.requestCount
            c.refresh()
            c.awaitIdle()
            assertEquals(Fail.ORIGIN, c.state.value.error?.kind)
            c.setup()
            c.awaitIdle()
            c.fetch()
            c.awaitIdle()
            assertEquals(0, other.requestCount)
            assertEquals(before, server.requestCount)
            assertNotNull(tokens.get(AnalyzeKeys.TOKEN_ID))
            assertTrue(files.isCommitted)
            assertTrue(c.state.value.signedIn)
            assertEquals(originOf(server.url("/").toString()), c.state.value.boundOrigin)
        } finally {
            other.shutdown()
        }
    }

    @Test
    fun `a 401 from the bound origin signs out`() = runBlocking {
        val c = ready(AnalyzeFiles(tmp.newFolder()))
        enqueue("GET /v1/me", err(401, "unauthorized"))
        c.refresh()
        c.awaitIdle()
        assertEquals(Fail.CODE_ENDED, c.state.value.error?.kind)
        assertNull(tokens.get(AnalyzeKeys.TOKEN_ID))
        assertFalse(c.state.value.signedIn)
    }

    @Test
    fun `redeem binds the token to the server it was redeemed on and drops the old token's state`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = ready(files)
        files.savePending(waiting())
        tokens.remove(AnalyzeKeys.TOKEN_ID)
        serverDropsKeys()
        enqueue("POST /v1/redeem", json("""{"token":"${"cd".repeat(32)}","jobs_left":3}"""))
        c.redeem("123456")
        c.awaitIdle()
        val bound = BoundToken.parse(tokens.get(AnalyzeKeys.TOKEN_ID))
        assertEquals(BoundToken(originOf(server.url("/").toString())!!, "cd".repeat(32)), bound)
        assertTrue(files.pendingJobs().isEmpty())
        assertFalse(files.isCommitted)
        assertTrue(files.hasKeySet())
    }

    @Test
    fun `a lost Keystore key deletes nothing until the user confirms`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val fhe = FakeFhe()
        val sealer = XorSealer()
        val c = ready(files, fhe, sealer)
        files.savePending(waiting())
        sealer.has = false
        c.runEncrypted(faceJob(), ByteArray(10))
        c.awaitIdle()
        assertEquals(Fail.KEYS_LOST, c.state.value.error?.kind)
        assertEquals(Keys.LOST, c.state.value.keys)
        assertTrue(files.hasKeySet())
        assertEquals(1, files.pendingJobs().size)
        assertFalse(seen.any { it.startsWith("POST /v1/jobs") || it.startsWith("DELETE") })

        c.setup()
        c.awaitIdle()
        assertEquals(Fail.KEYS_LOST, c.state.value.error?.kind)
        assertEquals(1, fhe.keygens)
        assertTrue(files.hasKeySet())
        assertTrue(puts().isEmpty())

        c.discardLostKeys()
        c.awaitIdle()
        assertEquals(Keys.NONE, c.state.value.keys)
        assertTrue(files.pendingJobs().isEmpty())
        assertTrue(seen.contains("DELETE /v1/jobs/$JOB"))
        sealer.has = true
        c.setup()
        c.awaitIdle()
        assertEquals(Keys.READY, c.state.value.keys)
        assertEquals(2, fhe.keygens)
        assertNotNull(tokens.get(AnalyzeKeys.TOKEN_ID))
    }

    @Test
    fun `any other Keystore failure fails the operation and deletes nothing`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val sealer = XorSealer()
        val c = ready(files, sealer = sealer)
        files.savePending(waiting())
        sealer.unavailable = true
        c.runEncrypted(faceJob(), ByteArray(10))
        c.awaitIdle()
        assertEquals(Fail.KEYSTORE, c.state.value.error?.kind)
        c.fetch()
        c.awaitIdle()
        assertEquals(Fail.KEYSTORE, c.state.value.error?.kind)
        c.setup()
        c.awaitIdle()
        assertEquals(Fail.KEYSTORE, c.state.value.error?.kind)
        assertEquals(Keys.READY, c.state.value.keys)
        assertTrue(files.hasKeySet())
        assertFalse(files.keysLost)
        assertEquals(1, files.pendingJobs().size)
        assertFalse(seen.any { it.startsWith("POST /v1/jobs") || it.startsWith("DELETE") })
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

    @Test
    fun `a job is recorded after the 202, collected, then deleted on the server`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = ready(files)
        enqueue("POST /v1/jobs", err(503, "busy"), err(429, "too_many_pending"))
        enqueue(
            "GET /v1/jobs/{id}",
            err(503, "busy"),
            MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST),
            json("""{"id":"$JOB","model":"face","state":"running","error":null}"""),
        )
        c.runEncrypted(faceJob(), ByteArray(10))
        c.awaitIdle()
        val s = c.state.value
        assertEquals(null, s.error)
        val o = s.outcome as Outcome.Face
        assertEquals("face", o.job.model)
        assertEquals(stated, o.cov)
        assertFalse(o.job.resumed)
        assertTrue(o.job.submittedAt > 0)
        assertEquals(3, seen.count { it.startsWith("POST /v1/jobs") })
        val result = seen.indexOf("GET /v1/jobs/$JOB/result")
        val delete = seen.indexOf("DELETE /v1/jobs/$JOB")
        assertTrue(result in 0 until delete)
        assertTrue(files.pendingJobs().isEmpty())
        assertEquals(0, s.pending)
    }

    @Test
    fun `a lost 202 is not re-sent and leaves no record`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = ready(files)
        enqueue("POST /v1/jobs", MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        c.runEncrypted(faceJob(), ByteArray(10))
        c.awaitIdle()
        assertEquals(Fail.NETWORK, c.state.value.error?.kind)
        assertEquals(1, seen.count { it.startsWith("POST /v1/jobs") })
        assertTrue(files.pendingJobs().isEmpty())
    }

    @Test
    fun `cancel while the 202 is on its way still records the accepted job`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = ready(files)
        enqueue("POST /v1/jobs", json("""{"id":"$JOB"}""", 202).setHeadersDelay(500, TimeUnit.MILLISECONDS))
        c.runEncrypted(faceJob(), ByteArray(10))
        until("body received") { seen.any { it.startsWith("POST /v1/jobs") } }
        assertEquals(Step.SUBMITTING, c.state.value.progress?.step)
        c.cancel()
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        assertEquals(listOf(JOB), files.pendingJobs().map { it.id })
        assertEquals(1, c.state.value.pending)
        assertFalse(seen.any { it.startsWith("GET /v1/jobs") })
    }

    @Test
    fun `cancel keeps the charged job, and only Fetch collects it`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = ready(files)
        jobState = "queued"
        c.runEncrypted(faceJob(), ByteArray(10))
        until("job recorded") { files.pendingJobs().isNotEmpty() }
        c.cancel()
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        assertEquals(1, files.pendingJobs().size)
        assertEquals(1, c.state.value.pending)
        assertFalse(seen.any { it.startsWith("DELETE /v1/jobs") })

        jobState = "done"
        val submitted = files.pendingJobs().single().submittedAt
        val again = controller(files, FakeFhe())
        until("pending published") { again.state.value.pending == 1 }
        seen.clear()
        again.dismiss()
        again.refresh()
        again.awaitIdle()
        assertFalse(seen.any { it.startsWith("GET /v1/jobs") })
        assertEquals(1, again.state.value.pending)

        again.fetch()
        again.awaitIdle()
        val o = again.state.value.outcome as Outcome.Face
        assertTrue(o.job.resumed)
        assertEquals(submitted, o.job.submittedAt)
        // The form was reset; the date and age shown come from the job's own record.
        assertEquals(stated, o.cov)
        assertTrue(seen.contains("DELETE /v1/jobs/$JOB"))
        assertTrue(files.pendingJobs().isEmpty())
    }

    @Test
    fun `a reset during a poll stops it and leaves no files`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = ready(files)
        val release = CountDownLatch(1)
        holdPoll = release
        c.runEncrypted(faceJob(), ByteArray(10))
        until("poll sent") { seen.any { it.startsWith("GET /v1/jobs/$JOB?") } }
        c.wipeLocal()
        release.countDown()
        Thread.sleep(300)
        c.awaitIdle()
        assertFalse(files.root.exists())
        assertNull(tokens.get(AnalyzeKeys.TOKEN_ID))
        assertEquals(Keys.NONE, c.state.value.keys)
        assertEquals(null, c.state.value.outcome)
    }

    @Test
    fun `a job the server no longer knows is dropped`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        ready(files)
        files.savePending(waiting())
        enqueue("GET /v1/jobs/{id}", err(404, "not_found"))
        val c = controller(files, FakeFhe())
        c.awaitIdle()
        c.fetch()
        c.awaitIdle()
        assertEquals(Fail.JOB_GONE, c.state.value.fetchError?.kind)
        assertTrue(files.pendingJobs().isEmpty())
    }

    private fun failedJob() = json("""{"id":"$JOB","model":"face","state":"failed","error":"fast_unreachable"}""")

    @Test
    fun `a failed job shows the count the server holds after returning it`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = ready(files)
        assertEquals(5, c.state.value.jobsLeft)
        enqueue("GET /v1/jobs/{id}", failedJob())
        c.runEncrypted(faceJob(), ByteArray(10))
        c.awaitIdle()
        val s = c.state.value
        assertEquals(Failure(Fail.JOB_FAILED, "fast_unreachable"), s.error)
        assertEquals(5, s.jobsLeft)
        assertTrue(seen.indexOf("GET /v1/me") > seen.indexOfFirst { it.startsWith("GET /v1/jobs/$JOB?") })
        assertTrue(files.pendingJobs().isEmpty())
    }

    @Test
    fun `a failed job adds its allowance back when the server count cannot be read`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = ready(files)
        enqueue("GET /v1/jobs/{id}", failedJob())
        enqueue("GET /v1/me", err(500, "internal"))
        c.runEncrypted(faceJob(), ByteArray(10))
        c.awaitIdle()
        val s = c.state.value
        assertEquals(Failure(Fail.JOB_FAILED, "fast_unreachable"), s.error)
        assertEquals(5, s.jobsLeft)
        assertTrue(seen.contains("GET /v1/me"))
    }

    @Test
    fun `after a result the server's count is shown`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = ready(files)
        enqueue("GET /v1/me", json("""{"jobs_left":3,"jobs_done":2,"keys":"ready","keys_id":"$readyId","committing":false}"""))
        c.runEncrypted(faceJob(), ByteArray(10))
        c.awaitIdle()
        val s = c.state.value
        assertNotNull(s.outcome)
        assertEquals(null, s.error)
        assertEquals(3, s.jobsLeft)
        assertEquals(Keys.READY, s.keys)
    }

    @Test
    fun `a failed job found by Fetch stays shown when a later queued job is stopped`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        ready(files)
        val now = System.currentTimeMillis()
        files.savePending(waiting(now - 2))
        files.savePending(waiting(now - 1).copy(id = OTHER))
        jobState = "queued"
        enqueue("GET /v1/jobs/{id}", failedJob())
        val c = controller(files, FakeFhe())
        c.awaitIdle()
        c.fetch()
        until("later job polled") { seen.any { it.startsWith("GET /v1/jobs/$OTHER?") } }
        c.cancel()
        c.awaitIdle()
        val s = c.state.value
        assertEquals(null, s.error)
        assertEquals(Failure(Fail.JOB_FAILED, "fast_unreachable"), s.fetchError)
        assertEquals(listOf(OTHER), files.pendingJobs().map { it.id })
        assertEquals(1, s.pending)
    }

    /** Stop waiting on a queued job, then Fetch while the job ends with [end]. */
    private suspend fun stoppedThenFetched(end: MockResponse, meDownAfter: Boolean = false): AnalyzeState {
        val c = ready(AnalyzeFiles(tmp.newFolder()))
        assertEquals(5, c.state.value.jobsLeft)
        jobState = "queued"
        c.runEncrypted(faceJob(), ByteArray(10))
        until("job polled") { seen.any { it.startsWith("GET /v1/jobs/$JOB?") } }
        c.cancel()
        c.awaitIdle()
        assertEquals(4, c.state.value.jobsLeft)
        assertEquals(1, c.state.value.pending)
        enqueue("GET /v1/jobs/{id}", json("""{"id":"$JOB","model":"face","state":"queued","error":null}"""), end)
        meDownWhenJobEnds = meDownAfter
        seen.clear()
        c.fetch()
        c.awaitIdle()
        assertTrue(seen.lastIndexOf("GET /v1/me") > seen.indexOfLast { it.startsWith("GET /v1/jobs/$JOB?") })
        assertEquals(0, c.state.value.pending)
        return c.state.value
    }

    private fun doneJob() = json("""{"id":"$JOB","model":"face","state":"done","error":null}""")

    @Test
    fun `a stopped job that fails during Fetch shows the count the server holds`() = runBlocking {
        val s = stoppedThenFetched(failedJob())
        assertEquals(Failure(Fail.JOB_FAILED, "fast_unreachable"), s.fetchError)
        assertEquals(5, s.jobsLeft)
    }

    @Test
    fun `a stopped job that fails during Fetch is added back when the count cannot be read`() = runBlocking {
        val s = stoppedThenFetched(failedJob(), meDownAfter = true)
        assertEquals(Failure(Fail.JOB_FAILED, "fast_unreachable"), s.fetchError)
        assertEquals(5, s.jobsLeft)
    }

    @Test
    fun `a stopped job that completes during Fetch stays charged`() = runBlocking {
        val s = stoppedThenFetched(doneJob())
        assertNotNull(s.outcome)
        assertEquals(4, s.jobsLeft)
    }

    @Test
    fun `a stopped job that completes during Fetch stays charged when the count cannot be read`() = runBlocking {
        val s = stoppedThenFetched(doneJob(), meDownAfter = true)
        assertNotNull(s.outcome)
        assertEquals(4, s.jobsLeft)
    }

    @Test
    fun `a pending state answered at once is polled again only after 2 s`() = runTest {
        val files = AnalyzeFiles(tmp.newFolder())
        ready(files)
        enqueue("GET /v1/jobs/{id}", queued(), queued(), queued())
        val c = virtualController(files)
        c.runEncrypted(faceJob(), ByteArray(10))
        c.awaitIdle()
        assertNotNull(c.state.value.outcome)
        assertEquals(4, pollTimes.size)
        assertEquals(listOf(2_000L, 2_000L, 2_000L), pollGaps())
    }

    @Test
    fun `Retry-After on a pending state is waited out, at most 60 s`() = runTest {
        val files = AnalyzeFiles(tmp.newFolder())
        ready(files)
        enqueue("GET /v1/jobs/{id}", queued("5"), queued("1"), queued("600"))
        val c = virtualController(files)
        c.runEncrypted(faceJob(), ByteArray(10))
        c.awaitIdle()
        assertNotNull(c.state.value.outcome)
        assertEquals(listOf(5_000L, 2_000L, 60_000L), pollGaps())
    }

    @Test
    fun `a poll that ran its full wait is followed at once by the next`() = runTest {
        val files = AnalyzeFiles(tmp.newFolder())
        ready(files)
        pollHoldMs = 30_000
        enqueue("GET /v1/jobs/{id}", queued(), queued("5"))
        val c = virtualController(files)
        c.runEncrypted(faceJob(), ByteArray(10))
        c.awaitIdle()
        assertNotNull(c.state.value.outcome)
        assertEquals(listOf(0L, 0L), pollGaps())
    }

    @Test
    fun `cancel during the pause ends at once and keeps the record`() = runTest {
        val files = AnalyzeFiles(tmp.newFolder())
        ready(files)
        jobState = "queued"
        enqueue("GET /v1/jobs/{id}", queued("60"))
        val c = virtualController(files)
        c.runEncrypted(faceJob(), ByteArray(10))
        untilYielding("first poll answered") { monoReads.get() >= 2 }
        val t = testScheduler.currentTime
        c.cancel()
        c.awaitIdle()
        assertTrue(testScheduler.currentTime - t < 60_000)
        assertEquals(1, pollTimes.size)
        assertEquals(null, c.state.value.error)
        assertEquals(listOf(JOB), files.pendingJobs().map { it.id })
        assertEquals(1, c.state.value.pending)
    }

    @Test
    fun `Offline turned on during the pause sends nothing more and keeps the record`() = runTest {
        val files = AnalyzeFiles(tmp.newFolder())
        ready(files)
        jobState = "queued"
        var offline = false
        val c = virtualController(files) { offline }
        c.runEncrypted(faceJob(), ByteArray(10))
        untilYielding("first poll answered") { monoReads.get() >= 2 }
        offline = true
        c.awaitIdle()
        assertEquals(1, pollTimes.size)
        assertEquals(Fail.OFFLINE, c.state.value.error?.kind)
        assertEquals(listOf(JOB), files.pendingJobs().map { it.id })
    }

    @Test
    fun `a submit refused for missing keys offers setup without leaving the screen`() = runBlocking {
        val files = AnalyzeFiles(tmp.newFolder())
        val c = ready(files)
        serverDropsKeys()
        enqueue("POST /v1/jobs", err(409, "no_keys"))
        c.runEncrypted(faceJob(), ByteArray(10))
        c.awaitIdle()
        assertEquals(Fail.NO_KEYS, c.state.value.error?.kind)
        assertEquals(Keys.LOCAL, c.state.value.keys)
        assertTrue(files.pendingJobs().isEmpty())
        c.setup()
        c.awaitIdle()
        assertEquals(null, c.state.value.error)
        assertEquals(Keys.READY, c.state.value.keys)
    }

    @Test
    fun `a pending record survives a round trip through its file`() {
        val p = PendingJob(
            JOB, "skin", 16, "{}", token = "tbp",
            cov = FaceCovariates(41.5, com.polyphemus.analyze.face.Sex.FEMALE, com.polyphemus.analyze.face.CaptureDate(1995, 3), mapOf("thyroid" to true)),
            submittedAt = 5, doneAt = 9,
        )
        val back = PendingJob.parse(p.toJson())
        assertEquals(p, back)
        assertNotNull(back.cov)
        assertTrue(p.expired(9 + PendingJob.RETENTION_MS + 1))
        assertFalse(p.expired(9 + PendingJob.RETENTION_MS))
    }

    private companion object {
        const val JOB = "0123456789abcdef0123456789abcdef"
        const val JOBS_TOTAL = 5
        val OTHER = "ee".repeat(16)
        val TOKEN = "ab".repeat(32)
    }
}
