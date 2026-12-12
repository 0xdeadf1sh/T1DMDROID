package com.polyphemus.feature.stats

import com.polyphemus.core.model.IntakeStatus
import com.polyphemus.core.model.Measurement
import com.polyphemus.core.model.MeasureUnit
import com.polyphemus.core.model.MeasurementType
import com.polyphemus.core.model.Medication
import com.polyphemus.core.model.MedicationIntake
import com.polyphemus.core.model.MedicationPlan
import com.polyphemus.core.model.StatSample
import com.polyphemus.core.model.TargetRange
import com.polyphemus.core.model.UiText
import com.polyphemus.core.model.localEpochDay
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.sqrt

/** r is withheld below this many paired days. */
const val CORRELATION_MIN_PAIRS = 14

enum class CorrelationWindow(val days: Int) { D30(30), D90(90), D365(365) }

/** A daily series offered for pairing; [byDay] is keyed by local epoch day, in [unit]. */
class CorrelationSeries(
    val key: String,
    val label: UiText,
    val unit: String,
    val decimals: Int,
    val byDay: Map<Long, Double>,
    val glucose: Boolean = false,
)

/** Complete local days [fromDay, toDay]; series also hold fromDay - 1 for the lag. */
class CorrelationData(val series: List<CorrelationSeries>, val fromDay: Long, val toDay: Long)

/** Index-aligned pairs, [days] being y's day; [r] null below the floor or for a constant side. */
class Correlation(val days: List<Long>, val x: List<Double>, val y: List<Double>, val r: Double?) {
    val n: Int get() = days.size
    val needed: Int get() = (CORRELATION_MIN_PAIRS - n).coerceAtLeast(0)
    val constant: Boolean get() = needed == 0 && r == null
}

/** y on day d against x on d - [lagDays], for every d in [fromDay, toDay] both sides hold. */
fun correlate(x: Map<Long, Double>, y: Map<Long, Double>, lagDays: Int, fromDay: Long, toDay: Long): Correlation {
    val days = ArrayList<Long>()
    val xs = ArrayList<Double>()
    val ys = ArrayList<Double>()
    for (d in fromDay..toDay) {
        val yv = y[d] ?: continue
        val xv = x[d - lagDays] ?: continue
        if (!xv.isFinite() || !yv.isFinite()) continue
        days += d
        xs += xv
        ys += yv
    }
    val r = if (days.size < CORRELATION_MIN_PAIRS) null else pearson(xs, ys)
    return Correlation(days, xs, ys, r)
}

/** Null when either side is constant, where r is undefined; never NaN. */
fun pearson(x: List<Double>, y: List<Double>): Double? {
    require(x.size == y.size)
    if (x.size < 2 || x.all { it == x[0] } || y.all { it == y[0] }) return null
    val mx = x.average()
    val my = y.average()
    var sxy = 0.0
    var sxx = 0.0
    var syy = 0.0
    for (i in x.indices) {
        val dx = x[i] - mx
        val dy = y[i] - my
        sxy += dx * dy
        sxx += dx * dx
        syy += dy * dy
    }
    if (sxx <= 0.0 || syy <= 0.0) return null
    val r = sxy / sqrt(sxx * syy)
    return if (r.isFinite()) r.coerceIn(-1.0, 1.0) else null
}

/** One value on the local day of [tsMs] under its own [tzOffsetMin]. */
class DayValue(val tsMs: Long, val tzOffsetMin: Int, val value: Double)

fun dailyMean(rows: List<DayValue>): Map<Long, Double> =
    rows.groupBy { localEpochDay(it.tsMs, it.tzOffsetMin) }.mapValues { (_, of) -> of.sumOf { it.value } / of.size }

fun dailySum(rows: List<DayValue>): Map<Long, Double> =
    rows.groupBy { localEpochDay(it.tsMs, it.tzOffsetMin) }.mapValues { (_, of) -> of.sumOf { it.value } }

/** Measured readings only (bgMgdl 0 = unmeasured): daily mean, and percent in [target]. */
fun dailyGlucose(samples: List<StatSample>, target: TargetRange): Pair<Map<Long, Double>, Map<Long, Double>> {
    val byDay = samples.filter { it.bgMgdl > 0.0 && it.bgMgdl.isFinite() }
        .groupBy { localEpochDay(it.tsMs, it.tzOffsetMin) }
    val mean = byDay.mapValues { (_, of) -> of.sumOf { it.bgMgdl } / of.size }
    val share = byDay.mapValues { (_, of) ->
        100.0 * of.count { it.bgMgdl >= target.lowMgdl && it.bgMgdl <= target.highMgdl } / of.size
    }
    return mean to share
}

fun dailySteps(samples: List<StatSample>): Map<Long, Double> =
    dailySum(samples.mapNotNull { s -> s.steps?.let { DayValue(s.tsMs, s.tzOffsetMin, it.toDouble()) } })

/** Sleep sums on its wake day; caffeine and alcohol sum; the rest average. [second]: value2. */
fun dailyMeasurement(type: MeasurementType, rows: List<Measurement>, unit: MeasureUnit, second: Boolean = false): Map<Long, Double> {
    val of = rows.filter { it.type == type.key }
    return when (type) {
        MeasurementType.SLEEP -> dailySum(of.map { DayValue(it.tsMs + (it.value * 60_000.0).toLong(), it.tzOffsetMin, unit.fromCanonical(it.value)) })
        MeasurementType.CAFFEINE, MeasurementType.ALCOHOL ->
            dailySum(of.map { DayValue(it.tsMs, it.tzOffsetMin, unit.fromCanonical(it.value)) })
        else -> dailyMean(
            of.mapNotNull { r -> (if (second) r.value2 else r.value)?.let { DayValue(r.tsMs, r.tzOffsetMin, unit.fromCanonical(it)) } },
        )
    }
}

/** Taken / scheduled in percent per local day of each slot; active scheduled medications only. */
fun dailyAdherence(
    meds: List<Medication>,
    intakes: List<MedicationIntake>,
    zone: ZoneId,
    fromDay: Long,
    toDay: Long,
): Map<Long, Double> {
    val taken = intakes.mapNotNullTo(HashSet()) { i ->
        i.scheduledMs?.takeIf { i.status == IntakeStatus.TAKEN }?.let { i.medicationId to it }
    }
    val scheduled = meds.filter { it.active && !it.schedule.asNeeded }
    val out = HashMap<Long, Double>()
    for (d in fromDay..toDay) {
        var slots = 0
        var hit = 0
        for (m in scheduled) {
            for (s in MedicationPlan.slotsOn(m, LocalDate.ofEpochDay(d), zone)) {
                slots++
                if ((m.id to s.atMs) in taken) hit++
            }
        }
        if (slots > 0) out[d] = 100.0 * hit / slots
    }
    return out
}
