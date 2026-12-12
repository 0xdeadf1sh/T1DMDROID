package com.polyphemus.core.nativecore

import com.polyphemus.core.common.GameWorld
import com.polyphemus.core.common.GolfWorld
import com.polyphemus.core.common.NativeCore
import com.polyphemus.core.model.GolfTuning
import com.polyphemus.core.model.AlarmFanEdges
import com.polyphemus.core.model.LoraGuardOpts
import com.polyphemus.core.model.LoraGuardReport
import com.polyphemus.core.model.CarTuning
import com.polyphemus.core.model.ClarkeZone
import com.polyphemus.core.model.DtsZone
import com.polyphemus.core.model.ConformalFit
import com.polyphemus.core.model.Obstacle
import com.polyphemus.core.model.TerrainSpec
import com.polyphemus.core.model.AdvancedStats
import com.polyphemus.core.model.ClinicalCuts
import com.polyphemus.core.model.BasalSchedule
import com.polyphemus.core.common.NativeHead
import com.polyphemus.core.model.GraphInput
import com.polyphemus.core.model.HeadSpec
import com.polyphemus.core.model.LoraConfig
import com.polyphemus.core.model.LoraProgressSink
import com.polyphemus.core.model.LoraSample
import com.polyphemus.core.model.LoraTrainOpts
import com.polyphemus.core.model.LoraTrainResult
import com.polyphemus.core.model.LoraWeights
import com.polyphemus.core.model.StatSample
import com.polyphemus.core.model.CurveEvent
import com.polyphemus.core.model.CurveKind
import com.polyphemus.core.model.DoseRecord
import com.polyphemus.core.model.PointDose
import com.polyphemus.core.model.PointKind
import com.polyphemus.core.model.DecodedAdvert
import com.polyphemus.core.model.ForecastWindow
import com.polyphemus.core.model.MetricsConfig
import com.polyphemus.core.model.MetricsSuite
import com.polyphemus.core.model.BolusPk
import com.polyphemus.core.model.InsulinFamily
import com.polyphemus.core.model.InsulinPresetSpec
import com.polyphemus.core.model.Forecast
import com.polyphemus.core.model.ForecastStatus
import com.polyphemus.core.model.ModelDescriptor
import com.polyphemus.core.model.PredictedTime
import com.polyphemus.core.common.RunWorld
import com.polyphemus.core.model.RunEvent
import com.polyphemus.core.model.RunSound
import com.polyphemus.core.model.RunSpec
import com.polyphemus.core.model.RunStage
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** Pure-Kotlin stand-in for host-only builds, where there is no .so to load. */
open class StubNativeCore : NativeCore {
    override fun roundtrip(msg: String): String = "polyphemus-core(stub):$msg"

    override fun decodeAdvert(payload: ByteArray): DecodedAdvert? =
        TODO("Phase 1: native decode_advert")

    override fun advertCrc32(payload: ByteArray): Long =
        TODO("Phase 1: native advert_crc32")

    override fun kovatchevF(mgdl: Double): Double =
        TODO("Phase 1: native kovatchev_f")

    override fun kovatchevFInv(risk: Double): Double =
        TODO("Phase 1: native kovatchev_f_inv")

    override fun parseDescriptor(json: String): ModelDescriptor? =
        TODO("Phase 2: native parse_descriptor")

    override fun causalSmooth(series: List<Double>, clampMin: Double?, clampMax: Double?, window: Int): List<Double> =
        TODO("Phase 2: native causal_smooth")

    override fun normalizeSample(desc: ModelDescriptor, raw: List<Double>): List<Double> =
        TODO("Phase 2: native normalize_sample")

    override fun denormalizeSample(desc: ModelDescriptor, z: List<Double>): List<Double> =
        TODO("Phase 2: native denormalize_sample")

    override fun buildGraphInput(
        desc: ModelDescriptor,
        bg: List<Double>,
        doses: List<List<Double>>,
        announced: List<List<Double>>?,
        gapPatches: List<Int>,
        smoothingWindow: Int,
    ): GraphInput = TODO("Phase 2: native build_graph_input")

