package com.polyphemus.app.stats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.polyphemus.app.di.AppContainer
import com.polyphemus.core.model.DailyMealTotal
import com.polyphemus.core.model.MealIntakeRow
import com.polyphemus.core.model.PartialSum
import com.polyphemus.core.model.Measurement
import com.polyphemus.core.model.MeasurementType
import com.polyphemus.core.model.Medication
import com.polyphemus.core.model.MedicationIntake
import com.polyphemus.core.model.StatSample
import com.polyphemus.core.model.TargetRange
import com.polyphemus.core.model.Trackers
import com.polyphemus.core.model.UiText
import com.polyphemus.core.model.UnitSpace
import com.polyphemus.core.model.dailyMealTotals
import com.polyphemus.core.model.localEpochDay
import com.polyphemus.feature.health.R as HealthR
import com.polyphemus.feature.health.labelRes
import com.polyphemus.feature.stats.CorrelationData
import com.polyphemus.feature.stats.CorrelationSeries
import com.polyphemus.feature.stats.CorrelationTab
import com.polyphemus.feature.stats.CorrelationWindow
import com.polyphemus.feature.stats.R
import com.polyphemus.feature.stats.dailyAdherence
import com.polyphemus.feature.stats.dailyGlucose
import com.polyphemus.feature.stats.dailyMeasurement
import com.polyphemus.feature.stats.dailySteps
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.ZoneId

private const val DAY_MS = 86_400_000L

/** Stats → Correlation: read local tables, reduce off the main thread, paint. */
@Composable
internal fun CorrelationRoute(container: AppContainer) {
    var window by rememberSaveable { mutableStateOf(CorrelationWindow.D90) }
    val trackers by container.trackers.collectAsState(null)
    val recordSteps by container.settingsStore.recordSteps.collectAsState(false)
    val target by container.statsRepository.targetRange.collectAsState(null)
    val unitSpace by container.statsRepository.unitSpace.collectAsState(UnitSpace.MgDl)
    val data by produceState<CorrelationData?>(null, window, trackers, recordSteps, target) {
        value = null
        val on = trackers ?: return@produceState
        val range = target ?: return@produceState
        value = withContext(container.dispatchers.default) {
            loadCorrelation(container, window, on, recordSteps, range, System.currentTimeMillis(), ZoneId.systemDefault())
        }
    }
    CorrelationTab(data, window, { window = it }, unitSpace)
}

private suspend fun loadCorrelation(
    container: AppContainer,
    window: CorrelationWindow,
    trackers: Set<String>,
    recordSteps: Boolean,
    target: TargetRange,
    nowMs: Long,
    zone: ZoneId,
): CorrelationData {
    val today = localEpochDay(nowMs, MeasurementType.tzOffsetMin(nowMs, zone))
    val toDay = today - 1
    val fromDay = today - window.days
    // Two days of margin each side cover any UTC offset; rows are then keyed by their own day.
    val fromMs = (fromDay - 2) * DAY_MS
    val toMs = (toDay + 2) * DAY_MS
    val types = MeasurementType.entries.filter { it.key in trackers }
    val meds = Trackers.MEDICATIONS in trackers
    val series = correlationSeries(
        samples = container.statsRepository.statSamples(fromMs, toMs),
        target = target,
        recordSteps = recordSteps,
        types = types,
        rows = if (types.isEmpty()) emptyList() else container.measurements(types.map { it.key }).first(),
        units = container.settingsStore.healthUnits.first(),
        meals = container.mealIntakeSince(fromMs).first(),
        meds = if (meds) container.medications.first() else null,
        intakes = if (meds) container.intakesSince(fromMs).first() else emptyList(),
        zone = zone,
        fromDay = fromDay,
        toDay = toDay,
    )
    return CorrelationData(series, fromDay, toDay)
}

/** Every series with a value in [fromDay - 1, toDay]; [meds] null when its tracker is off. */
internal fun correlationSeries(
    samples: List<StatSample>,
    target: TargetRange,
    recordSteps: Boolean,
    types: List<MeasurementType>,
    rows: List<Measurement>,
    units: Map<String, String>,
    meals: List<MealIntakeRow>,
    meds: List<Medication>?,
    intakes: List<MedicationIntake>,
    zone: ZoneId,
    fromDay: Long,
    toDay: Long,
): List<CorrelationSeries> {
    val days = (fromDay - 1)..toDay
    val out = ArrayList<CorrelationSeries>()
    fun add(key: String, label: UiText, unit: String, decimals: Int, byDay: Map<Long, Double>, glucose: Boolean = false) {
        val kept = byDay.filterKeys { it in days }
        if (kept.isNotEmpty()) out += CorrelationSeries(key, label, unit, decimals, kept, glucose)
    }
    val (mean, share) = dailyGlucose(samples, target)
    add("bg_mean", UiText.res(R.string.stats_corr_mean_bg), "mg/dL", 0, mean, glucose = true)
    add("bg_in_range", UiText.res(R.string.stats_corr_in_range, target.lowMgdl, target.highMgdl), "%", 0, share)
    if (recordSteps) add("steps", UiText.res(HealthR.string.health_steps), "", 0, dailySteps(samples))
    for (type in types) {
        val unit = type.unit(units[type.key])
        if (type == MeasurementType.BLOOD_PRESSURE) {
            add("sys", UiText.res(HealthR.string.health_systolic), unit.symbol, 0, dailyMeasurement(type, rows, unit))
            add("dia", UiText.res(HealthR.string.health_diastolic), unit.symbol, 0, dailyMeasurement(type, rows, unit, second = true))
        } else {
            add(type.key, UiText.res(type.labelRes()), unit.symbol, unit.decimals, dailyMeasurement(type, rows, unit))
        }
    }
    val totals = dailyMealTotals(meals)
    add("meal_carbs", UiText.res(HealthR.string.health_meal_carbs), "g", 0, totals.associate { it.epochDay to it.carbsG })
    // A partial sum would dip on days some meal lacked the macro, as on the Body tab.
    fun complete(f: (DailyMealTotal) -> PartialSum?) =
        totals.mapNotNull { t -> f(t)?.takeIf { it.complete }?.let { t.epochDay to it.sum } }.toMap()
    add("meal_protein", UiText.res(HealthR.string.health_meal_protein), "g", 0, complete { it.proteinG })
    add("meal_fat", UiText.res(HealthR.string.health_meal_fat), "g", 0, complete { it.fatG })
    add("meal_kcal", UiText.res(HealthR.string.health_meal_kcal), "kcal", 0, complete { it.kcal })
    if (meds != null) add("meds", UiText.res(R.string.stats_corr_doses), "%", 0, dailyAdherence(meds, intakes, zone, days.first, toDay))
    return out
}
