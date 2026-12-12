package com.polyphemus.core.common

import com.polyphemus.core.model.AdvancedStats
import com.polyphemus.core.model.AlarmFanEdges
import com.polyphemus.core.model.ClinicalCuts
import com.polyphemus.core.model.BasalSchedule
import com.polyphemus.core.model.GraphInput
import com.polyphemus.core.model.HeadSpec
import com.polyphemus.core.model.LoraConfig
import com.polyphemus.core.model.LoraProgressSink
import com.polyphemus.core.model.LoraGuardOpts
import com.polyphemus.core.model.LoraGuardReport
import com.polyphemus.core.model.LoraSample
import com.polyphemus.core.model.LoraTrainOpts
import com.polyphemus.core.model.LoraTrainResult
import com.polyphemus.core.model.LoraWeights
import com.polyphemus.core.model.CarTuning
import com.polyphemus.core.model.GolfTuning
import com.polyphemus.core.model.ClarkeZone
import com.polyphemus.core.model.DtsZone
import com.polyphemus.core.model.ConformalFit
import com.polyphemus.core.model.CurveEvent
import com.polyphemus.core.model.CurveKind
import com.polyphemus.core.model.DecodedAdvert
import com.polyphemus.core.model.DescriptorParse
import com.polyphemus.core.model.ForecastWindow
import com.polyphemus.core.model.MetricsConfig
import com.polyphemus.core.model.MetricsSuite
import com.polyphemus.core.model.Forecast
import com.polyphemus.core.model.ForecastStatus
import com.polyphemus.core.model.ModelDescriptor
import com.polyphemus.core.model.PredictedTime
import com.polyphemus.core.model.RunEvent
import com.polyphemus.core.model.RunSound
import com.polyphemus.core.model.RunSpec
import com.polyphemus.core.model.RunStage
import com.polyphemus.core.model.StatSample
import com.polyphemus.core.model.Obstacle
import com.polyphemus.core.model.TerrainSpec

/** Kotlin surface of polyphemus-core; depend on this, never uniffi binding; total on bad input. */
interface NativeHead : AutoCloseable {
    /** Attach an adapter, or detach with `null`. The base weights are untouched. */
    fun setLora(w: LoraWeights?)

    fun hasLora(): Boolean

    /** Step states from the graph's `hidden` (T·d_model) through the head's step_weight (§8.2). */
    fun stepStates(hidden: List<Float>): List<Double>

    /** head_raw for nPatches of stepStates, assembleDecode's layout; no adapter = graph's own. */
    fun forward(stepStates: List<Double>, nPatches: Int): List<Double>
}

interface NativeCore {
    fun roundtrip(msg: String): String

    /** Decode+CRC-validate a 20-byte advert payload (CGM.md §3.1/§3.2); null if short/CRC fails. */
    fun decodeAdvert(payload: ByteArray): DecodedAdvert?

    /** The advert CRC32 (CGM.md §3.2), as an unsigned value in the low 32 bits of the Long. */
    fun advertCrc32(payload: ByteArray): Long

    /** Kovatchev BG → risk-space transform `f`. */
    fun kovatchevF(mgdl: Double): Double

    /** [kovatchevF] over a series; one JNI crossing where the backend has a batch export. */
    fun kovatchevFClinicalBatch(mgdl: DoubleArray): DoubleArray =
        DoubleArray(mgdl.size) { kovatchevF(mgdl[it]) }

    /** Inverse Kovatchev transform `f_inv`, risk-space → mg/dL. */
    fun kovatchevFInv(risk: Double): Double


    /** Parse a model `descriptor.json` (SPEC §2.4); `null` on malformed JSON / a missing field. */
    fun parseDescriptor(json: String): ModelDescriptor?

    /** [parseDescriptor] keeping the refusal text, so a refused model is named, never dropped. */
    fun parseDescriptorOrRefusal(json: String): DescriptorParse =
        DescriptorParse(parseDescriptor(json), null)

    /** Causal one-sided SavGol smooth (§7.1); odd window, 1=pass-through; bad window degrades. */
    fun causalSmooth(series: List<Double>, clampMin: Double?, clampMax: Double?, window: Int): List<Double>

    /** z-score a raw `[bg, doses…]` sample in feat order (bg risk-z, each dose its transform). */
    fun normalizeSample(desc: ModelDescriptor, raw: List<Double>): List<Double>