    override fun assembleDecode(
        desc: ModelDescriptor,
        headRaw: List<Double>,
        anchor: Double,
        carrySpread: List<Double>,
    ): Forecast = TODO("Phase 2: native assemble_decode")

    override fun bandLine(desc: ModelDescriptor, f: Forecast, tau: Double): List<Double> =
        TODO("Phase 2: native band_line")

    override fun bandLineAt(desc: ModelDescriptor, qTauRisk: List<Double>, tau: Double): List<Double> =
        TODO("Phase 2: native band_line_at")

    // No host-side head; a plausible one would be worse than none.
    override fun headOpen(bytes: ByteArray, spec: HeadSpec): NativeHead? = null

    override fun loraTrain(
        head: NativeHead,
        desc: ModelDescriptor,
        samples: List<LoraSample>,
        config: LoraConfig,
        opts: LoraTrainOpts,
        progress: LoraProgressSink?,
    ): LoraTrainResult = TODO("Phase 2: native lora_train")

    override fun loraGuard(
        head: NativeHead,
        desc: ModelDescriptor,
        samples: List<LoraSample>,
        weights: LoraWeights,
        opts: LoraGuardOpts,
    ): LoraGuardReport = TODO("Phase 2: native lora_guard")

    override fun loraGuardOptsFit(): LoraGuardOpts = TODO("Phase 2: native lora_guard_opts_fit")

    override fun loraNew(
        config: LoraConfig,
        headSha256: String,
        dModel: Int,
        hidden: Int,
        outDim: Int,
        seed: Long,
    ): LoraWeights = TODO("Phase 2: native lora_new")

    override fun loraSerialize(w: LoraWeights): ByteArray = TODO("Phase 2: native lora_serialize")

    override fun loraDeserialize(bytes: ByteArray): LoraWeights? = null

    override fun forecastDegeneracyCheck(desc: ModelDescriptor, forecast: Forecast): ForecastStatus =
        TODO("Phase 2: native forecast_degeneracy_check")

    // Fails OPEN: the predicted hour is optional and never blocks the BG path.
    override fun decodeTime(timeLogits: List<Double>, nBins: Int, binHours: Double): PredictedTime? = null

    // Curve math is pure, so the stub ports polyphemus-core::curve; golden-checked vs Rust/sim.

    override fun gamma(total: Double, k: Double, theta: Double, durMin: Double): List<Double> {
        val n = (durMin / DT_MIN).toInt()
        if (n <= 0) return listOf(0.0)
        val h = DT_MIN / GAMMA_CURVE_SUBSTEPS
        val v = DoubleArray(n)
        for (i in 0 until n) {
            var acc = 0.0
            for (j in 0 until GAMMA_CURVE_SUBSTEPS) {
                val t = ((i * GAMMA_CURVE_SUBSTEPS + j) + 0.5) * h
                acc += t.pow(k - 1.0) * exp(-t / theta)
            }
            v[i] = acc / GAMMA_CURVE_SUBSTEPS
        }
        taperTail(v)
        val area = v.sum()
        if (area > 0.0) for (i in 0 until n) v[i] *= total / area
        return v.asList()
    }

    override fun bateman(total: Double, durMin: Double, ka: Double, ke: Double): List<Double> {
        val n = (durMin / DT_MIN).toInt()
        if (n <= 0) return listOf(0.0)
        val kaEff = maxOf(ka, ke + 1e-3)
        val curve = DoubleArray(n)
        for (i in 0 until n) {
            val th = i * (DT_MIN / 60.0)
            curve[i] = maxOf(0.0, exp(-ke * th) - exp(-kaEff * th))
        }
        taperTail(curve)
        val onset = (BASAL_ONSET_RAMP_HOURS * 60.0 / DT_MIN).toInt()
        if (onset in 1 until n) for (i in 0 until onset) curve[i] *= smootherstep(i.toDouble() / onset)
        val area = curve.sum()
        if (area > 0.0) for (i in 0 until n) curve[i] *= total / area
        return curve.asList()
    }

