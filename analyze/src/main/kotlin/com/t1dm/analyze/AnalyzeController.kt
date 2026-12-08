package com.t1dm.analyze

import com.t1dm.analyze.client.ApiException
import com.t1dm.analyze.client.IntegrityException
import com.t1dm.analyze.client.ModelEntry
import com.t1dm.analyze.client.PolyphemusApi
import com.t1dm.analyze.client.RefusedException
import com.t1dm.analyze.face.FaceAlign
import com.t1dm.analyze.face.FaceCovariates
import com.t1dm.analyze.face.FaceCrop
import com.t1dm.analyze.face.FaceDecode
import com.t1dm.analyze.face.FaceInput
import com.t1dm.analyze.face.FaceMeta
import com.t1dm.analyze.face.MetaException
import com.t1dm.analyze.pipeline.Embedder
import com.t1dm.analyze.pipeline.ImageLoad
import com.t1dm.analyze.pipeline.Photo
import com.t1dm.analyze.specialist.Projection
import com.t1dm.analyze.specialist.SkinMeta
import com.t1dm.analyze.specialist.SpecialistMath
import com.t1dm.analyze.specialist.SpecialistMeta
import com.t1dm.analyze.specialist.SpecialistModel
import com.t1dm.analyze.specialist.SpecialistPrep
import com.t1dm.analyze.store.AnalyzeFiles
import com.t1dm.analyze.store.Sealer
import com.t1dm.fhe.CkksClient
import com.t1dm.fhe.FheException
import com.t1dm.sync.TokenStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.IOException