    /** Inverse of [normalizeSample]; throws on a log-ratio feat, which has none. */
    fun denormalizeSample(desc: ModelDescriptor, z: List<Double>): List<Double>

    /** §7.2-7.4; [gapPatches] context-relative, never the last; throws on a bad shape. */
    fun buildGraphInput(
        desc: ModelDescriptor,
        bg: List<Double>,
        doses: List<List<Double>>,
        announced: List<List<Double>>?,
        gapPatches: List<Int>,
        smoothingWindow: Int,
    ): GraphInput

    /** head_raw (P·S·7, risk) -> quantile fan, mg/dL (§8); raw, §8.4 applied downstream. */
    fun assembleDecode(
        desc: ModelDescriptor,
        headRaw: List<Double>,
        anchor: Double,
        carrySpread: List<Double>,
    ): Forecast

    /** Fan's line at arbitrary tau, mg/dL: risk-space interp, clamped outside published levels. */
    fun bandLine(desc: ModelDescriptor, f: Forecast, tau: Double): List<Double>

    /** bandLine for a standalone fan; qTauRisk is steps×7 risk values, ascending τ per step. */
    fun bandLineAt(desc: ModelDescriptor, qTauRisk: List<Double>, tau: Double): List<Double>


    /** Digest checked against the descriptor's head block; null if head and graph disagree. */
    fun headOpen(bytes: ByteArray, spec: HeadSpec): NativeHead?

    /** Attaches nothing; caller decides. progress called once per epoch, on the calling thread. */
    fun loraTrain(
        head: NativeHead,
        desc: ModelDescriptor,
        samples: List<LoraSample>,
        config: LoraConfig,
        opts: LoraTrainOpts,
        progress: LoraProgressSink? = null,
    ): LoraTrainResult

    /** Preservation, not correctness of an adapter's marginal insulin response, held-out. */
    fun loraGuard(
        head: NativeHead,
        desc: ModelDescriptor,
        samples: List<LoraSample>,
        weights: LoraWeights,
        opts: LoraGuardOpts,
    ): LoraGuardReport

    /** The bar the fit's own guard pass measures against; a later probe must use the same one. */
    fun loraGuardOptsFit(): LoraGuardOpts

    /** B=0: identity until trained. headSha256 binds it to the head it may attach to. */
    fun loraNew(
        config: LoraConfig,
        headSha256: String,
        dModel: Int,
        hidden: Int,
        outDim: Int,
        seed: Long,
    ): LoraWeights

    /** Digest-protected. */
    fun loraSerialize(w: LoraWeights): ByteArray

    /** `null` on a truncated, corrupted or foreign blob. */
    fun loraDeserialize(bytes: ByteArray): LoraWeights?

    /** Safety guard every rail/alert gates on (§3.6-B); desc must match the forecast's decode. */
    fun forecastDegeneracyCheck(desc: ModelDescriptor, forecast: Forecast): ForecastStatus

    /** timeLogits flat (P,nBins); null on bad shape/logit; fails open, never blocks forecast. */
    fun decodeTime(timeLogits: List<Double>, nBins: Int, binHours: Double): PredictedTime?


    /** Amount per 5-min step, `sum == total`; == `simulator.gamma_curve`. */
    fun gamma(total: Double, k: Double, theta: Double, durMin: Double): List<Double>

    /** Amount per 5-min step, `sum == total`; == `simulator.basal_curve`, last sixth tapered. */
    fun bateman(total: Double, durMin: Double, ka: Double, ke: Double): List<Double>

    /** == `simulator.bolus_pk_for_dose`; [theta] minutes and [diaBaseHours] at 5 U. */
    fun bolusPkForDose(doseU: Double, k: Double, theta: Double, diaBaseHours: Double): com.polyphemus.core.model.BolusPk

    /** SPEC/invariants.md §5 insulin table. */
    fun insulinPresetCatalog(): List<com.polyphemus.core.model.InsulinPresetSpec>

    /** Sums every kind-matching event's curve onto the fixed grid; pre-grid tails carry forward. */
    fun bucketize(events: List<CurveEvent>, gridStartMs: Long, nSteps: Int, kind: CurveKind): List<Double>

    /** IOB/COB at [atMs] = the remaining tail area of every [kind]-matching event. */
    fun onBoard(events: List<CurveEvent>, atMs: Long, kind: CurveKind): Double