    private fun smootherstep(s: Double) = s * s * s * (s * (s * 6.0 - 15.0) + 10.0)

    private fun taperTail(curve: DoubleArray) {
        val n = curve.size
        val tail = (n * CURVE_TAIL_CLIP_FRACTION).toInt()
        if (tail !in 1 until n) return
        val start = n - tail
        for (j in 0 until tail) {
            val s = when {
                tail == 1 -> 1.0
                j == tail - 1 -> 0.0
                else -> 1.0 - j.toDouble() / (tail - 1)
            }
            curve[start + j] *= smootherstep(s)
        }
    }

    override fun bolusPkForDose(doseU: Double, k: Double, theta: Double, diaBaseHours: Double): BolusPk {
        val x = sqrt(maxOf(doseU, 0.5)) - sqrt(5.0)
        val durH = (diaBaseHours + BOLUS_DIA_DOSE_SCALE * x).coerceIn(BOLUS_DIA_MIN_HOURS, BOLUS_DIA_MAX_HOURS)
        return BolusPk(k, theta * (1.0 + BOLUS_THETA_DOSE_SLOPE * x), durH * 60.0)
    }

    override fun insulinPresetCatalog(): List<InsulinPresetSpec> {
        // Transcribed from the Rust `insulin_preset_catalog()`.
        fun rapid(label: String, k: Double, theta: Double, dia: Double, cite: String) =
            InsulinPresetSpec(InsulinFamily.RapidGamma, label, k, theta, dia, 0.0, 0.0, 0.0, cite)
        fun basal(label: String, ka: Double, ke: Double, actionH: Double) =
            InsulinPresetSpec(InsulinFamily.BasalBateman, label, 0.0, 0.0, 0.0, ka, ke, actionH * 60.0, "Label half-life")
        return listOf(
            rapid("Aspart - NovoRapid/Novolog", 3.0, 30.0, 4.0, "Simulator shape"),
            rapid("Faster aspart - Fiasp", 2.55, 35.0, 3.4, "Simulator shape"),
            rapid("Lispro - Humalog", 3.0, 30.0, 4.0, "Simulator shape"),
            rapid("Ultra-rapid lispro - Lyumjev", 2.55, 35.0, 3.4, "Simulator shape"),
            basal("Glargine U100 - Lantus", 0.477, 0.0499, 73.0),
            basal("Glargine U300 - Toujeo", 0.156, 0.0377, 101.0),
            basal("Degludec - Tresiba", 0.187, 0.0277, 133.0),
        )
    }

    override fun bucketize(
        events: List<CurveEvent>,
        gridStartMs: Long,
        nSteps: Int,
        kind: CurveKind,
    ): List<Double> {
        require(nSteps >= 0) { "bucketize n_steps must be >= 0, got $nSteps" }
        val grid = DoubleArray(nSteps)
        for (ev in events) {
            if (ev.kind != kind) continue
            val offset = ((ev.startMs - gridStartMs).toDouble() / STEP_MS).roundToLong()
            for (j in ev.values.indices) {
                val idx = offset + j
                if (idx in 0 until nSteps.toLong()) grid[idx.toInt()] += ev.values[j]
            }
        }
        return grid.asList()
    }

    override fun onBoard(events: List<CurveEvent>, atMs: Long, kind: CurveKind): Double {
        var acc = 0.0
        for (ev in events) {
            if (ev.kind != kind) continue
            for (j in ev.values.indices) {
                if (ev.startMs + j * ev.stepMs >= atMs) acc += ev.values[j]
            }
        }
        return acc
    }

