package com.polyphemus.analyze

import com.polyphemus.analyze.client.ApiException
import com.polyphemus.analyze.client.BoundToken
import com.polyphemus.analyze.client.IntegrityException
import com.polyphemus.analyze.client.Me
import com.polyphemus.analyze.client.ModelEntry
import com.polyphemus.analyze.client.ParamSetInfo
import com.polyphemus.analyze.client.PolyphemusApi
import com.polyphemus.analyze.client.RefusedException
import com.polyphemus.analyze.client.toHex
import com.polyphemus.analyze.face.FaceAlign
import com.polyphemus.analyze.face.FaceCovariates
import com.polyphemus.analyze.face.FaceCrop
import com.polyphemus.analyze.face.FaceDecode
import com.polyphemus.analyze.face.FaceInput
import com.polyphemus.analyze.face.FaceMeta
import com.polyphemus.analyze.face.MetaException
import com.polyphemus.analyze.pipeline.Embedder
import com.polyphemus.analyze.pipeline.ImageLoad
import com.polyphemus.analyze.pipeline.Landmarks
import com.polyphemus.analyze.pipeline.NetState
import com.polyphemus.analyze.pipeline.Photo
import com.polyphemus.analyze.specialist.Projection
import com.polyphemus.analyze.specialist.SkinMeta
import com.polyphemus.analyze.specialist.SpecialistMath
import com.polyphemus.analyze.specialist.SpecialistMeta
import com.polyphemus.analyze.specialist.SpecialistModel
import com.polyphemus.analyze.specialist.SpecialistPrep
import com.polyphemus.analyze.store.AnalyzeFiles
import com.polyphemus.analyze.store.KeyInfo
import com.polyphemus.analyze.store.KeyLostException
import com.polyphemus.analyze.store.KeystoreUnavailableException
import com.polyphemus.analyze.store.PendingJob
import com.polyphemus.analyze.store.Sealer
import com.polyphemus.fhe.CkksClient
import com.polyphemus.fhe.FheException
import com.polyphemus.sync.TokenStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.SecureRandom
import javax.net.ssl.SSLException
import java.util.concurrent.atomic.AtomicInteger

