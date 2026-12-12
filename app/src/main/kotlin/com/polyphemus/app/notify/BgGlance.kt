package com.polyphemus.app.notify

import com.polyphemus.app.R
import com.polyphemus.cgm.GridStamper
import com.polyphemus.core.model.UiText
import com.polyphemus.core.model.AlarmFanEdges
import com.polyphemus.core.model.AlertBand
import com.polyphemus.core.model.AlertThresholds
import com.polyphemus.core.model.CgmReading
import com.polyphemus.core.model.CgmSourceTelemetry
import com.polyphemus.core.model.ForecastStatus
import com.polyphemus.core.model.isRealMeasurement
import com.polyphemus.core.model.InferenceState
import com.polyphemus.core.model.ModelPrediction
import com.polyphemus.core.model.SensorArrow
import com.polyphemus.core.model.displayed
import kotlin.math.roundToInt

/** mg/dL and minutes throughout; crossing fields non-null only for §3.6-eligible forecasts. */
data class BgGlance(
    val bgMgdl: Int?,
    val trendTenths: Int?,
    val readingAgeMs: Long,
    val band: AlertBand?,
    /** [directionOf]'s arrow, as the bottom bar and link draw it; null = none or stale. */
    val trend: GlanceTrend?,
    /** The selected forecast's own slope; drives the link's fc_trend, not the drawn arrow. */
    val fcTrend: GlanceTrend,
    /** §3.6-eligible — OK status, fresh reading and anchor — and not in warmup. */
    val forecastEligible: Boolean,
    val forecastStatus: ForecastStatus?,
    /** Selected-model median at the horizon end. */
    val fcEndMgdl: Int?,
    val horizonSteps: Int,
    /** [horizonSteps] times the prediction's own step. */
    val horizonMin: Int,
    val warmup: Boolean,
    val signalLoss: Boolean,
    val stale: Boolean,
    /** No eligible forecast, excluding the warmup case. */
    val forecastUnavailable: Boolean,
    val predictedLowCrossing: Boolean,
    val predictedHighCrossing: Boolean,
    val alarmActive: Boolean,
    /** Both §6.1 edges out at the first step either is; [approaching] and [urgent] are null. */
    val unsure: Boolean,
    /** Earliest §6.1-edge crossing of any band. Null when ineligible, unsure, or in range. */
    val approaching: PredictiveCrossing?,
    /** Earliest predicted crossing of an urgent band. */
    val urgent: PredictiveCrossing?,
    /** Reused by the link push, which cuts it to [SUMMARY_MAX] once resolved. */
    val summary: UiText,
) {
    val hasReading: Boolean get() = bgMgdl != null
}

/** Minutes past which a reading is stale: the arrow drops and the forecast is ineligible. */
internal const val STALE_MIN = 15

internal const val SUMMARY_MAX = 40

/** `2h` on a whole hour, else `90m`. */
internal fun horizonLabel(mins: Int): UiText =
    if (mins % 60 == 0) UiText.res(R.string.app_horizon_h, mins / 60) else UiText.res(R.string.app_horizon_m, mins)

enum class GlanceTrend { FLAT, RISING, FALLING, RISING_FAST, FALLING_FAST }

/** [reported] false ⇒ fitted by [fitTrendTenthsPerMin]: the sensor named no arrow and no rate. */
data class BgDirection(val trend: GlanceTrend, val reported: Boolean)