    override fun extendBasal(schedule: BasalSchedule, fromMs: Long, toMs: Long): List<CurveEvent> {
        require(toMs >= fromMs) { "extend_basal window inverted: from $fromMs > to $toMs" }
        val tzMs = schedule.tzOffsetMin.toLong() * MIN_MS
        val out = ArrayList<CurveEvent>()
        for (dose in schedule.doses) {
            if (dose.durationMin <= 0.0 || dose.doseU == 0.0) continue
            val diaMs = (dose.durationMin * MIN_MS).toLong()
            val todMs = dose.timeOfDayMin.toLong() * MIN_MS
            val firstDay = Math.floorDiv(fromMs - diaMs + tzMs, DAY_MS)
            val lastDay = Math.floorDiv(toMs + tzMs, DAY_MS)
            val values = bateman(dose.doseU, dose.durationMin, dose.kaPerHour, dose.kePerHour)
            var day = firstDay
            while (day <= lastDay) {
                val startAbs = day * DAY_MS + todMs - tzMs
                if (startAbs + diaMs > fromMs && startAbs < toMs) {
                    out.add(CurveEvent(startAbs, STEP_MS, CurveKind.INSULIN, dose.doseU, values))
                }
                day++
            }
        }
        out.sortBy { it.startMs }
        return out
    }

    override fun pointDose(record: DoseRecord): PointDose {
        if (record.kind == PointKind.CARB) {
            return PointDose(record.kind, record.amount, record.gi ?: CARB_GI_DEFAULT, 0.0, 0.0)
        }
        val cc = record.customCurve
        val k = record.k
        val theta = record.theta
        val (peak, durH) = when {
            cc != null -> {
                val firstMax = cc.indices.fold(0) { best, i -> if (cc[i] > cc[best]) i else best }
                firstMax * DT_MIN to cc.size * DT_MIN / 60.0
            }
            record.kind == PointKind.BASAL -> {
                val ka = record.kaPerHour ?: GLARGINE_KA
                val ke = record.kePerHour ?: GLARGINE_KE
                60.0 * ln(ka / ke) / (ka - ke) to record.durationMin / 60.0
            }
            k != null && theta != null -> maxOf(k - 1.0, 0.0) * theta to record.durationMin / 60.0
            else -> bolusPkForDose(record.amount, 3.0, 30.0, 4.0).let {
                maxOf(it.k - 1.0, 0.0) * it.theta to it.durationMin / 60.0
            }
        }
        return PointDose(record.kind, record.amount, 0.0, peak, durH)
    }

    override fun zooBgWindow(history: DoubleArray, ctx: Int, interpMaxSteps: Int): FloatArray? =
        TODO("native zoo_bg_window")

    override fun zooFan(median: List<Double>, offsets: List<List<Double>>, clampMin: Double, clampMax: Double):
        List<Double> = TODO("native zoo_fan")

    override fun eventChannels(events: List<CurveEvent>, gridStartMs: Long, nSteps: Int): List<List<Double>> {
        require(nSteps >= 0) { "event_channels n_steps must be >= 0, got $nSteps" }
        val out = List(8) { DoubleArray(nSteps) }
        fun featOf(kind: PointKind) = when (kind) {
            PointKind.CARB -> 0 to 1
            PointKind.BOLUS -> 2 to 2
            PointKind.BASAL -> 5 to 2
        }
        for (ev in events) {
            val p = ev.point ?: continue
            if (!(p.amount > 0.0)) continue
            val i = ((ev.startMs - gridStartMs).toDouble() / STEP_MS).roundToLong()
            if (i !in 0 until nSteps.toLong()) continue
            val f = featOf(p.kind).first
            val descriptors = if (p.kind == PointKind.CARB) listOf(p.gi) else listOf(p.peakMin, p.durH)
            out[f][i.toInt()] += p.amount
            descriptors.forEachIndexed { j, v -> out[f + 1 + j][i.toInt()] += p.amount * v }
        }
        for (kind in PointKind.entries) {
            val (f, nDesc) = featOf(kind)
            for (i in 0 until nSteps) {
                val dose = out[f][i]
                for (j in 0 until nDesc) out[f + 1 + j][i] = if (dose > 0.0) out[f + 1 + j][i] / dose else 0.0
            }
        }
        return out.map { it.asList() }
    }

