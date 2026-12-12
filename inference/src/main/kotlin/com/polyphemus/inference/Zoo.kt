package com.polyphemus.inference

import com.polyphemus.core.common.NativeCore
import com.polyphemus.core.common.PolyphemusDispatchers
import com.polyphemus.core.model.BackendId
import com.polyphemus.core.model.ForecastStatus
import com.polyphemus.core.model.ModelPrediction
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.File

/** SPEC/zoo.md §2. */
data class ZooDescriptor(
    val id: String,
    val artifact: String,
    val model: String,
    val causal: Boolean,
    val ctxSteps: Int,
    val zoneSteps: Int,
    val interpMaxSteps: Int,
    val clampMin: Double,
    val clampMax: Double,
    /** `[levels][zoneSteps]` mg/dL, levels in SPEC/invariants.md §6 order. */
    val bandOffsets: List<List<Double>>,
) {
    companion object {
        const val FORMAT = "t1dm-zoo-1"
        private const val N_LEVELS = 7
        private const val MEDIAN_LEVEL = 3

        /** Any `t1dm-zoo` format is ours: an unknown version is refused, never misparsed. */
        fun claims(obj: JSONObject): Boolean = obj.optString("format").startsWith("t1dm-zoo")

        /** Throws [IllegalArgumentException] naming the first fault. */
        fun parse(obj: JSONObject): ZooDescriptor {
            require(obj.optString("format") == FORMAT) { "format ${obj.optString("format")} not supported" }
            val engine = obj.optString("engine")
            require(engine == "executorch_xnnpack_fp32") { "engine $engine not supported" }
            val zone = obj.getInt("zone_steps")
            val levels = obj.getJSONArray("quantile_levels")
            require(levels.length() == N_LEVELS && levels.getDouble(MEDIAN_LEVEL) == 0.5) {
                "quantile_levels not the 7-level fan"
            }
            val off = obj.getJSONArray("band_offsets_mgdl")
            require(off.length() == N_LEVELS) { "band_offsets_mgdl has ${off.length()} rows" }
            val offsets = (0 until N_LEVELS).map { i ->
                val row = off.getJSONArray(i)
                require(row.length() == zone) { "band_offsets_mgdl row $i has ${row.length()} steps" }
                (0 until zone).map { row.getDouble(it) }
            }
            val clamp = obj.getJSONArray("bg_clamp_mgdl")
            val d = ZooDescriptor(
                id = obj.getString("id"),
                artifact = obj.getString("artifact"),
                model = obj.optString("model"),
                causal = obj.getBoolean("causal"),
                ctxSteps = obj.getInt("ctx_steps"),
                zoneSteps = zone,
                interpMaxSteps = obj.getInt("gap_fill_interp_max_steps"),
                clampMin = clamp.getDouble(0),
                clampMax = clamp.getDouble(1),
                bandOffsets = offsets,
            )
            require(d.ctxSteps > 0 && d.zoneSteps > 0 && d.clampMin < d.clampMax) { "bad geometry" }
            return d
        }
    }
}

/** One forward: `bg [1,C]`, `insulin [1,C+Z]`, `carb [1,C+Z]` -> `median [1,Z]`; single-thread. */
interface ZooRunner {
    fun run(bg: FloatArray, insulin: FloatArray, carb: FloatArray): FloatArray
    fun close() {}
}

/** Per-slot units (bolus plus basal) and grams over the grid, each dose at its onset slot. */
class RawDoses(val insulinU: DoubleArray, val carbG: DoubleArray)

fun interface RawDoseSource {
    suspend fun slots(gridStartMs: Long, nSteps: Int): RawDoses
}

/** [history] ends at [anchorTsMs], the latest measured reading, NaN where unmeasured. */
class ZooInput(
    val cycleTsMs: Long,
    val anchorTsMs: Long,
    val sourceId: String?,
    val history: DoubleArray,
    val doses: RawDoseSource,
)

