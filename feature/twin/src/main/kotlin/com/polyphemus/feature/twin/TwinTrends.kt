package com.polyphemus.feature.twin

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.TrendChart
import com.polyphemus.core.design.labelRes
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.model.MeasurementType
import com.polyphemus.core.model.TwinScan
import com.polyphemus.core.model.TwinTrait
import com.polyphemus.core.model.TwinVital
import java.util.Locale
import kotlin.math.abs

enum class TwinRange(val days: Int?) {
    WEEK(7),
    MONTH(30),
    ALL(null),
    ;

    val ms: Long? get() = days?.let { it * 86_400_000L }

    fun of(scans: List<TwinScan>, nowMs: Long): List<TwinScan> =
        ms?.let { span -> scans.filter { it.atMs >= nowMs - span } } ?: scans
}

/** [key] is the list key; [labelRes] is shown upper-cased, [unitRes] overrides [unit] when set. */
class TwinTrend(
    val key: String,
    @StringRes val labelRes: Int,
    val unit: String,
    val digits: Int,
    val conf: ((TwinScan) -> Double?)? = null,
    @StringRes val unitRes: Int? = null,
    val of: (TwinScan) -> Double?,
) {
    fun points(scans: List<TwinScan>): List<Pair<Long, Double>> = scans.mapNotNull { s -> of(s)?.let { s.atMs to it } }

    fun unitText(r: Resources): String = unitRes?.let { r.getString(it) } ?: unit

    fun format(v: Double, unit: String): String =
        "%.${digits}f".format(Locale.ROOT, v) + if (unit.isEmpty()) "" else " $unit"
}

val TWIN_TRAITS = listOf(
    TwinTrend("age", R.string.twin_trend_age, "", 1, unitRes = R.string.twin_unit_years) { it[TwinTrait.AGE] },
    TwinTrend("height", R.string.twin_trend_height, "cm", 1) { it[TwinTrait.HEIGHT] },
    TwinTrend("weight", R.string.twin_trend_weight, "kg", 1) { it[TwinTrait.WEIGHT] },
    TwinTrend("bmi", R.string.twin_trend_bmi, "kg/m^2", 1) { s ->
        s[TwinTrait.WEIGHT]?.let { MeasurementType.bmi(it, s[TwinTrait.HEIGHT]) }
    },
    TwinTrend("body_fat", R.string.twin_trend_body_fat, "%", 1) { it[TwinTrait.BODY_FAT] },
    TwinTrend("muscle", R.string.twin_trend_muscle, "", 2) { it[TwinTrait.MUSCLE] },
    TwinTrend("survival_10y", R.string.twin_trend_survival, "%", 1) { s -> s[TwinTrait.SURVIVAL_10Y]?.let { it * 100 } },
)

val TWIN_VITALS = TwinVital.entries.map { v ->
    TwinTrend(v.key, v.labelRes(), v.unit, v.digits, conf = { it.confidence(v) }) { it[v] }
}

/** Oldest first; [series] replaces a trend's scan points by key; [leading] follows the chips. */
@Composable
fun TwinTrendsContent(
    trends: List<TwinTrend>,
    scans: List<TwinScan>,
    range: TwinRange,
    onRange: (TwinRange) -> Unit,
    @StringRes resetTitleRes: Int,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    series: Map<String, List<Pair<Long, Double>>> = emptyMap(),
    leading: LazyListScope.() -> Unit = {},
) {
    val now = remember(scans, series) { System.currentTimeMillis() }
    val shown = remember(scans, range) { range.of(scans, now) }
    val shownSeries = remember(series, range, now) {
        range.ms?.let { span -> series.mapValues { (_, pts) -> pts.filter { it.first >= now - span } } } ?: series
    }
    val hasData = remember(scans, trends, series) {
        trends.any { t -> series[t.key]?.isNotEmpty() ?: scans.any { t.of(it) != null } }
    }
    var confirmReset by remember { mutableStateOf(false) }
    val haptics = rememberPolyphemusHaptics()
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { haptics.perform(HapticEvent.Reject); confirmReset = false },
            title = { Text(stringResource(resetTitleRes)) },
            confirmButton = {
                TextButton(onClick = { haptics.perform(HapticEvent.Commit); onReset(); confirmReset = false }) {
                    Text(stringResource(R.string.twin_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { haptics.perform(HapticEvent.Reject); confirmReset = false }) {
                    Text(stringResource(R.string.twin_cancel))
                }
            },
        )
    }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TwinRange.entries.forEach { r ->
                    val label = r.days?.let { stringResource(R.string.twin_range_days, it) }
                        ?: stringResource(R.string.twin_range_all)
                    FilterChip(selected = r == range, onClick = { onRange(r) }, label = { Text(label) })
                }
            }
        }
        leading()
        if (shown.isEmpty()) {
            item { NeedsScansCard() }
        } else {
            items(trends, key = { it.key }) { TrendCard(it, shown, shownSeries[it.key]) }
        }
        if (hasData) {
            item {
                OutlinedButton(
                    onClick = { haptics.perform(HapticEvent.Warn); confirmReset = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.twin_reset)) }
            }
        }
    }
}

@Composable
private fun NeedsScansCard() {
    val cs = MaterialTheme.colorScheme
    Text(
        stringResource(R.string.twin_needs_scans),
        Modifier
            .fillMaxWidth()
            .border(1.dp, cs.primary.copy(alpha = 0.25f), RoundedCornerShape(6.dp))
            .background(cs.surface.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
            .padding(12.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = cs.onSurfaceVariant,
    )
}

@Composable
private fun TrendCard(trend: TwinTrend, scans: List<TwinScan>, series: List<Pair<Long, Double>>?) {
    val cs = MaterialTheme.colorScheme
    val points = remember(scans, trend, series) { series ?: trend.points(scans) }
    val label = stringResource(trend.labelRes).uppercase(LocalContext.current.resources.configuration.locales[0])
    val unit = trend.unitRes?.let { stringResource(it) } ?: trend.unit
    Column(
        Modifier
            .fillMaxWidth()
            .border(1.dp, cs.primary.copy(alpha = 0.25f), RoundedCornerShape(6.dp))
            .background(cs.surface.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
            .padding(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            points.lastOrNull()?.let { (_, v) ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    // A series value shares its instant with the scan that holds its confidence.
                    val at = points.last().first
                    val conf = trend.conf?.let { c ->
                        (if (series != null) scans.lastOrNull { it.atMs == at } else scans.lastOrNull { trend.of(it) != null })?.let(c)
                    }
                    if (conf != null) ConfidenceIcon(null, label, conf.toFloat(), cs.primary, 16.dp)
                    Text(fmt(v, trend, unit), style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                }
            }
        }
        if (points.size >= 2) {
            val delta = points.last().second - points.first().second
            Text(
                stringResource(R.string.twin_since_first, (if (delta >= 0) "+" else "-") + fmt(abs(delta), trend, unit)),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            TrendChart(
                points,
                { fmt(it, trend, unit) },
                Modifier.fillMaxWidth().height(120.dp).padding(top = 8.dp),
            )
        } else {
            Text(
                stringResource(R.string.twin_needs_scans),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

private fun fmt(v: Double, t: TwinTrend, unit: String): String = t.format(v, unit)