    // Fail-closed empty block: the stats math is Rust-only.
    override fun advancedStats(
        samples: List<StatSample>,
        targetLow: Int,
        targetHigh: Int,
        agpBins: Int,
    ): AdvancedStats = AdvancedStats.EMPTY

    // Refuses rather than repeat the crate's values; a caller that can't anchor a scale draws none.
    override fun clinicalCuts(): ClinicalCuts = ClinicalCuts.UNAVAILABLE

    // Fail-closed empty suite: metrics match polyphemus-ai's reference bit-exact; no Kotlin copy.
    override fun forecastMetricsSuite(
        windows: List<ForecastWindow>,
        horizonsMin: List<Int>,
        config: MetricsConfig,
        includeCgEga: Boolean,
    ): MetricsSuite = MetricsSuite.EMPTY

    // Empty rather than a second copy of the zone boundaries; the figure then draws nothing.
    override fun clarkeZoneGrid(
        truthAxisMgdl: List<Double>,
        predAxisMgdl: List<Double>,
    ): List<ClarkeZone> = emptyList()

    override fun dtsZoneGrid(
        truthAxisMgdl: List<Double>,
        predAxisMgdl: List<Double>,
    ): List<DtsZone> = emptyList()

    // The edges are the crate's; an axis labelled from a guess would caption a binning nothing did.
    override fun trendBinEdges(): List<Double> = emptyList()

    override fun alarmFanEdges(): AlarmFanEdges? = null

    // INFERENCE.md §8.4. Refuses: no fit, and the raw fan back from any apply.
    override fun conformalMinCalWindows(): Int = 0

    override fun fitQuantileConformal(
        windows: List<ForecastWindow>,
        minCalWindows: Int,
    ): ConformalFit = ConformalFit.NONE

    override fun applyQuantileConformal(
        bandsMgdl: List<Double>,
        delta: List<Double>,
    ): List<Double>? = null

    override fun applyQuantileConformalBatch(
        fansMgdl: List<Double>,
        delta: List<Double>,
    ): List<Double>? = null

    // Rust-only by design: a zero-allocation per-frame path, and the minigame only runs on device.

    override fun defaultCarTuning(): CarTuning = TODO("game physics is Rust-only; use UniffiNativeCore")

    override fun createGameWorld(terrain: TerrainSpec, tuning: CarTuning, obstacles: List<Obstacle>): GameWorld =
        TODO("game physics is Rust-only; use UniffiNativeCore")

    override fun defaultGolfTuning(): GolfTuning = TODO("golf physics is Rust-only; use UniffiNativeCore")

    override fun createGolfWorld(terrain: TerrainSpec, tuning: GolfTuning, obstacles: List<Obstacle>): GolfWorld =
        TODO("golf physics is Rust-only; use UniffiNativeCore")

    override fun createRunWorld(spec: RunSpec): RunWorld = TODO("the runner is Rust-only; use UniffiNativeCore")

    override fun runSound(event: RunEvent): RunSound = TODO("the runner is Rust-only; use UniffiNativeCore")

    override fun runSong(stage: RunStage): RunSound = TODO("the runner is Rust-only; use UniffiNativeCore")

    private companion object {
        const val DT_MIN = 5.0
        const val STEP_MS = 300_000L
        const val CARB_GI_DEFAULT = 50.0
        const val GLARGINE_KA = 0.477
        const val GLARGINE_KE = 0.0499
        const val MIN_MS = 60_000L
        const val DAY_MS = 86_400_000L
        const val CURVE_TAIL_CLIP_FRACTION = 1.0 / 6.0
        const val BASAL_ONSET_RAMP_HOURS = 3.0
        const val GAMMA_CURVE_SUBSTEPS = 16
        const val BOLUS_DIA_DOSE_SCALE = 0.6
        const val BOLUS_DIA_MIN_HOURS = 2.0
        const val BOLUS_DIA_MAX_HOURS = 7.5
        const val BOLUS_THETA_DOSE_SLOPE = 0.06
    }
}
