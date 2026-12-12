package com.polyphemus.feature.health

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.TrendChart
import com.polyphemus.core.model.DailyMealTotal
import com.polyphemus.core.model.PartialSum
import com.polyphemus.core.model.Measurement
import com.polyphemus.core.model.MeasurementType
import java.util.Locale

/** BMI per weight row from the user-set height; empty without one, so no card is drawn. */
fun bmiPoints(weights: List<Measurement>, heightCm: Double?): List<Pair<Long, Double>> =
    weights.mapNotNull { w -> MeasurementType.bmi(w.value, heightCm)?.let { w.tsMs to it } }

/** One trend in display units; [second] is a pair's second value. [latest] carries its unit. */
class MeasurementTrend(
    val key: String,
    @StringRes val labelRes: Int,
    val latest: String,
    val points: List<Pair<Long, Double>>,
    val second: List<Pair<Long, Double>>,
    val format: (Double) -> String,
)

/** Rows since [sinceMs] per type, BMI after weight; the Body tab and the PDF both draw these. */
fun measurementTrendsOf(
    types: List<MeasurementType>,
    rows: List<Measurement>,
    units: Map<String, String>,
    heightCm: Double?,
    sinceMs: Long?,
): List<MeasurementTrend> {
    val shown = sinceMs?.let { s -> rows.filter { it.tsMs >= s } } ?: rows
    val byType = shown.groupBy { it.type }
    val out = ArrayList<MeasurementTrend>()
    for (type in types) {
        val of = byType[type.key] ?: continue
        val unit = type.unit(units[type.key])
        out += MeasurementTrend(
            key = type.key,
            labelRes = type.labelRes(),
            latest = "${formatValue(of.last(), unit)} ${unit.symbol}",
            points = of.map { it.tsMs to unit.fromCanonical(it.value) },
            second = of.mapNotNull { r -> r.value2?.let { r.tsMs to unit.fromCanonical(it) } },
            format = { "%.${unit.decimals}f %s".format(Locale.ROOT, it, unit.symbol) },
        )
        if (type != MeasurementType.WEIGHT) continue
        val bmi = bmiPoints(of, heightCm)
        if (bmi.isEmpty()) continue
        out += MeasurementTrend("bmi", R.string.health_bmi, fmtBmi(bmi.last().second), bmi, emptyList(), ::fmtBmi)
    }
    return out
}

/** A card per [measurementTrendsOf] trend; [rows] oldest first. */
fun LazyListScope.measurementTrends(
    types: List<MeasurementType>,
    rows: List<Measurement>,
    units: Map<String, String>,
    heightCm: Double?,
    sinceMs: Long?,
) {
    trendCards(measurementTrendsOf(types, rows, units, heightCm, sinceMs))
}

/** Carbs per local day, then each macro on days every meal carried it; a partial sum would dip. */
fun mealTotalTrends(totals: List<DailyMealTotal>): List<MeasurementTrend> {
    fun at(day: Long) = day * 86_400_000L + 43_200_000L
    fun trend(key: String, @StringRes label: Int, unit: String, pts: List<Pair<Long, Double>>): MeasurementTrend? {
        if (pts.isEmpty()) return null
        val fmt = { v: Double -> "%.0f %s".format(Locale.ROOT, v, unit) }
        return MeasurementTrend(key, label, fmt(pts.last().second), pts, emptyList(), fmt)
    }
    fun complete(f: (DailyMealTotal) -> PartialSum?) =
        totals.mapNotNull { t -> f(t)?.takeIf { it.complete }?.let { at(t.epochDay) to it.sum } }
    return listOfNotNull(
        trend("meal_carbs", R.string.health_meal_carbs, "g", totals.map { at(it.epochDay) to it.carbsG }),
        trend("meal_protein", R.string.health_meal_protein, "g", complete { it.proteinG }),
        trend("meal_fat", R.string.health_meal_fat, "g", complete { it.fatG }),
        trend("meal_kcal", R.string.health_meal_kcal, "kcal", complete { it.kcal }),
    )
}

fun LazyListScope.trendCards(trends: List<MeasurementTrend>) {
    for (t in trends) {
        item(key = "m_${t.key}") {
            TrendCardFrame(stringResource(t.labelRes), t.latest) {
                if (t.points.size >= 2) TrendChart(t.points, t.format, Modifier.fillMaxWidth().height(120.dp), t.second)
            }
        }
    }
}

@Composable
private fun TrendCardFrame(label: String, latest: String, chart: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.healthCard(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Text(label.uppercase(), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            Text(latest, style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
        }
        chart()
    }
}