    /** The Bateman events of a daily-repeating schedule whose action overlaps [fromMs, toMs). */
    fun extendBasal(schedule: BasalSchedule, fromMs: Long, toMs: Long): List<CurveEvent>

    /** A row's events-layout descriptors by the training rule; a stored curve wins. */
    fun pointDose(record: com.polyphemus.core.model.DoseRecord): com.polyphemus.core.model.PointDose

    /** The 8 event channels over the grid, each [CurveEvent.point] at its rounded onset. */
    fun eventChannels(events: List<CurveEvent>, gridStartMs: Long, nSteps: Int): List<List<Double>>

    /** SPEC/zoo.md §3; [history] ends at the latest measured reading, NaN where unmeasured. */
    fun zooBgWindow(history: DoubleArray, ctx: Int, interpMaxSteps: Int): FloatArray?

    /** SPEC/zoo.md §4; step-major `[steps × levels]`; throws on a shape mismatch. */
    fun zooFan(median: List<Double>, offsets: List<List<Double>>, clampMin: Double, clampMax: Double): List<Double>

    /** targetLow/High are mg/dL; agpBins must divide 1440. Fail-closed to AdvancedStats.EMPTY. */
    fun advancedStats(
        samples: List<StatSample>,
        targetLow: Int,
        targetHigh: Int,
        agpBins: Int,
    ): AdvancedStats

    /** Fixed clinical level-2 cuts, read from crate, never restated here; fails to UNAVAILABLE. */
    fun clinicalCuts(): ClinicalCuts


    /** Band projection §6.2 per horizon plus CG-EGA (§6.3); under minSamples, sufficient=false. */
    fun forecastMetricsSuite(
        windows: List<ForecastWindow>,
        horizonsMin: List<Int>,
        config: MetricsConfig,
        includeCgEga: Boolean,
    ): MetricsSuite

    /** cell (i,j) is truthAxis[i] vs predAxis[j] at i*predAxis.size+j; fails closed to empty. */
    fun clarkeZoneGrid(truthAxisMgdl: List<Double>, predAxisMgdl: List<Double>): List<ClarkeZone>

    /** DTS Error Grid; same layout/fail-closed contract as clarkeZoneGrid; coeffs live in Rust. */
    fun dtsZoneGrid(truthAxisMgdl: List<Double>, predAxisMgdl: List<Double>): List<DtsZone>

    /** Interior rate-bin edges, ascending, always TREND_BINS-1; read from crate, fails to empty. */
    fun trendBinEdges(): List<Double>

    /** Read from crate; null fails every predictive alarm closed. */
    fun alarmFanEdges(): AlarmFanEdges?

    /** Smallest calibration count with no clamped order stat (§6); floors caller's threshold. */
    fun conformalMinCalWindows(): Int

    /** Per-(step,τ) correction (§8.4); windows chronological; floors to conformalMinCalWindows. */
    fun fitQuantileConformal(windows: List<ForecastWindow>, minCalWindows: Int): ConformalFit

    /** §8.4: add, restore median exactly, clamp outward; fails closed to raw fan, never partial. */
    fun applyQuantileConformal(bandsMgdl: List<Double>, delta: List<Double>): List<Double>?

    /** applyQuantileConformal for same-shape fans in one pass (§8.4); fails closed for batch. */
    fun applyQuantileConformalBatch(fansMgdl: List<Double>, delta: List<Double>): List<Double>?


    /** Rust owns these numbers; nothing on this side transcribes them. */
    fun defaultCarTuning(): CarTuning

    /** Heightfield crosses the FFI here; caller owns the result, must GameWorld.close it. */
    fun createGameWorld(terrain: TerrainSpec, tuning: CarTuning, obstacles: List<Obstacle>): GameWorld

    /** Rust owns these numbers; nothing on this side transcribes them. */
    fun defaultGolfTuning(): GolfTuning

    /** Same heightfield, cup cut at the last sample; caller must GolfWorld.close it. */
    fun createGolfWorld(terrain: TerrainSpec, tuning: GolfTuning, obstacles: List<Obstacle>): GolfWorld

    /** Throws on assets or a hand-over that do not fit; caller must RunWorld.close it. */
    fun createRunWorld(spec: RunSpec): RunWorld

    /** The runner's synthesised effect for [event]. */
    fun runSound(event: RunEvent): RunSound

    /** The loop that plays through [stage]; about 2.6 MB, and a second or so to render. */
    fun runSong(stage: RunStage): RunSound
}
