package com.polyphemus.app.stats

import androidx.annotation.StringRes
import com.polyphemus.core.model.AdvancedStats
import com.polyphemus.core.model.DailyMealTotal
import com.polyphemus.core.model.IntakeStatus
import com.polyphemus.core.model.MealIntakeRow
import com.polyphemus.core.model.Measurement
import com.polyphemus.core.model.MeasurementForm
import com.polyphemus.core.model.MeasurementType
import com.polyphemus.core.model.Medication
import com.polyphemus.core.model.MedicationIntake
import com.polyphemus.core.model.MedicationPlan
import com.polyphemus.core.model.PartialSum
import com.polyphemus.core.model.dailyMealTotals
import com.polyphemus.feature.health.BMI_DECIMALS
import com.polyphemus.feature.health.bmiPoints
import com.polyphemus.feature.health.labelRes
import java.time.ZoneId
import com.polyphemus.feature.health.R as HealthR

/** Section keys the picker offers besides each [MeasurementType.key]; BMI rides with weight. */
object ReportSections {
    const val GLUCOSE = "glucose"
    const val MEDICATIONS = "medications"
    const val MEALS = "meals"
    const val STEPS = "steps"
}

data class SeriesSummary(val count: Int, val min: Double, val max: Double, val mean: Double, val first: Double, val last: Double)

/** [values] oldest first; null when none is finite. */
fun summarize(values: List<Double>): SeriesSummary? {
    val v = values.filter { it.isFinite() }
    if (v.isEmpty()) return null
    return SeriesSummary(v.size, v.min(), v.max(), v.average(), v.first(), v.last())
}

/** One series in display units; [unit] is blank for a unitless value. */
class ReportSeries(@StringRes val labelRes: Int, val unit: String, val decimals: Int, val points: List<Pair<Long, Double>>) {
    val summary: SeriesSummary? = summarize(points.map { it.second })
}

class ReportMeasure(val key: String, @StringRes val titleRes: Int, val series: List<ReportSeries>)

/** [scheduled] is null for an as-needed or archived medication: only intakes are counted. */
class ReportMed(val name: String, val dose: String?, val taken: Int, val scheduled: Int?)

data class DayMean(val mean: Double, val days: Int)

/** Per-day means over the days holding a meal; a macro counts only days every meal carried it. */
class ReportMeals(val days: Int, val carbsG: Double, val proteinG: DayMean?, val fatG: DayMean?, val kcal: DayMean?)

class HealthReport(
    val fromDay: Long,
    val toDay: Long,
    val glucose: AdvancedStats?,
    val measures: List<ReportMeasure>,
    val meds: List<ReportMed>,
    val meals: ReportMeals?,
    val steps: DayMean?,
) {
    val isEmpty: Boolean get() = glucose == null && measures.isEmpty() && meds.isEmpty() && meals == null && steps == null
}

/** Keeps [sections] that hold data in [fromMs, toMs]; days are local by each row's own offset. */
fun buildHealthReport(
    fromDay: Long,
    toDay: Long,
    fromMs: Long,
    toMs: Long,
    nowMs: Long,
    zone: ZoneId,
    sections: Set<String>,
    glucose: AdvancedStats?,
    types: List<MeasurementType>,
    rows: List<Measurement>,
    units: Map<String, String>,
    heightCm: Double?,
    meds: List<Medication>,
    intakes: List<MedicationIntake>,
    meals: List<MealIntakeRow>,
    stepsByDay: Map<Long, Double>,
): HealthReport {
    val days = fromDay..toDay
    val measures = measureSections(types.filter { it.key in sections }, rows.filter { it.tsMs in fromMs..toMs }, units, heightCm)
    val medRows = if (ReportSections.MEDICATIONS in sections) medSections(meds, intakes, fromMs, minOf(toMs, nowMs), zone) else emptyList()
    val mealDays = if (ReportSections.MEALS in sections) {
        dailyMealTotals(meals.filter { it.tsMs in fromMs..toMs }).filter { it.epochDay in days }
    } else {
        emptyList()
    }
    val steps = stepsByDay.filterKeys { it in days }.values.takeIf { ReportSections.STEPS in sections && it.isNotEmpty() }
    return HealthReport(
        fromDay = fromDay,
        toDay = toDay,
        glucose = glucose?.takeIf { ReportSections.GLUCOSE in sections && !it.isEmpty },
        measures = measures,
        meds = medRows,
        meals = mealDays.takeIf { it.isNotEmpty() }?.let(::mealMeans),
        steps = steps?.let { DayMean(it.average(), it.size) },
    )
}

private fun measureSections(
    types: List<MeasurementType>,
    rows: List<Measurement>,
    units: Map<String, String>,
    heightCm: Double?,
): List<ReportMeasure> {
    val byType = rows.sortedBy { it.tsMs }.groupBy { it.type }
    val out = ArrayList<ReportMeasure>()
    for (type in types) {
        val of = byType[type.key] ?: continue
        val u = type.unit(units[type.key])
        val first = of.map { it.tsMs to u.fromCanonical(it.value) }
        out += if (type.form == MeasurementForm.BLOOD_PRESSURE) {
            val second = of.mapNotNull { r -> r.value2?.let { r.tsMs to u.fromCanonical(it) } }
            ReportMeasure(
                type.key,
                type.labelRes(),
                listOf(
                    ReportSeries(HealthR.string.health_systolic, u.symbol, u.decimals, first),
                    ReportSeries(HealthR.string.health_diastolic, u.symbol, u.decimals, second),
                ),
            )
        } else {
            ReportMeasure(type.key, type.labelRes(), listOf(ReportSeries(type.labelRes(), u.symbol, u.decimals, first)))
        }
        if (type != MeasurementType.WEIGHT) continue
        val bmi = bmiPoints(of, heightCm)
        if (bmi.isNotEmpty()) {
            out += ReportMeasure("bmi", HealthR.string.health_bmi, listOf(ReportSeries(HealthR.string.health_bmi, "", BMI_DECIMALS, bmi)))
        }
    }
    return out
}

/** Active scheduled: taken against slots due by [untilMs]. Others: taken in range, when any. */
private fun medSections(
    meds: List<Medication>,
    intakes: List<MedicationIntake>,
    fromMs: Long,
    untilMs: Long,
    zone: ZoneId,
): List<ReportMed> = meds.mapNotNull { m ->
    val adherence = if (m.active) MedicationPlan.adherence(m, intakes, fromMs, untilMs, zone) else null
    if (adherence != null) {
        if (adherence.scheduled == 0 && adherence.taken == 0) return@mapNotNull null
        return@mapNotNull ReportMed(m.name, m.dose, adherence.taken, adherence.scheduled)
    }
    val taken = intakes.count { it.medicationId == m.id && it.status == IntakeStatus.TAKEN && it.atMs in fromMs..untilMs }
    if (taken == 0) null else ReportMed(m.name, m.dose, taken, null)
}

private fun mealMeans(days: List<DailyMealTotal>): ReportMeals {
    fun mean(f: (DailyMealTotal) -> PartialSum?): DayMean? {
        val kept = days.mapNotNull { d -> f(d)?.takeIf { it.complete }?.sum }
        return if (kept.isEmpty()) null else DayMean(kept.average(), kept.size)
    }
    return ReportMeals(days.size, days.map { it.carbsG }.average(), mean { it.proteinG }, mean { it.fatG }, mean { it.kcal })
}
