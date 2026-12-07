package com.t1dm.feature.health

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
import com.t1dm.core.design.TrendChart
import com.t1dm.core.model.Measurement
import com.t1dm.core.model.MeasurementType

/** BMI per weight row from the user-set height; empty without one, so no card is drawn. */
fun bmiPoints(weights: List<Measurement>, heightCm: Double?): List<Pair<Long, Double>> =
    weights.mapNotNull { w -> MeasurementType.bmi(w.value, heightCm)?.let { w.tsMs to it } }

/** A card per type with rows since [sinceMs], BMI after weight; [rows] oldest first. */
fun LazyListScope.measurementTrends(
    types: List<MeasurementType>,
    rows: List<Measurement>,
    units: Map<String, String>,
    heightCm: Double?,
    sinceMs: Long?,
) {
    val shown = sinceMs?.let { s -> rows.filter { it.tsMs >= s } } ?: rows
    val byType = shown.groupBy { it.type }
    for (type in types) {
        val of = byType[type.key] ?: continue
        val unit = type.unit(units[type.key])
        item(key = "m_${type.key}") {
            TrendCardFrame(stringResource(type.labelRes()), "${formatValue(of.last(), unit)} ${unit.symbol}") {
                if (of.size >= 2) MeasurementChart(of, unit, Modifier.fillMaxWidth().height(120.dp))
            }
        }
        if (type != MeasurementType.WEIGHT) continue
        val bmi = bmiPoints(of, heightCm)
        if (bmi.isEmpty()) continue
        item(key = "m_bmi") {
            TrendCardFrame(stringResource(R.string.health_bmi), fmtBmi(bmi.last().second)) {
                if (bmi.size >= 2) TrendChart(bmi, ::fmtBmi, Modifier.fillMaxWidth().height(120.dp))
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