/** [sensor]'s arrow in [latest]'s grid slot, else [latest]'s rate, else a fit; UNDETERMINED fits */
suspend fun directionOf(
    latest: CgmReading?,
    sensor: CgmSourceTelemetry?,
    recent: suspend () -> List<CgmReading>,
): BgDirection? {
    if (latest == null) return null
    val own = sensor?.takeIf { GridStamper().snap(it.sampledAtMs) == latest.tsMs }?.arrow
    val ownTrend = own?.toGlanceTrend()
    val rate = latest.trendTenthsPerMin
    return when {
        ownTrend != null -> BgDirection(ownTrend, reported = true)
        own == null && rate != null -> BgGlanceComputer.measuredTrend(rate)?.let { BgDirection(it, reported = true) }
        else -> fitTrendTenthsPerMin(recent().filter { it.tsMs >= latest.tsMs - TREND_FIT_WINDOW_MS })
            ?.let { BgGlanceComputer.measuredTrend(it) }
            ?.let { BgDirection(it, reported = false) }
    }
}

private fun SensorArrow.toGlanceTrend(): GlanceTrend? = when (this) {
    SensorArrow.FALLING_FAST -> GlanceTrend.FALLING_FAST
    SensorArrow.FALLING -> GlanceTrend.FALLING
    SensorArrow.FLAT -> GlanceTrend.FLAT
    SensorArrow.RISING -> GlanceTrend.RISING
    SensorArrow.RISING_FAST -> GlanceTrend.RISING_FAST
    SensorArrow.UNDETERMINED -> null
}

const val TREND_FIT_WINDOW_MS = 15 * 60_000L

/** The 5-min grid points [TREND_FIT_WINDOW_MS] spans, newest inclusive. */
const val TREND_FIT_POINTS = 4

/** Least-squares slope over real measurements, in 0.1 mg/dL/min; null under two usable points. */
fun fitTrendTenthsPerMin(readings: List<CgmReading>): Int? {
    val pts = readings.mapNotNull { r ->
        if (!isRealMeasurement(r.provenance, r.flag)) null else r.bgMgdl?.let { r.tsMs to it }
    }
    if (pts.size < 2) return null
    val t0 = pts.first().first
    val xs = pts.map { (it.first - t0) / 60_000.0 }
    val ys = pts.map { it.second.toDouble() }
    val mx = xs.average()
    val my = ys.average()
    var num = 0.0
    var den = 0.0
    for (i in xs.indices) {
        val dx = xs[i] - mx
        num += dx * (ys[i] - my)
        den += dx * dx
    }
    return if (den <= 0.0) null else (num / den * 10.0).roundToInt()
}

/** CRITICAL is the urgent bands, WARNING is low/high. */
data class PredictiveCrossing(
    val kind: Kind,
    val severity: Severity,
    val etaMin: Int,
    val thresholdMgdl: Int,
    val projectedMgdl: Int,
) {
    enum class Kind { HYPO, HYPER }
    enum class Severity { WARNING, CRITICAL }
}

/** STABLE: §3.6-eligible, no predicted crossing. Every ineligible state is VOID, never STABLE. */
sealed interface GlyStatus {
    data object Stable : GlyStatus
    data object Unsure : GlyStatus
    /** [atMs]: wall time of the first forecast step out of range. */
    data class Excursion(val kind: PredictiveCrossing.Kind, val atMs: Long) : GlyStatus
    /** The last measurement itself is out of range; outranks the forecast and every VOID cause. */
    data class Now(val kind: PredictiveCrossing.Kind) : GlyStatus
    data class Void(val reason: UiText) : GlyStatus
}

sealed interface FanScan {
    data object Clear : FanScan
    data class Unsure(val step: Int) : FanScan
    /** [edgeMgdl]: the hypo edge for HYPO, the hyper edge for HYPER. */
    data class Out(val kind: PredictiveCrossing.Kind, val step: Int, val edgeMgdl: Double) : FanScan
}