/** Runs the analysis flow (docs/ANALYZE.md); one operation at a time, state in [state]. */
class AnalyzeController(
    private val files: AnalyzeFiles,
    private val api: PolyphemusApi,
    private val settings: AnalyzeSettings,
    private val tokens: TokenStore,
    private val sealer: Sealer,
    private val fhe: CkksClient,
    private val scope: CoroutineScope,
    /** Transfers wait for [NetState.UNMETERED] unless Use mobile data is on. */
    private val network: () -> NetState,
    /** False when the phone has no network at all. */
    private val online: () -> Boolean = { true },
    private val landmarks: () -> Landmarks,
    private val compute: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Waits between retries of idempotent GETs and of `too_many_pending` refusals. */
    private val retryDelaysMs: List<Long> = listOf(1_000, 2_000, 4_000, 8_000, 15_000, 30_000),
    private val wifiPollMs: Long = 2_000,
    /** How often and how long `/v1/me` is polled while an unanswered commit still runs. */
    private val commitPollMs: Long = 5_000,
    private val commitWaitMs: Long = 6 * 60_000,
    /** Monotonic; times each job poll. */
    private val monoMs: () -> Long = { System.nanoTime() / 1_000_000 },
    /** SPEC §3 Jobs: least pause after a pending state that came back before its wait ran out. */
    private val pollPauseMs: Long = 2_000,
    /** Each decrypted output, before the server copy is deleted; a throw is logged, not shown. */
    private val onResult: suspend (PendingJob, DoubleArray) -> Unit = { _, _ -> },
) {
    private val _state = MutableStateFlow(AnalyzeState())
    val state: StateFlow<AnalyzeState> = _state.asStateFlow()
    private val lock = Mutex()
    private var manifest: List<ModelEntry> = emptyList()
    private var manifestSets: List<ParamSetInfo> = emptyList()

    @Volatile private var running: Job? = null

    /** Bumped by every wipe; a write whose operation began under an older value is dropped. */
    private val generation = AtomicInteger()
    private var opGen = 0

    init {
        scope.launch {
            lock.withLock {
                if (files.dropIncompleteKeySet()) Timber.tag(TAG).i("dropped key material without a parameter set")
                publishLocal()
            }
        }
    }

    /** Stores the level; with a code stored, a key set in it is made, uploaded and committed. */
    fun setLevel(id: String) = launchOp {
        settings.setParamSet(id)
        publishLocal()
        if (tokens.get(AnalyzeKeys.TOKEN_ID) != null) setupNow()
    }

    /** False, nothing written, while a code is stored (its token is bound) or [url] is invalid. */
    suspend fun saveServer(url: String, allowCleartext: Boolean): Boolean = lock.withLock {
        tokens.get(AnalyzeKeys.TOKEN_ID) == null && settings.setServer(url, allowCleartext)
    }

    /** Server state only; pending results are collected by [fetch]. */
    fun refresh() = launchOp { refreshRemote() }

    /** Server state, then the first finished pending result. */
    fun fetch() = launchOp {
        refreshRemote()
        if (files.pendingJobs().isEmpty()) return@launchOp
        thenRecount { resumePending() }
    }

    fun redeem(code: String) = launchOp { redeemNow(code) }

    /** Pack downloads, key generation, key upload (missing parts only) and commit. */
    fun setup() = launchOp { setupNow() }

    /** The after-capture prompt's one step: redeem when [code] is given, then setup. */
    fun connect(code: String?) = launchOp {
        if (code != null) redeemNow(code)
        setupNow()
    }

    private suspend fun redeemNow(code: String) {
        val r = api.redeem(code.trim())
        live()
        files.resetTokenState()
        tokens.put(AnalyzeKeys.TOKEN_ID, BoundToken(r.origin, r.token).encode())
        _state.update { it.copy(signedIn = true, boundOrigin = r.origin, jobsLeft = r.jobsLeft) }
        refreshRemote()
    }

    private suspend fun setupNow() {
        requireFhe()
        if (files.keysLost) throw Refusal(Fail.KEYS_LOST)
        awaitUnmetered()
        var me = refreshRemote()
        if (files.commitUnanswered) me = awaitCommitEnd(me)
        for (e in manifest.filter { it.available }) ensurePack(e)
        if (files.hasKeySet() && !sealer.hasKey()) markLost("keystore entry missing")
        val want = wantedLevel()
        if (files.hasKeySet() && files.isCommitted && files.paramSet == want) return
        if (files.commitUnanswered && me?.hasKeysId == false) {
            // An older server names no key set, so the unanswered commit cannot be checked.
            live()
            files.clearUploaded()
            files.commitUnanswered = false
        }
        val lost = !files.isCommitted && (AnalyzeFiles.PARTS - files.uploadedParts()).isNotEmpty() && !files.serverPartsPresent()
        if (!files.hasKeySet() || lost || files.paramSet != want) keygen(want)
        val set = files.paramSet ?: throw Refusal(Fail.INTERNAL, "key set has no parameter set")
        publishLocal()
        var attempt = 0
        var mismatches = 0
        while (true) {
            // Key sets made before ids existed get one on their first commit.
            val id = files.keysId ?: newKeysId().also {
                live()
                files.keysId = it
            }
            uploadMissing()
            progress(Step.COMMIT)
            val err: IOException = try {
                val r = keyOp {
                    progress(Step.COMMIT)
                    api.commitKeys(id, set)
                }
                live()
                files.commitUnanswered = false
                if ((!r.hasKeysId || r.keysId == id) && (r.paramSet == null || r.paramSet == set)) break
                val got = PolyphemusApi.cleanMessage("${r.keysId.orEmpty()} ${r.paramSet.orEmpty()}")
                Timber.tag(TAG).w("commit answered keys_id and param_set $got")
                Refusal(Fail.KEYS_MISMATCH)
            } catch (e: ApiException) {
                if (e.status == 400 || e.status == 409) {
                    live()
                    files.commitUnanswered = false
                }
                e
            } catch (e: RefusedException) {
                throw e
            } catch (e: Refusal) {
                throw e
            } catch (e: IOException) {
                noAnswer()
                throw e
            } catch (e: CancellationException) {
                noAnswer()
                throw e
            }
            if (err is Refusal && ++mismatches >= 2) throw err
            if (++attempt >= MAX_COMMITS) throw err
            when ((err as? ApiException)?.code) {
                null, "incomplete", "bad_request" -> files.clearUploaded()
                "bad_keys" -> {
                    files.clearUploaded()
                    val n = files.badKeys + 1
                    live()
                    if (n >= 2) keygen(set) else files.badKeys = n
                }
                else -> throw err
            }
            _state.update { it.copy(uploaded = files.uploadedParts()) }
        }
        markCommitted()
        publishLocal()
        refreshRemote()
    }

    /** Parts stay recorded: the server may hold this set, still commit it, or have dropped it. */
    private fun noAnswer() {
        if (generation.get() == opGen) files.commitUnanswered = true
    }

    private fun uncommit() {
        live()
        files.isCommitted = false
        files.clearUploaded()
    }

    private fun markCommitted() {
        live()
        files.isCommitted = true
        files.keyInfo?.let { if (it.committedAt == null) files.keyInfo = it.copy(committedAt = clock()) }
        files.dropServerParts()
    }

    /** [cov] carries the capture date shown on the screen; unknown enters as `year_max`. */
    fun runFace(photo: Photo, cov: FaceCovariates, capture: String = "") = launchOp {
        requireFhe()
        val entry = runnable("face")
        val dir = ensurePack(entry)
        val metaText = File(dir, "heads_packed.json").readText()
        val meta = FaceMeta.parse(metaText)
        val pte = File(dir, meta.embedderFile)
        val pteSha = entry.files.firstOrNull { it.name == meta.embedderFile }?.sha256
        if (pteSha == null || !pteSha.startsWith(meta.embedderSha16)) throw Refusal(Fail.EMBEDDER_MISMATCH)
        progress(Step.EMBED)
        val x = withContext(compute) {
            val five = landmarks().use { it.detect(photo.img) } ?: throw Refusal(Fail.NO_FACE)
            val align = FaceAlign.align(five) ?: throw Refusal(Fail.FACE_SMALL)
            val crop = ImageLoad.jpegRoundTrip(FaceCrop.warp(photo.img, align))
            val z = Embedder(pte, FaceCrop.SIZE).use { it.embed(FaceCrop.tensor(FaceCrop.resize(crop))) }
            progress(Step.ENCRYPT)
            FaceInput.build(meta, z, cov)
        }
        val ct = withContext(compute) { fhe.encrypt(files.client, File(dir, "heads_packed.hdr"), meta.contract, x) }
        submitAndCollect(PendingJob("", "face", meta.o, metaText, cov = cov, submittedAt = 0, capture = capture), ct)
    }

    fun runSpecialist(id: String, photo: Photo, modality: String, skin: SkinMeta?, capture: String = "") = launchOp {
        requireFhe()
        val model = SpecialistModel.of(id) ?: throw Refusal(Fail.UNAVAILABLE)
        val entry = runnable(id)
        val dir = ensurePack(entry)
        val metaText = File(dir, "heads_packed.json").readText()
        val meta = SpecialistMeta.parse(metaText)
        SpecialistMath.checkLayout(model, meta)
        SpecialistMath.shown(meta, modality)
        val pteName = entry.files.map { it.name }.firstOrNull { it.endsWith(".pte") } ?: throw Refusal(Fail.PACK, "no .pte")
        val pteSha = entry.files.first { it.name == pteName }.sha256
        val projSha = entry.files.firstOrNull { it.name == "proj.bin" }?.sha256 ?: throw Refusal(Fail.PACK, "no proj.bin")
        if (!pteSha.startsWith(meta.embedderSha16) || !projSha.startsWith(meta.projSha16)) {
            throw Refusal(Fail.EMBEDDER_MISMATCH)
        }
        progress(Step.EMBED)
        val x = withContext(compute) {
            var img = photo.img
            if (id == "fundus") img = SpecialistPrep.fundusCrop(img)
            if (id == "tongue") img = SpecialistPrep.centerSquare(img)
            if (modality == "dermoscopic") img = SpecialistPrep.dermoscopicCrop(img)
            img = ImageLoad.jpegRoundTrip(SpecialistPrep.sizeCap(img, fundus = id == "fundus"))
            val sized = SpecialistPrep.resize(img, meta.res)
            val z = Embedder(File(dir, pteName), meta.res).use { emb ->
                SpecialistMath.aggregate(
                    SpecialistPrep.views(sized, modality, meta.tta, meta.rotatable).map { emb.embed(SpecialistPrep.chw(it)) },
                )
            }
            val e = Projection.parse(File(dir, "proj.bin").readBytes()).apply(z)
            progress(Step.ENCRYPT)
            SpecialistMath.input(model, meta, e, modality, skin)
        }
        val ct = withContext(compute) { fhe.encrypt(files.client, File(dir, "heads_packed.hdr"), "", x) }
        submitAndCollect(PendingJob("", id, meta.o, metaText, token = modality, submittedAt = 0, capture = capture), ct)
    }

    /** Submits an encrypted input already built; the job flow without the image pipeline. */
    internal fun runEncrypted(spec: PendingJob, ct: ByteArray) = launchOp {
        requireFhe()
        if (!files.hasKeySet() || !files.isCommitted) throw Refusal(Fail.NO_KEYS)
        submitAndCollect(spec, ct)
    }

    /** Stops the running operation, deletes server state when reachable, then everything local. */
    fun forget() {
        scope.launch {
            generation.incrementAndGet()
            running?.cancelAndJoin()
            launchOp {
                for (p in files.pendingJobs()) runCatching { api.deleteJob(p.id) }
                runCatching { api.deleteKeys() }.onFailure { Timber.tag(TAG).i("key delete skipped: ${it.message}") }
                wipeLocked()
            }
        }
    }

    /** Local only, for the app-wide data reset: stops the running operation first. */
    suspend fun wipeLocal() {
        generation.incrementAndGet()
        running?.cancelAndJoin()
        lock.withLock { wipeLocked() }
    }

    /** After the user confirmed: the lost key set and its pending jobs go; the code stays. */
    fun discardLostKeys() = launchOp {
        if (files.keysLost) thenRecount { discardKeys() }
    }

    /** Clears the shown result; pending results wait for [fetch]. */
    fun dismiss() {
        _state.update { it.copy(error = null, fetchError = null, outcome = null) }
    }

    /** Stops the running operation; a submitted job stays pending and is collected later. */
    fun cancel() {
        running?.cancel()
    }

    internal suspend fun awaitIdle() {
        running?.join()
    }

    private fun launchOp(block: suspend () -> Unit) {
        if (running?.isActive == true) return
        _state.update { it.copy(running = true, error = null, fetchError = null) }
        val job = scope.launch {
            lock.withLock {
                opGen = generation.get()
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    currentCoroutineContext().ensureActive()
                    val f = describe(e)
                    // Only the bound origin ever sees the token, so its 401 is the one sign-out.
                    if (e is ApiException && e.status == 401) tokens.remove(AnalyzeKeys.TOKEN_ID)
                    Timber.tag(TAG).w(e, "analyze: ${f.kind}")
                    _state.update { it.copy(error = f) }
                } finally {
                    withContext(NonCancellable) { publishLocal() }
                }
            }
        }
        running = job
        job.invokeOnCompletion { _state.update { it.copy(running = false, progress = null) } }
    }

    private fun live() {
        if (generation.get() != opGen) throw CancellationException("analyze data was reset")
    }

    private suspend fun wipeLocked() {
        generation.incrementAndGet()
        tokens.remove(AnalyzeKeys.TOKEN_ID)
        files.wipe()
        sealer.destroy()
        manifest = emptyList()
        manifestSets = emptyList()
        _state.value = AnalyzeState(supported = fhe.available)
    }

    /** Server state; a ready set whose `keys_id` is this key set's id marks it committed. */
    private suspend fun refreshRemote(): Me? {
        if (tokens.get(AnalyzeKeys.TOKEN_ID) == null) return null
        if (_state.value.progress == null) progress(Step.CONNECTING)
        val me = api.me()
        val m = api.models()
        manifest = m.models.filter { it.id in PolyphemusApi.MODEL_IDS }
        manifestSets = m.paramSets
        live()
        applyMe(me)
        return me
    }

    /** Key state from `/v1/me`; while a commit still runs, `keys` and `keys_id` say nothing yet. */
    private suspend fun applyMe(me: Me) {
        if (me.committing) {
            _state.update { it.copy(jobsLeft = me.jobsLeft) }
            return
        }
        val local = files.keysId
        val ours = me.keys == "ready" && me.keysId != null && me.keysId == local
        val other = me.keys == "ready" && me.keysId != null && me.keysId != local
        when {
            files.isCommitted && (me.keys != "ready" || other) -> uncommit()
            !files.isCommitted && ours && files.hasKeySet() && !files.keysLost -> markCommitted()
            me.keys == "none" && !files.isCommitted && files.uploadedParts().isNotEmpty() -> {
                files.clearUploaded()
                files.commitUnanswered = false
            }
        }
        _state.update { it.copy(jobsLeft = me.jobsLeft, serverLevel = me.paramSet, serverLevelKnown = true) }
        publishLocal()
    }

    /** Sets both sides support and every available model lists; default first. */
    private fun offeredLevels(): List<ParamSetInfo> {
        val models = manifest.filter { it.available }
        return manifestSets.filter { s -> s.id in fhe.paramSets && models.all { s.id in it.paramSets } }
    }

    /** The chosen level if offered, else the server's default; refuses when none is offered. */
    private suspend fun wantedLevel(): String {
        val offered = offeredLevels().map { it.id }
        val chosen = settings.paramSet()
        return chosen?.takeIf { it in offered } ?: offered.firstOrNull() ?: throw Refusal(Fail.NO_LEVEL)
    }

    /** SPEC §3 Key set id: after an unanswered commit, `keys_id` is compared only once final. */
    private suspend fun awaitCommitEnd(first: Me?): Me? {
        var me = first
        val end = clock() + commitWaitMs
        while (me?.committing == true) {
            if (clock() >= end) throw Refusal(Fail.KEY_OP_BUSY)
            progress(Step.WAIT_KEY_OP)
            delay(commitPollMs)
            me = api.me()
            live()
            applyMe(me)
        }
        return me
    }

    private suspend fun publishLocal() {
        val bound = runCatching { BoundToken.parse(tokens.get(AnalyzeKeys.TOKEN_ID)) }.getOrNull()
        val keys = when {
            files.keysLost -> Keys.LOST
            !files.hasKeySet() -> Keys.NONE
            files.isCommitted -> Keys.READY
            else -> Keys.LOCAL
        }
        val models = PolyphemusApi.MODEL_IDS.map { id ->
            val e = manifest.firstOrNull { it.id == id }
            when {
                e == null || !e.available -> ModelState(id, false, Fail.UNAVAILABLE)
                else -> packProblem(e)?.let { ModelState(id, true, it) }
                    ?: ModelState(id, true, Fail.PACK).takeIf { metaBroken(id) }
                    ?: ModelState(id, true, null)
            }
        }
        val revealable = runCatching {
            val meta = FaceMeta.parse(File(files.modelDir("face"), "heads_packed.json").readText())
            meta.groups.filter { it in meta.revealable }
        }.getOrDefault(emptyList())
        val pending = runCatching { files.pendingJobs().size }.getOrDefault(0)
        val levels = offeredLevels()
        val level = settings.paramSet()?.takeIf { id -> levels.any { it.id == id } } ?: levels.firstOrNull()?.id
        _state.update {
            it.copy(
                supported = fhe.available,
                signedIn = bound != null,
                boundOrigin = bound?.origin,
                keys = keys,
                uploaded = files.uploadedParts(),
                models = models,
                revealable = revealable,
                pending = pending,
                keysId = files.keysId.takeIf { files.hasKeySet() },
                keyInfo = files.keyInfo.takeIf { files.hasKeySet() },
                levels = levels,
                level = level,
            )
        }
    }

    private fun packProblem(e: ModelEntry): Fail? {
        val names = e.files.map { it.name }.toSet()
        val need = listOf("heads_packed.json", "heads_packed.hdr") + if (e.id == "face") emptyList() else listOf("proj.bin")
        if (!names.containsAll(need) || names.none { it.endsWith(".pte") }) return Fail.PACK
        return null
    }

    /** Whether the downloaded metadata of [id] cannot be decoded; the reason is only logged. */
    private fun metaBroken(id: String): Boolean {
        val f = File(files.modelDir(id), "heads_packed.json")
        if (!f.isFile) return false
        val why = try {
            if (id == "face") {
                FaceMeta.parse(f.readText())
            } else {
                val meta = SpecialistMeta.parse(f.readText())
                SpecialistModel.of(id)?.let { model ->
                    SpecialistMath.checkLayout(model, meta)
                    model.modalities.forEach { SpecialistMath.shown(meta, it) }
                }
            }
            return false
        } catch (e: MetaException) {
            e.message.orEmpty()
        } catch (e: IOException) {
            e.message.orEmpty()
        }
        Timber.tag(TAG).w("$id metadata refused: ${PolyphemusApi.cleanMessage(why)}")
        return true
    }

    private fun runnable(id: String): ModelEntry {
        if (files.keysLost) throw Refusal(Fail.KEYS_LOST)
        if (!files.hasKeySet() || !files.isCommitted) throw Refusal(Fail.NO_KEYS)
        val e = manifest.firstOrNull { it.id == id } ?: throw Refusal(Fail.UNAVAILABLE)
        if (!e.available) throw Refusal(Fail.UNAVAILABLE)
        packProblem(e)?.let { throw Refusal(it) }
        return e
    }

    private fun requireFhe() {
        if (!fhe.available) throw Refusal(Fail.NO_FHE)
    }

    private suspend fun awaitUnmetered() {
        var waited = false
        while (!settings.meteredOk()) {
            when (network()) {
                NetState.UNMETERED -> break
                NetState.METERED -> progress(Step.WAIT_WIFI)
                NetState.VPN_UNKNOWN -> progress(Step.WAIT_VPN)
            }
            waited = true
            delay(wifiPollMs)
        }
        if (waited) progress(Step.CONNECTING)
    }

    /** Downloads whichever of [e]'s files are missing or differ from the manifest. */
    private suspend fun ensurePack(e: ModelEntry): File {
        val dir = files.modelDir(e.id)
        val record = File(dir, "verified")
        val have = if (record.isFile) record.readLines().mapNotNull { l -> l.split(' ').takeIf { it.size == 2 } }
            .associate { it[0] to it[1] } else emptyMap()
        val stale = e.files.filter { f -> have[f.name] != f.sha256 || !File(dir, f.name).isFile }
        if (stale.isEmpty()) return dir
        val keep = have.filterKeys { k -> e.files.any { it.name == k && it.sha256 == have[k] } }.toMutableMap()
        for (f in stale) {
            awaitUnmetered()
            live()
            dir.mkdirs()
            progress(Step.DOWNLOAD, 0, f.size)
            api.download(e.id, f, File(dir, f.name)) { n, t -> progress(Step.DOWNLOAD, n, t) }
            keep[f.name] = f.sha256
            live()
            AnalyzeFiles.writeAtomic(record, keep.entries.joinToString("\n") { "${it.key} ${it.value}" }.toByteArray())
        }
        dir.listFiles()?.filter { it.name != "verified" && e.files.none { f -> f.name == it.name } }?.forEach { it.delete() }
        return dir
    }

    private suspend fun uploadMissing() {
        for (part in AnalyzeFiles.PARTS - files.uploadedParts()) {
            awaitUnmetered()
            val f = files.partFile(part)
            val n = AnalyzeFiles.PARTS.indexOf(part) + 1
            progress(Step.UPLOAD, 0, f.length(), n)
            try {
                keyOp {
                    progress(Step.UPLOAD, 0, f.length(), n)
                    api.putKey(part, f) { sent, total -> progress(Step.UPLOAD, sent, total, n) }
                }
            } catch (e: ApiException) {
                // SPEC §3 body timeouts: a part sent too slowly ends in 400 bad_request.
                if (e.status == 400 && e.code == "bad_request") throw Refusal(Fail.SLOW)
                throw e
            }
            live()
            files.markUploaded(part)
            _state.update { it.copy(uploaded = files.uploadedParts()) }
        }
    }

    private suspend fun keygen(paramSet: String) {
        if (paramSet !in fhe.paramSets) throw Refusal(Fail.NO_LEVEL, paramSet)
        if (files.hasKeySet() && files.pendingJobs().isNotEmpty()) throw Refusal(Fail.PENDING)
        val face = manifest.firstOrNull { it.id == "face" && it.available } ?: throw Refusal(Fail.UNAVAILABLE, "face")
        val primary = File(files.modelDir(face.id), "heads_packed.hdr")
        if (!primary.isFile) throw Refusal(Fail.PACK, "face heads_packed.hdr")
        live()
        files.layouts.mkdirs()
        val others = SPECIALIST_LAYOUTS.map { (id, line) ->
            File(files.modelDir(id), "heads_packed.hdr").takeIf { it.isFile }
                ?: File(files.layouts, "$id.hdr").also { it.writeText(line + "\n") }
        }
        progress(Step.KEYGEN)
        files.prepareKeyDirs()
        val sk = withContext(compute) {
            resetPeakRss()
            val t0 = System.nanoTime()
            fhe.keygen(files.client, files.server, paramSet, primary, others).also {
                val ms = (System.nanoTime() - t0) / 1_000_000
                Timber.tag(TAG).i("keygen $paramSet: $ms ms, peak RSS ${peakRssKb()?.div(1024) ?: "?"} MiB")
            }
        }
        try {
            live()
            AnalyzeFiles.writeAtomic(files.sealedSecret, sealer.seal(sk))
            val back = try {
                sealer.open(files.sealedSecret.readBytes())
            } catch (e: KeyLostException) {
                files.dropKeySet()
                throw Refusal(Fail.INTERNAL, "sealed key does not open: ${e.message}")
            }
            val same = back.contentEquals(sk)
            back.fill(0)
            if (!same) {
                files.dropKeySet()
                throw Refusal(Fail.INTERNAL, "sealed key differs")
            }
        } finally {
            sk.fill(0)
        }
        files.clearUploaded()
        files.isCommitted = false
        files.keysId = newKeysId()
        files.keyInfo = KeyInfo(clock(), AnalyzeFiles.PARTS.associateWith { KeyInfo.sha256(files.partFile(it)) })
        files.paramSet = paramSet
    }

    /** Opens the secret key; a lost key is marked and reported, and nothing is deleted. */
    private fun openSecret(): ByteArray {
        if (!files.sealedSecret.isFile) markLost("no sealed key")
        return try {
            sealer.open(files.sealedSecret.readBytes())
        } catch (e: KeyLostException) {
            markLost(e.message.orEmpty())
        }
    }

    private fun markLost(detail: String): Nothing {
        live()
        files.keysLost = true
        throw Refusal(Fail.KEYS_LOST, detail)
    }

    /** Results under a lost secret key can never be decrypted, so their jobs go too. */
    private suspend fun discardKeys() {
        for (p in files.pendingJobs()) {
            runCatching { api.deleteJob(p.id) }
            files.dropPending(p.id)
        }
        files.dropKeySet()
        sealer.destroy()
        _state.update { it.copy(keys = Keys.NONE, uploaded = emptySet(), pending = 0) }
    }

    private suspend fun submitAndCollect(spec: PendingJob, ct: ByteArray) {
        openSecret().fill(0)
        thenRecount { submitThenCollect(spec, ct) }
    }

    private suspend fun submitThenCollect(spec: PendingJob, ct: ByteArray) {
        progress(Step.SUBMITTING)
        val outer = currentCoroutineContext().job
        val set = files.paramSet ?: throw Refusal(Fail.NO_KEYS)
        // Once the body is out the server may charge: the 202 and its record are not cancellable.
        val p = withContext(NonCancellable) {
            val id = try {
                busyRetry(outer) { api.submit(spec.model, set, ct, outer) }
            } catch (e: ApiException) {
                // SPEC §3 body timeouts: the body is read before a job is reserved, so no charge.
                if (e.status == 400 && e.code == "bad_request") {
                    Timber.tag(TAG).w("submit refused: ${PolyphemusApi.cleanMessage(e.detail)}")
                    throw Refusal(Fail.JOB_SLOW)
                }
                if (e.status == 409 && e.code == "no_keys") uncommit()
                throw e
            }
            val rec = spec.copy(id = id, submittedAt = clock())
            live()
            files.savePending(rec)
            files.keyInfo?.let { files.keyInfo = it.copy(lastUsedAt = rec.submittedAt, jobs = it.jobs + 1) }
            _state.update { s -> s.copy(jobsLeft = s.jobsLeft?.minus(1), pending = s.pending + 1) }
            rec
        }
        progress(Step.QUEUED)
        currentCoroutineContext().ensureActive()
        collect(p, resumed = false)
    }

    /** Ends every operation that can change the server's job count, after its result or error. */
    private suspend fun thenRecount(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _state.update { it.copy(error = describe(e)) }
            throw e
        } finally {
            withContext(NonCancellable) { recount() }
        }
    }

    /** If unreachable, the local count stands. */
    private suspend fun recount() {
        if (generation.get() != opGen) return
        _state.update { it.copy(progress = null) }
        try {
            val me = withTimeoutOrNull(RECOUNT_MS) { api.me() } ?: return
            live()
            applyMe(me)
        } catch (e: IOException) {
            Timber.tag(TAG).i("recount skipped: ${e.message}")
        }
    }

    /** Polls, fetches, decrypts and decodes; the server job and the record go only after that. */
    private suspend fun collect(start: PendingJob, resumed: Boolean) {
        var p = start
        // A resumed job first seen failed may have failed before Fetch read the count.
        var counted = !resumed
        try {
            poll@ while (true) {
                var tookMs = 0L
                val st = getRetry {
                    val t0 = monoMs()
                    api.job(p.id, POLL_WAIT_S).also { tookMs = monoMs() - t0 }
                }
                when (st.state) {
                    "queued", "running" -> {
                        counted = true
                        progress(if (st.state == "queued") Step.QUEUED else Step.EVALUATING)
                        // Not waited (degraded server): re-polling at once would spin.
                        if (tookMs < POLL_WAIT_S * 1000L * 8 / 10) {
                            val after = (st.retryAfterS ?: 0).coerceAtMost(MAX_COOLDOWN_WAIT_S) * 1000
                            delay(maxOf(pollPauseMs, after))
                        }
                    }
                    "done" -> break@poll
                    "failed" -> {
                        files.dropPending(p.id)
                        // SPEC §3 Jobs: a failed job returns its reservation.
                        if (counted) _state.update { s -> s.copy(jobsLeft = s.jobsLeft?.plus(1)) }
                        throw Refusal(Fail.JOB_FAILED, st.error.orEmpty())
                    }
                    else -> throw ApiException(200, "bad_json", "state ${st.state}")
                }
            }
            if (p.doneAt == null) {
                p = p.copy(doneAt = clock())
                live()
                files.savePending(p)
            }
            val res = getRetry { api.result(p.id) }
            progress(Step.DECRYPTING)
            val sk = openSecret()
            val y = try {
                withContext(compute) { fhe.decrypt(files.client, sk, res, p.outputs) }
            } finally {
                sk.fill(0)
            }
            val o = decode(p, y, resumed)
            live()
            try {
                onResult(p, y)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "result not stored")
            }
            _state.update { it.copy(outcome = o) }
        } catch (e: ApiException) {
            if (e.status == 404) {
                files.dropPending(p.id)
                throw Refusal(Fail.JOB_GONE)
            }
            throw e
        }
        try {
            api.deleteJob(p.id)
        } catch (e: IOException) {
            Timber.tag(TAG).i("job delete skipped: ${e.message}")
        }
        files.dropPending(p.id)
    }

    /** One result per pass: the screen shows one at a time and results live only in memory. */
    private suspend fun resumePending() {
        for (p in files.pendingJobs()) {
            if (_state.value.outcome != null) break
            try {
                collect(p, resumed = true)
            } catch (e: Refusal) {
                if (e.fail == Fail.KEYS_LOST || e.fail == Fail.COOLDOWN) throw e
                skipped(e)
            } catch (e: IOException) {
                if (p.expired(clock())) files.dropPending(p.id)
                throw e
            } catch (e: KeystoreUnavailableException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                skipped(e)
            }
        }
    }

    /** Published at once, so it outlasts whatever ends Fetch later. */
    private fun skipped(e: Exception) {
        val f = describe(e)
        Timber.tag(TAG).w(e, "analyze: fetch skipped ${f.kind}")
        _state.update { s -> s.copy(fetchError = s.fetchError ?: f) }
    }

    /** A connection failure without any network is named as such, not as the server's fault. */
    private fun describe(e: Throwable): Failure {
        val f = failureOf(e)
        return if (f.kind in CONNECTION && !online()) Failure(Fail.NO_NETWORK) else f
    }

    /** SPEC §3 Keys: one key PUT or commit per token, so a bare 429 waits on the running one. */
    private suspend fun <T> keyOp(block: suspend () -> T): T = try {
        busyRetry {
            try {
                block()
            } catch (e: ApiException) {
                if (keyOpRunning(e)) progress(Step.WAIT_KEY_OP)
                throw e
            }
        }
    } catch (e: ApiException) {
        if (keyOpRunning(e)) throw Refusal(Fail.KEY_OP_BUSY)
        throw e
    }

    private suspend fun <T> getRetry(block: suspend () -> T): T = retrying(null, ::transient, block)

    /** SPEC §3 slots: 503 `busy` and 429 `too_many_pending` precede the body read; retry later. */
    private suspend fun <T> busyRetry(outer: Job? = null, block: suspend () -> T): T =
        retrying(outer, { it is ApiException && busy(it) }, block)

    /** A `Retry-After` up to [MAX_COOLDOWN_WAIT_S] is waited out; a longer one stops. */
    private suspend fun <T> retrying(outer: Job?, retry: (IOException) -> Boolean, block: suspend () -> T): T {
        var i = 0
        var cooldowns = 0
        while (true) {
            if (outer?.isActive == false) throw CancellationException("cancelled")
            try {
                return block()
            } catch (e: IOException) {
                if (!retry(e)) throw e
                val http = e as? ApiException
                val after = http?.retryAfterS?.takeIf { it > 0 }
                if (http != null && after != null) {
                    if (after > MAX_COOLDOWN_WAIT_S || cooldowns >= MAX_COOLDOWNS) {
                        throw Refusal(Fail.COOLDOWN, retryAfterS = after)
                    }
                    cooldowns++
                    pause(after * 1000, outer)
                } else {
                    if (i >= retryDelaysMs.size) throw e
                    pause(retryDelaysMs[i++], outer)
                }
            }
        }
    }

    /** Under NonCancellable, [outer] still cancels the wait. */
    private suspend fun pause(ms: Long, outer: Job?) {
        if (outer == null) {
            delay(ms)
        } else {
            CoroutineScope(outer + Dispatchers.Default).async(start = CoroutineStart.UNDISPATCHED) { delay(ms) }.await()
        }
    }

    private fun progress(step: Step, done: Long = 0, total: Long = 0, part: Int = 0) =
        _state.update { it.copy(progress = Progress(step, done, total, part)) }

    private class Refusal(val fail: Fail, detail: String = "", val retryAfterS: Long? = null) : IOException(detail)

    companion object {
        private const val TAG = "Analyze"
        private const val POLL_WAIT_S = 30
        /** Also bounds one setup to three `rot` uploads (SPEC §3 Key upload budget). */
        private const val MAX_COMMITS = 3
        private const val MAX_COOLDOWN_WAIT_S = 60L
        private const val MAX_COOLDOWNS = 3
        private const val RECOUNT_MS = 5_000L

        /** contract_specialists.md §2 dimensions, used for the key set when a pack is absent. */
        val SPECIALIST_LAYOUTS = listOf(
            "fundus" to "v2 128 4096 32 128 0",
            "eye" to "v2 128 4096 32 126 2",
            "skin" to "v2 128 4096 16 115 13",
            "tongue" to "v2 128 4096 8 128 0",
        )

        fun newKeysId(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }.toHex()

        /** proc(5): "5" resets VmHWM to the current RSS, so the next read is this op's peak. */
        private fun resetPeakRss() {
            runCatching { File("/proc/self/clear_refs").writeText("5") }
        }

        private fun peakRssKb(): Long? = runCatching {
            File("/proc/self/status").useLines { lines ->
                lines.first { it.startsWith("VmHWM:") }.split(Regex("\\s+"))[1].toLong()
            }
        }.getOrNull()

        fun decode(p: PendingJob, y: DoubleArray, resumed: Boolean): Outcome {
            val job = JobInfo(p.model, p.token, p.submittedAt, resumed, p.capture)
            return if (p.model == "face") {
                val cov = p.cov ?: FaceCovariates()
                Outcome.Face(FaceDecode.decode(FaceMeta.parse(p.meta), y, cov), cov, job)
            } else {
                Outcome.Specialist(p.model, p.token, SpecialistMath.decode(SpecialistMeta.parse(p.meta), y, p.token), job)
            }
        }

        /** Worth retrying: the transport failed or the server was briefly unable. */
        fun transient(e: IOException): Boolean = when (e) {
            is RefusedException, is IntegrityException -> false
            is ApiException -> e.status >= 500 || e.status == 429
            else -> true
        }

        private fun keyOpRunning(e: ApiException) =
            e.status == 429 && e.code == "too_many_pending" && (e.retryAfterS ?: 0) == 0L

        /** Failures on the path to the server; with no network at all they read as NO_NETWORK. */
        val CONNECTION = setOf(Fail.NETWORK, Fail.HOST, Fail.UNREACHABLE, Fail.TIMEOUT, Fail.TLS)

        /** SPEC §3 error codes the screen words itself; null for a code it does not know. */
        fun apiFail(code: String): Fail? = when (code) {
            "bad_code" -> Fail.BAD_CODE
            "rate_limited" -> Fail.RATE_LIMITED
            "no_jobs_left" -> Fail.NO_JOBS
            "too_many_pending" -> Fail.TOO_MANY
            "busy" -> Fail.BUSY
            "fast_down" -> Fail.EVAL_DOWN
            "no_keys", "incomplete", "bad_keys" -> Fail.NO_KEYS
            "unauthorized" -> Fail.CODE_ENDED
            "no_model" -> Fail.NO_MODEL
            "too_large" -> Fail.TOO_LARGE
            "bad_set" -> Fail.NO_LEVEL
            else -> null
        }

        fun busy(e: ApiException): Boolean =
            (e.status == 503 && e.code == "busy") || (e.status == 429 && e.code == "too_many_pending")

        fun failureOf(e: Throwable): Failure = when (e) {
            is Refusal -> Failure(e.fail, e.message.orEmpty(), e.retryAfterS)
            is RefusedException -> Failure(
                when (e.reason) {
                    RefusedException.Reason.OFF -> Fail.OFF
                    RefusedException.Reason.OFFLINE -> Fail.OFFLINE
                    RefusedException.Reason.NO_SERVER -> Fail.NO_SERVER
                    RefusedException.Reason.BAD_URL -> Fail.BAD_URL
                    RefusedException.Reason.CLEARTEXT -> Fail.CLEARTEXT
                    RefusedException.Reason.NO_TOKEN -> Fail.SIGNED_OUT
                    RefusedException.Reason.ORIGIN -> Fail.ORIGIN
                    RefusedException.Reason.TOO_LARGE, RefusedException.Reason.BAD_NAME -> Fail.INTERNAL
                },
            )
            is ApiException -> if (busy(e) && (e.retryAfterS ?: 0) > 0) {
                Failure(Fail.COOLDOWN, retryAfterS = e.retryAfterS)
            } else {
                apiFail(e.code)?.let { Failure(it) } ?: Failure(Fail.SERVER, e.serverMessage)
            }
            is KeyLostException -> Failure(Fail.KEYS_LOST, e.message.orEmpty())
            is KeystoreUnavailableException -> Failure(Fail.KEYSTORE, e.message.orEmpty())
            is IntegrityException, is MetaException -> Failure(Fail.PACK)
            is FheException -> Failure(Fail.INTERNAL)
            is UnknownHostException -> Failure(Fail.HOST)
            is ConnectException, is NoRouteToHostException -> Failure(Fail.UNREACHABLE)
            is SocketTimeoutException -> Failure(Fail.TIMEOUT)
            is SSLException -> Failure(Fail.TLS)
            is IOException -> Failure(Fail.NETWORK)
            else -> Failure(Fail.INTERNAL, e.javaClass.simpleName)
        }
    }
}