/** SPEC/zoo.md §5: forecasts and backtests; selection lives in [InferenceController.onZoo]. */
class ZooController(
    private val native: NativeCore,
    private val dispatchers: PolyphemusDispatchers,
    private val modelsDir: File,
    /** The app-wide selection; only a zoo id here gets a live runner. */
    private val selectedId: () -> String?,
    private val loader: (ZooDescriptor, File) -> ZooRunner,
) {
    private class Loaded(val desc: ZooDescriptor, val runner: ZooRunner)

    private val mutex = Mutex()
    private val descs = LinkedHashMap<String, ZooDescriptor>()
    /** The selected zoo model alone. */
    private var live: Loaded? = null
    /** An unselected model loaded for one backtest. */
    private var scratch: Loaded? = null
    /** Apart from [scratch], so a panel preview never stops a backtest. */
    private var previewSlot: Loaded? = null
    private val previewCache = HashMap<String, ModelPrediction>()
    private val _models = MutableStateFlow<List<ZooDescriptor>>(emptyList())
    val models: StateFlow<List<ZooDescriptor>> = _models.asStateFlow()

    private val _predictions = MutableStateFlow<List<ModelPrediction>>(emptyList())
    val predictions: StateFlow<List<ModelPrediction>> = _predictions.asStateFlow()

    fun descriptorOf(id: String): ZooDescriptor? = _models.value.firstOrNull { it.id == id }

    /** Parses every descriptor; loads none until [runLive] or [backtest] needs one. */
    suspend fun refresh() = mutex.withLock {
        withContext(dispatchers.inference) {
            close(live); live = null
            close(scratch); scratch = null
            close(previewSlot); previewSlot = null
            previewCache.clear()
            descs.clear()
            val files = modelsDir.listFiles { f -> f.isFile && f.name.endsWith(".descriptor.json") }.orEmpty()
            for (f in files.sortedBy { it.name }) {
                val obj = runCatching { JSONObject(f.readText()) }.getOrNull() ?: continue
                if (!ZooDescriptor.claims(obj)) continue
                val d = runCatching { ZooDescriptor.parse(obj) }
                    .onFailure { Timber.tag(TAG).w("zoo descriptor %s refused: %s", f.name, it.message) }
                    .getOrNull() ?: continue
                if (File(modelsDir, d.artifact).isFile) descs[d.id] = d
                else Timber.tag(TAG).w("zoo model %s: %s missing", d.id, d.artifact)
            }
            _models.value = descs.values.toList()
            _predictions.value = _predictions.value.filter { it.modelId in descs }
        }
    }

    /** History steps the selected model reads: context plus room for the gap fill to bracket. */
    fun historySteps(): Int = selectedId()?.let(::descriptorOf)?.let { it.ctxSteps + it.interpMaxSteps } ?: 0

    /** Forecasts with the selected zoo model alone; any other selection closes the live runner. */
    suspend fun runLive(input: ZooInput, nowMs: Long, freshnessMs: Long) {
        val id = selectedId()?.takeIf { descriptorOf(it) != null }
        mutex.withLock {
            if (live?.desc?.id != id) withContext(dispatchers.inference) { close(live); live = null }
        }
        _predictions.value = listOfNotNull(id?.let { forecast(it, input) })
            .map { it.copy(stale = nowMs - it.anchorTsMs > freshnessMs) }
    }

    /** No zoo model selected: closes the live runner and drops its forecast. */
    suspend fun idle() {
        mutex.withLock { withContext(dispatchers.inference) { close(live); live = null } }
        _predictions.value = emptyList()
    }

    private fun close(l: Loaded?) { l?.let { runCatching { it.runner.close() } } }

    /** Caller holds [mutex] on `inference`. The selection goes live; others replace [scratch]. */
    private fun runnerLocked(id: String, preview: Boolean): ZooRunner? {
        live?.takeIf { it.desc.id == id }?.let { return it.runner }
        (if (preview) previewSlot else scratch)?.takeIf { it.desc.id == id }?.let { return it.runner }
        val d = descs[id] ?: return null
        val l = runCatching { Loaded(d, loader(d, File(modelsDir, d.artifact))) }
            .onFailure { Timber.tag(TAG).w(it, "zoo model %s failed to load", id) }
            .getOrNull() ?: return null
        when {
            id == selectedId() -> { close(live); live = l }
            preview -> { close(previewSlot); previewSlot = l }
            else -> { close(scratch); scratch = l }
        }
        return l.runner
    }

    /** Display only; reuses the last fan while no newer reading anchors one. */
    suspend fun preview(modelId: String, input: ZooInput): ModelPrediction? {
        mutex.withLock { previewCache[modelId] }
            ?.takeIf { it.anchorTsMs == input.anchorTsMs && it.sourceId == input.sourceId }
            ?.let { return it }
        return forecast(modelId, input, preview = true)?.also { p -> mutex.withLock { previewCache[modelId] = p } }
    }

    /** Null when the model is gone, the end reading is unmeasured, or the forward threw. */
    suspend fun forecast(modelId: String, input: ZooInput, preview: Boolean = false): ModelPrediction? {
        val desc = descriptorOf(modelId) ?: return null
        val window = native.zooBgWindow(input.history, desc.ctxSteps, desc.interpMaxSteps) ?: return null
        val n = desc.ctxSteps + desc.zoneSteps
        val raw = input.doses.slots(input.anchorTsMs - (desc.ctxSteps - 1) * STEP_MS, n)
        fun zoned(src: DoubleArray) = FloatArray(n) { if (desc.causal && it >= desc.ctxSteps) 0f else src[it].toFloat() }
        val ins = zoned(raw.insulinU)
        val carb = zoned(raw.carbG)
        val t0 = System.nanoTime()
        val median = mutex.withLock {
            withContext(dispatchers.inference) {
                val runner = runnerLocked(modelId, preview) ?: return@withContext null
                runCatching { runner.run(window, ins, carb) }
                    .onFailure { Timber.tag(TAG).w(it, "zoo %s forward failed", modelId) }
                    .getOrNull()
            }
        } ?: return null
        val ok = median.size == desc.zoneSteps && median.all { it.isFinite() }
        val line = if (ok) median.map { it.toDouble().coerceIn(desc.clampMin, desc.clampMax) } else emptyList()
        return ModelPrediction(
            modelId = modelId,
            cycleTsMs = input.cycleTsMs,
            anchorTsMs = input.anchorTsMs,
            sourceId = input.sourceId,
            stepMs = STEP_MS,
            medianBg = line,
            bandsMgdl = if (ok) native.zooFan(line, desc.bandOffsets, desc.clampMin, desc.clampMax) else emptyList(),
            nQuantiles = desc.bandOffsets.size,
            lastBg = window.last().toDouble(),
            status = if (ok) ForecastStatus.OK else ForecastStatus.NON_FINITE,
            backend = BackendId.EXECUTORCH_XNNPACK_FP32,
            selected = false,
            stale = false,
            latencyMs = (System.nanoTime() - t0) / 1e6,
        )
    }

    suspend fun <O> backtest(
        modelId: String,
        origins: List<O>,
        inputAt: suspend (O) -> ZooInput?,
        onProgress: (done: Int, total: Int) -> Unit,
    ): List<ModelPrediction> {
        val out = ArrayList<ModelPrediction>()
        try {
            origins.forEachIndexed { i, o ->
                inputAt(o)?.let { forecast(modelId, it) }?.let { out += it }
                onProgress(i + 1, origins.size)
            }
        } finally {
            withContext(NonCancellable) {
                mutex.withLock {
                    if (scratch?.desc?.id == modelId) withContext(dispatchers.inference) { close(scratch); scratch = null }
                }
            }
        }
        return out
    }

    private companion object {
        const val TAG = "Zoo"
        const val STEP_MS = 300_000L
    }
}