/** One value, no call site passes the same row twice; keeps gap fills off the lock screen. */
data class GlanceReadings private constructor(
    /** Newest row, whatever its provenance. */
    val latest: CgmReading?,
    /** Newest real measurement with a value; drives everything else. */
    val lastMeasured: CgmReading?,
) {
    companion object {
        /** [rows] newest-first, as every reading DAO returns them. */
        fun create(rows: List<CgmReading>): GlanceReadings = GlanceReadings(
            latest = rows.firstOrNull(),
            lastMeasured = rows.firstOrNull {
                isRealMeasurement(it.provenance, it.flag) && it.bgMgdl != null
            },
        )

        /** Unchecked: the caller must have proved [lastMeasured] is a measurement. */
        fun of(latest: CgmReading?, lastMeasured: CgmReading?): GlanceReadings =
            GlanceReadings(latest, lastMeasured)

        val EMPTY = GlanceReadings(null, null)
    }
}

object BgGlanceComputer {

    fun compute(
        readings: GlanceReadings,
        state: InferenceState,
        thresholds: AlertThresholds,
        /** Null reads every forecast as unavailable. */
        edges: AlarmFanEdges?,
        lossMin: Int,
        staleMin: Int,
        nowMs: Long,
        /** [directionOf]'s, from the caller: only it holds the sensor's arrow and the fit rows. */
        trend: GlanceTrend?,
    ): BgGlance {
        val latest = readings.lastMeasured
        val warmup = state.warmup != null
        if (latest == null) {
            return BgGlance(
                bgMgdl = null, trendTenths = null, readingAgeMs = 0L, band = null,
                trend = null, fcTrend = GlanceTrend.FLAT, forecastEligible = false,
                forecastStatus = null,
                fcEndMgdl = null, horizonSteps = 0, horizonMin = 0, warmup = warmup, signalLoss = false,
                stale = false, forecastUnavailable = true, predictedLowCrossing = false,
                predictedHighCrossing = false, alarmActive = false, unsure = false, approaching = null,
                urgent = null,
                summary = UiText.res(if (warmup) R.string.app_glance_collecting_context else R.string.app_glance_no_reading),
            )
        }

        val bg = latest.bgMgdl
        val ageMs = (nowMs - latest.rxWallMs).coerceAtLeast(0L)
        val band = bg?.let { thresholds.bandFor(it) }
        val staleMs = staleMin * 60_000L
        val stale = ageMs > staleMs

        val sel = state.selectedPrediction?.displayed()
        // §3.6-B/D, and a fan that holds the §6.1 edges.
        val scan = sel?.takeIf { it.eligible && !stale && anchorFresh(it, nowMs, staleMs) }
            ?.let { scanFan(it, edges, thresholds.lowMgdl, thresholds.highMgdl) }
        val eligible = scan != null
        val fcEnd = sel?.takeIf { eligible }?.medianBg?.lastOrNull()?.roundToInt()
        val horizon = sel?.horizonSteps ?: 0

        val predLow = eligible && (0 until horizon).any { edge(sel!!, edges!!.hypoIdx, it) < thresholds.lowMgdl }
        val predHigh = eligible && (0 until horizon).any { edge(sel!!, edges!!.hyperIdx, it) >= thresholds.highMgdl }

        val signalLoss = ageMs > lossMin * 60_000L
        val alarmActive = band == AlertBand.URGENT_LOW || band == AlertBand.URGENT_HIGH || signalLoss

        val unsure = scan is FanScan.Unsure
        val stepMin = sel?.let { (it.stepMs / 60_000L).toInt().coerceAtLeast(1) } ?: 1
        val approaching = (scan as? FanScan.Out)?.let { out ->
            val critical = (out.kind == PredictiveCrossing.Kind.HYPO && out.edgeMgdl < thresholds.urgentLowMgdl) ||
                (out.kind == PredictiveCrossing.Kind.HYPER && out.edgeMgdl >= thresholds.urgentHighMgdl)
            out.toCrossing(
                if (critical) PredictiveCrossing.Severity.CRITICAL else PredictiveCrossing.Severity.WARNING,
                stepMin, thresholds.lowMgdl, thresholds.highMgdl,
            )
        }
        val urgent = if (!eligible || unsure) null else {
            (scanFan(sel!!, edges, thresholds.urgentLowMgdl, thresholds.urgentHighMgdl) as? FanScan.Out)
                ?.toCrossing(PredictiveCrossing.Severity.CRITICAL, stepMin, thresholds.urgentLowMgdl, thresholds.urgentHighMgdl)
        }
        val shownTrend = trend.takeUnless { stale }

        return BgGlance(
            bgMgdl = bg,
            trendTenths = latest.trendTenthsPerMin,
            readingAgeMs = ageMs,
            band = band,
            trend = shownTrend,
            fcTrend = forecastTrend(bg, fcEnd, horizon * stepMin),
            forecastEligible = eligible && !warmup,
            forecastStatus = sel?.status,
            fcEndMgdl = fcEnd,
            horizonSteps = horizon,
            horizonMin = horizon * stepMin,
            warmup = warmup,
            signalLoss = signalLoss,
            stale = stale,
            forecastUnavailable = !warmup && (sel == null || !eligible),
            predictedLowCrossing = predLow,
            predictedHighCrossing = predHigh,
            alarmActive = alarmActive,
            unsure = unsure,
            approaching = approaching,
            urgent = urgent,
            summary = summarize(bg, shownTrend, eligible, fcEnd, horizon * stepMin, sel?.status, warmup),
        )
    }

