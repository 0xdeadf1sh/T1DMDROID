package com.polyphemus.feature.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.ScatterChart
import com.polyphemus.core.design.fadingEdges
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.design.text
import com.polyphemus.core.model.UnitSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Two daily series against each other; [data] null while loading. Display only. */
@Composable
fun CorrelationTab(
    data: CorrelationData?,
    window: CorrelationWindow,
    onWindow: (CorrelationWindow) -> Unit,
    unitSpace: UnitSpace,
) {
    val haptics = rememberPolyphemusHaptics()
    var xKey by rememberSaveable { mutableStateOf<String?>(null) }
    var yKey by rememberSaveable { mutableStateOf<String?>(null) }
    var lag by rememberSaveable { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxSize().fadingEdges(scroll).verticalScroll(scroll).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CorrelationWindow.entries.forEach { w ->
                FilterChip(
                    selected = w == window,
                    onClick = { haptics.perform(HapticEvent.SegmentTick); onWindow(w) },
                    label = { Text("${w.days}d") },
                )
            }
        }
        Text(
            stringResource(R.string.stats_corr_caption),
            style = MaterialTheme.typography.bodySmall,
            color = LocalContentColor.current.copy(alpha = 0.7f),
        )
        if (data == null) {
            Text(stringResource(R.string.stats_loading), style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        val series = data.series
        if (series.size < 2) {
            InfoCard(stringResource(R.string.stats_corr_empty))
            return@Column
        }
        val x = series.firstOrNull { it.key == xKey } ?: series[0]
        val y = series.firstOrNull { it.key == yKey } ?: series.first { it !== x }
        SeriesPicker("X", series, x) { xKey = it }
        SeriesPicker("Y", series, y) { yKey = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to R.string.stats_corr_lag_0, 1 to R.string.stats_corr_lag_1).forEach { (d, label) ->
                FilterChip(
                    selected = lag == d,
                    onClick = { haptics.perform(HapticEvent.SegmentTick); lag = d },
                    label = { Text(stringResource(label)) },
                )
            }
        }
        val inputs = listOf(data, x.key, y.key, lag)
        val result by produceState<Pair<List<Any>, Correlation>?>(null, inputs) {
            value = inputs to withContext(Dispatchers.Default) { correlate(x.byDay, y.byDay, lag, data.fromDay, data.toDay) }
        }
        val c = result?.takeIf { it.first == inputs }?.second ?: return@Column
        val fx = remember(x, unitSpace) { shown(x, unitSpace) }
        val fy = remember(y, unitSpace) { shown(y, unitSpace) }
        SectionCard("${y.label.text()} / ${x.label.text()}") {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.stats_n, c.n), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        c.r != null -> "r=" + "%.2f".format(Locale.getDefault(), c.r)
                        c.constant -> stringResource(R.string.stats_corr_constant)
                        else -> pluralStringResource(R.plurals.stats_corr_more_days, c.needed, c.needed)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (c.n > 0) {
                Box(Modifier.height(8.dp))
                ScatterChart(
                    points = c.x.indices.map { fx.value(c.x[it]) to fy.value(c.y[it]) },
                    formatX = fx::format,
                    formatY = fy::format,
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                )
                Box(Modifier.height(6.dp))
                val dim = LocalContentColor.current.copy(alpha = 0.7f)
                Text("X: ${axisLabel(x.label.text(), fx.unit)}", style = MaterialTheme.typography.bodySmall, color = dim)
                Text("Y: ${axisLabel(y.label.text(), fy.unit)}", style = MaterialTheme.typography.bodySmall, color = dim)
            }
        }
    }
}

private fun axisLabel(label: String, unit: String) = if (unit.isEmpty()) label else "$label ($unit)"

/** Glucose follows the unit switch where it is linear; Kovatchev falls back to mg/dL. */
private class Shown(val unit: String, val decimals: Int, val toUnit: (Double) -> Double) {
    fun value(v: Double) = toUnit(v)
    fun format(v: Double): String = "%.${decimals}f".format(Locale.getDefault(), v)
}

private fun shown(s: CorrelationSeries, unitSpace: UnitSpace): Shown =
    if (s.glucose && unitSpace == UnitSpace.MmolL) {
        Shown("mmol/L", 1) { convertBg(it, UnitSpace.MmolL) { v -> v } }
    } else {
        Shown(s.unit, s.decimals) { it }
    }

@Composable
private fun SeriesPicker(axis: String, series: List<CorrelationSeries>, selected: CorrelationSeries, onSelect: (String) -> Unit) {
    val haptics = rememberPolyphemusHaptics()
    var expanded by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(axis, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Box {
            OutlinedButton(onClick = { haptics.perform(HapticEvent.Tap); expanded = true }) { Text(selected.label.text()) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                series.forEach { s ->
                    DropdownMenuItem(
                        text = { Text(s.label.text()) },
                        onClick = {
                            expanded = false
                            haptics.perform(HapticEvent.SegmentTick)
                            onSelect(s.key)
                        },
                    )
                }
            }
        }
    }
}