/** Runs the analysis flow (docs/ANALYZE.md); one operation at a time, state in [state]. */
class AnalyzeController(
    private val files: AnalyzeFiles,
    private val api: PolyphemusApi,
    private val settings: AnalyzeSettings,
    private val tokens: TokenStore,
    private val sealer: Sealer,
    private val fhe: CkksClient,
    private val scope: CoroutineScope,
    /** True on an unmetered network; the setup's large transfers wait for one unless overridden. */
    private val unmetered: () -> Boolean,
    private val landmarks: () -> com.t1dm.analyze.pipeline.Landmarks,
    private val compute: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Default,
) {
    private val _state = MutableStateFlow(AnalyzeState())
    val state: StateFlow<AnalyzeState> = _state.asStateFlow()
    private val lock = Mutex()
    private var manifest: List<ModelEntry> = emptyList()
    private var running: Job? = null

    init {
        scope.launch { lock.withLock { publishLocal() } }
    }

    fun refresh() = launchOp { refreshRemote() }

    fun redeem(code: String) = launchOp {
        val r = api.redeem(code.trim())
        tokens.put(AnalyzeKeys.TOKEN_ID, r.token)
        _state.update { it.copy(signedIn = true, jobsLeft = r.jobsLeft) }
        refreshRemote()
    }

    /** Pack downloads, key generation, key upload (missing parts only) and commit. */
    fun setup() = launchOp {
        if (!unmetered() && !settings.meteredOk()) throw Refusal(Fail.METERED)
        refreshRemote()
        for (e in manifest.filter { it.available }) ensurePack(e)
        if (files.hasKeySet() && files.isCommitted) return@launchOp
        val lost = !files.isCommitted && (AnalyzeFiles.PARTS - files.uploadedParts()).isNotEmpty() && !files.serverPartsPresent()
        if (!files.hasKeySet() || lost) keygen()
        publishLocal()
        for (part in AnalyzeFiles.PARTS - files.uploadedParts()) {
            if (!unmetered() && !settings.meteredOk()) throw Refusal(Fail.METERED)
            val f = files.partFile(part)
            progress(Step.UPLOAD, 0, f.length(), part)
            api.putKey(part, f) { sent, total -> progress(Step.UPLOAD, sent, total, part) }
            files.markUploaded(part)
            _state.update { it.copy(uploaded = files.uploadedParts()) }
        }
        progress(Step.COMMIT)
        api.commitKeys()
        files.isCommitted = true
        files.dropServerParts()
        publishLocal()
        refreshRemote()
    }

    fun runFace(photo: Photo, cov: FaceCovariates) = launchOp {
        val entry = runnable("face")
        val dir = ensurePack(entry)
        val meta = FaceMeta.parse(File(dir, "heads_packed.json").readText())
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
        val y = evaluate("face", ct, meta.o)
        _state.update { it.copy(outcome = Outcome.Face(FaceDecode.decode(meta, y, cov))) }
    }

    fun runSpecialist(id: String, photo: Photo, modality: String, skin: SkinMeta?) = launchOp {
        val model = SpecialistModel.of(id) ?: throw Refusal(Fail.UNAVAILABLE)
        val entry = runnable(id)
        val dir = ensurePack(entry)
        val meta = SpecialistMeta.parse(File(dir, "heads_packed.json").readText())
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
            if (modality == "dermoscopic") img = SpecialistPrep.dermoscopicCrop(img)
            img = ImageLoad.jpegRoundTrip(SpecialistPrep.sizeCap(img, fundus = id == "fundus"))
            val sized = SpecialistPrep.resize(img, meta.res)
            val z = Embedder(File(dir, pteName), meta.res).use { emb ->
                SpecialistMath.aggregate(SpecialistPrep.views(sized, modality, meta.tta).map { emb.embed(SpecialistPrep.chw(it)) })
            }
            val e = Projection.parse(File(dir, "proj.bin").readBytes()).apply(z)
            progress(Step.ENCRYPT)
            SpecialistMath.input(model, meta, e, modality, skin)
        }
        val ct = withContext(compute) { fhe.encrypt(files.client, File(dir, "heads_packed.hdr"), "", x) }
        val y = evaluate(id, ct, meta.o)
        _state.update { it.copy(outcome = Outcome.Specialist(id, modality, SpecialistMath.decode(meta, y, modality))) }
    }

    /** Deletes the server key set when reachable, then the token, the local keys and the packs. */
    fun forget() = launchOp {
        runCatching { api.deleteKeys() }.onFailure { Timber.tag(TAG).i("key delete skipped: ${it.message}") }
        wipeLocal()
    }

    /** Local only: for the app-wide data reset. */
    suspend fun wipeLocal() {
        tokens.remove(AnalyzeKeys.TOKEN_ID)
        files.wipe()
        sealer.destroy()
        manifest = emptyList()
        _state.value = AnalyzeState()
    }

    fun dismiss() = _state.update { it.copy(error = null, outcome = null) }

    fun cancel() {
        running?.cancel()
    }

    internal suspend fun awaitIdle() {
        running?.join()
    }

    private fun launchOp(block: suspend () -> Unit) {
        if (running?.isActive == true) return
        running = scope.launch {
            lock.withLock {
                _state.update { it.copy(error = null) }
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    val f = failureOf(e)
                    if (f.kind == Fail.SIGNED_OUT) tokens.remove(AnalyzeKeys.TOKEN_ID)
                    Timber.tag(TAG).w(e, "analyze: ${f.kind}")
                    _state.update { it.copy(error = f) }
                } finally {
                    _state.update { it.copy(progress = null) }
                    publishLocal()
                }
            }
        }
    }

    private suspend fun refreshRemote() {
        if (tokens.get(AnalyzeKeys.TOKEN_ID) == null) return
        val me = api.me()
        manifest = api.models().filter { it.id in PolyphemusApi.MODEL_IDS }
        if (me.keys != "ready" && files.isCommitted) {
            files.isCommitted = false
            files.clearUploaded()
        }
        _state.update { it.copy(jobsLeft = me.jobsLeft) }
        publishLocal()
    }

    private suspend fun publishLocal() {
        val signed = runCatching { tokens.get(AnalyzeKeys.TOKEN_ID) != null }.getOrDefault(false)
        val keys = when {
            !files.hasKeySet() -> Keys.NONE
            files.isCommitted -> Keys.READY
            else -> Keys.LOCAL
        }
        val models = PolyphemusApi.MODEL_IDS.map { id ->
            val e = manifest.firstOrNull { it.id == id }
            ModelState(id, e?.available == true, if (e?.available == true) packProblem(e) else Fail.UNAVAILABLE)
        }
        val revealable = runCatching {
            val meta = FaceMeta.parse(File(files.modelDir("face"), "heads_packed.json").readText())
            meta.groups.filter { it in meta.revealable }
        }.getOrDefault(emptyList())
        _state.update {
            it.copy(signedIn = signed, keys = keys, uploaded = files.uploadedParts(), models = models, revealable = revealable)
        }
    }

    private fun packProblem(e: ModelEntry): Fail? {
        val names = e.files.map { it.name }.toSet()
        val need = listOf("heads_packed.json", "heads_packed.hdr") + if (e.id == "face") emptyList() else listOf("proj.bin")
        if (!names.containsAll(need) || names.none { it.endsWith(".pte") }) return Fail.PACK
        return null
    }

    private fun runnable(id: String): ModelEntry {
        if (!files.hasKeySet() || !files.isCommitted) throw Refusal(Fail.NO_KEYS)
        val e = manifest.firstOrNull { it.id == id } ?: throw Refusal(Fail.UNAVAILABLE)
        if (!e.available) throw Refusal(Fail.UNAVAILABLE)
        packProblem(e)?.let { throw Refusal(it) }
        return e
    }

    /** Downloads whichever of [e]'s files are missing or differ from the manifest. */
    private suspend fun ensurePack(e: ModelEntry): File {
        val dir = files.modelDir(e.id)
        val record = File(dir, "verified")
        val have = if (record.isFile) record.readLines().mapNotNull { l -> l.split(' ').takeIf { it.size == 2 } }
            .associate { it[0] to it[1] } else emptyMap()
        val stale = e.files.filter { f -> have[f.name] != f.sha256 || !File(dir, f.name).isFile }
        if (stale.isEmpty()) return dir
        dir.mkdirs()
        val keep = have.filterKeys { k -> e.files.any { it.name == k && it.sha256 == have[k] } }.toMutableMap()
        for (f in stale) {
            progress(Step.DOWNLOAD, 0, f.size, f.name)
            api.download(e.id, f, File(dir, f.name)) { n, t -> progress(Step.DOWNLOAD, n, t, f.name) }
            keep[f.name] = f.sha256
            record.writeText(keep.entries.joinToString("\n") { "${it.key} ${it.value}" })
        }
        dir.listFiles()?.filter { it.name != "verified" && e.files.none { f -> f.name == it.name } }?.forEach { it.delete() }
        return dir
    }

    private suspend fun keygen() {
        val face = manifest.firstOrNull { it.id == "face" && it.available } ?: throw Refusal(Fail.UNAVAILABLE, "face")
        val primary = File(files.modelDir(face.id), "heads_packed.hdr")
        if (!primary.isFile) throw Refusal(Fail.PACK, "face heads_packed.hdr")
        files.layouts.mkdirs()
        val others = SPECIALIST_LAYOUTS.map { (id, line) ->
            File(files.modelDir(id), "heads_packed.hdr").takeIf { it.isFile }
                ?: File(files.layouts, "$id.hdr").also { it.writeText(line + "\n") }
        }
        progress(Step.KEYGEN)
        files.prepareKeyDirs()
        val sk = withContext(compute) { fhe.keygen(files.client, files.server, primary, others) }
        try {
            files.sealedSecret.writeBytes(sealer.seal(sk))
        } finally {
            sk.fill(0)
        }
        files.clearUploaded()
        files.isCommitted = false
    }

    private suspend fun evaluate(model: String, ct: ByteArray, outputs: Int): DoubleArray {
        progress(Step.QUEUED)
        val id = api.submit(model, ct)
        runCatching { _state.update { s -> s.copy(jobsLeft = s.jobsLeft?.minus(1)) } }
        while (true) {
            val st = api.job(id, POLL_WAIT_S)
            when (st.state) {
                "queued" -> progress(Step.QUEUED)
                "running" -> progress(Step.EVALUATING)
                "failed" -> throw Refusal(Fail.JOB_FAILED, st.error.orEmpty())
                "done" -> break
            }
        }
        val res = api.result(id)
        runCatching { api.deleteJob(id) }
        progress(Step.DECRYPTING)
        val sk = sealer.open(files.sealedSecret.readBytes())
        return try {
            withContext(compute) { fhe.decrypt(files.client, sk, res, outputs) }
        } finally {
            sk.fill(0)
        }
    }

    private fun progress(step: Step, done: Long = 0, total: Long = 0, part: String? = null) =
        _state.update { it.copy(progress = Progress(step, done, total, part)) }

    private class Refusal(val fail: Fail, detail: String = "") : IOException(detail)

    companion object {
        private const val TAG = "Analyze"
        private const val POLL_WAIT_S = 30

        /** contract_specialists.md §2 dimensions, used for the key set when a pack is absent. */
        val SPECIALIST_LAYOUTS = listOf(
            "fundus" to "v2 128 4096 32 128 0",
            "eye" to "v2 128 4096 32 126 2",
            "skin" to "v2 128 4096 16 115 13",
            "tongue" to "v2 128 4096 8 128 0",
        )

        fun failureOf(e: Throwable): Failure = when (e) {
            is Refusal -> Failure(e.fail, e.message.orEmpty())
            is RefusedException -> Failure(
                when (e.reason) {
                    RefusedException.Reason.OFF -> Fail.OFF
                    RefusedException.Reason.OFFLINE -> Fail.OFFLINE
                    RefusedException.Reason.NO_SERVER -> Fail.NO_SERVER
                    RefusedException.Reason.CLEARTEXT -> Fail.CLEARTEXT
                    RefusedException.Reason.NO_TOKEN -> Fail.SIGNED_OUT
                    RefusedException.Reason.TOO_LARGE, RefusedException.Reason.BAD_NAME -> Fail.INTERNAL
                },
            )
            is ApiException -> Failure(
                when (e.code) {
                    "bad_code" -> Fail.BAD_CODE
                    "rate_limited" -> Fail.RATE_LIMITED
                    "no_jobs_left" -> Fail.NO_JOBS
                    "too_many_pending" -> Fail.TOO_MANY
                    "no_keys", "incomplete", "bad_keys" -> Fail.NO_KEYS
                    "unauthorized" -> Fail.SIGNED_OUT
                    "no_model" -> Fail.UNAVAILABLE
                    else -> Fail.SERVER
                },
                "${e.status} ${e.code}",
            )
            is IntegrityException, is MetaException -> Failure(Fail.PACK, e.message.orEmpty())
            is FheException -> Failure(Fail.INTERNAL, e.message.orEmpty())
            is IOException -> Failure(Fail.NETWORK, e.message.orEmpty())
            else -> Failure(Fail.INTERNAL, e.message ?: e.javaClass.simpleName)
        }
    }
}