    /** The badge the top bar and link outlook show; [readingAgeMs] null is none. */
    fun status(
        state: InferenceState,
        thresholds: AlertThresholds?,
        edges: AlarmFanEdges?,
        nowMs: Long,
        readingAgeMs: Long?,
        staleMin: Int,
        lastMeasured: CgmReading?,
    ): GlyStatus {
        val staleMs = staleMin * 60_000L
        thresholds?.let { t -> nowKind(lastMeasured, t, nowMs, staleMs)?.let { return GlyStatus.Now(it) } }
        fun void(id: Int, vararg args: Any) = GlyStatus.Void(UiText.res(id, *args))
        state.warmup?.let {
            return void(
                R.string.app_void_collecting_context,
                "%.1f".format(it.measuredHours),
                "%.0f".format(it.requiredHours),
            )
        }
        if (readingAgeMs == null || readingAgeMs > staleMs) {
            return void(if (readingAgeMs == null) R.string.app_void_no_reading else R.string.app_void_reading_stale)
        }
        val p = state.selectedPrediction?.displayed() ?: return void(R.string.app_void_no_forecast)
        if (!anchorFresh(p, nowMs, staleMs)) return void(R.string.app_void_anchor_stale)
        if (p.status != ForecastStatus.OK) return void(R.string.app_void_degenerate)
        thresholds ?: return void(R.string.app_void_no_thresholds)
        return when (val s = scanFan(p, edges, thresholds.lowMgdl, thresholds.highMgdl)) {
            null -> void(R.string.app_void_band_unavailable)
            FanScan.Clear -> GlyStatus.Stable
            is FanScan.Unsure -> GlyStatus.Unsure
            is FanScan.Out -> GlyStatus.Excursion(s.kind, p.anchorTsMs + (s.step + 1L) * p.stepMs)
        }
    }

    /** [measured]'s own band, forecast ignored; null when absent, stale or in range. */
    fun nowKind(measured: CgmReading?, t: AlertThresholds, nowMs: Long, staleMs: Long): PredictiveCrossing.Kind? {
        val bg = measured?.bgMgdl ?: return null
        if (nowMs - measured.rxWallMs > staleMs) return null
        return when (t.bandFor(bg)) {
            AlertBand.URGENT_LOW, AlertBand.LOW -> PredictiveCrossing.Kind.HYPO
            AlertBand.URGENT_HIGH, AlertBand.HIGH -> PredictiveCrossing.Kind.HYPER
            AlertBand.IN_RANGE -> null
        }
    }

    /** `p.stale` is stamped inside a cycle; once readings stop, only the anchor's age shows it. */
    private fun anchorFresh(p: ModelPrediction, nowMs: Long, staleMs: Long): Boolean =
        !p.stale && nowMs - p.anchorTsMs <= staleMs

    /** First step a §6.1 edge leaves [low, high); null if [edges] is absent or off the fan. */
    fun scanFan(sel: ModelPrediction, edges: AlarmFanEdges?, lowMgdl: Int, highMgdl: Int): FanScan? {
        edges ?: return null
        val nq = sel.nQuantiles
        if (edges.hypoIdx !in 0 until nq || edges.hyperIdx !in 0 until nq) return null
        if (sel.bandsMgdl.size < sel.horizonSteps * nq) return null
        for (i in 0 until sel.horizonSteps) {
            val lo = edge(sel, edges.hypoIdx, i)
            val hi = edge(sel, edges.hyperIdx, i)
            val hypo = lo < lowMgdl
            val hyper = hi >= highMgdl
            when {
                hypo && hyper -> return FanScan.Unsure(i)
                hypo -> return FanScan.Out(PredictiveCrossing.Kind.HYPO, i, lo)
                hyper -> return FanScan.Out(PredictiveCrossing.Kind.HYPER, i, hi)
            }
        }
        return FanScan.Clear
    }

    private fun edge(sel: ModelPrediction, idx: Int, step: Int): Double = sel.bandsMgdl[step * sel.nQuantiles + idx]

    /** ETA is (step+1)*stepMin, first step past the now-line. */
    private fun FanScan.Out.toCrossing(
        severity: PredictiveCrossing.Severity,
        stepMin: Int,
        lowMgdl: Int,
        highMgdl: Int,
    ) = PredictiveCrossing(
        kind = kind,
        severity = severity,
        etaMin = (step + 1) * stepMin,
        thresholdMgdl = if (kind == PredictiveCrossing.Kind.HYPO) lowMgdl else highMgdl,
        projectedMgdl = edgeMgdl.roundToInt(),
    )

    /** Null, never FLAT: a forecast's slope is not a measurement and must not be drawn as one. */
    fun measuredTrend(trendTenths: Int?): GlanceTrend? = trendTenths?.let { classify(it / 10.0) }

    fun forecastTrend(bg: Int?, fcEnd: Int?, horizonMin: Int): GlanceTrend =
        if (bg == null || fcEnd == null || horizonMin <= 0) GlanceTrend.FLAT
        else classify((fcEnd - bg).toDouble() / horizonMin)

    private fun classify(rate: Double): GlanceTrend = when {
        rate > 2.0 -> GlanceTrend.RISING_FAST
        rate > 0.5 -> GlanceTrend.RISING
        rate < -2.0 -> GlanceTrend.FALLING_FAST
        rate < -0.5 -> GlanceTrend.FALLING
        else -> GlanceTrend.FLAT
    }

    private fun summarize(
        bg: Int?, trend: GlanceTrend?, eligible: Boolean, fcEnd: Int?, horizonMin: Int,
        status: ForecastStatus?, warmup: Boolean,
    ): UiText = when {
        warmup -> UiText.res(R.string.app_glance_collecting_context)
        eligible && fcEnd != null -> {
            val dir = when {
                bg == null -> R.string.app_glance_to
                fcEnd - bg > 10 -> R.string.app_glance_rising_to
                bg - fcEnd > 10 -> R.string.app_glance_falling_to
                else -> R.string.app_glance_steady
            }
            UiText.res(dir, fcEnd, horizonLabel(horizonMin))
        }
        status != null && status != ForecastStatus.OK -> UiText.res(R.string.app_glance_forecast_unavailable)
        bg != null -> {
            val arrow = BgFormat.arrow(trend)
            UiText.raw(if (arrow.isEmpty()) "$bg" else "$bg $arrow")
        }
        else -> UiText.res(R.string.app_glance_no_reading)
    }
}
