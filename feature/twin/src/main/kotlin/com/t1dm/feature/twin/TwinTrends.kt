package com.t1dm.feature.twin

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.labelRes
import com.t1dm.core.design.rememberT1dmHaptics
import com.t1dm.core.model.TwinScan
import com.t1dm.core.model.TwinTrait
import com.t1dm.core.model.TwinVital
import java.text.SimpleDateFormat
import java.util.Date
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
        val h = s[TwinTrait.HEIGHT] ?: return@TwinTrend null
        val w = s[TwinTrait.WEIGHT] ?: return@TwinTrend null
        w / ((h / 100) * (h / 100))
    },
    TwinTrend("body_fat", R.string.twin_trend_body_fat, "%", 1) { it[TwinTrait.BODY_FAT] },
    TwinTrend("muscle", R.string.twin_trend_muscle, "", 2) { it[TwinTrait.MUSCLE] },
    TwinTrend("survival_10y", R.string.twin_trend_survival, "%", 1) { s -> s[TwinTrait.SURVIVAL_10Y]?.let { it * 100 } },
)

val TWIN_VITALS = TwinVital.entries.map { v ->
    TwinTrend(v.key, v.labelRes(), v.unit, v.digits, conf = { it.confidence(v) }) { it[v] }
}

/** Scans only, oldest first; manual edits are not history. */
@Composable
fun TwinTrendsContent(
    trends: List<TwinTrend>,
    scans: List<TwinScan>,
    range: TwinRange,
    onRange: (TwinRange) -> Unit,
    @StringRes resetTitleRes: Int,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val now = remember(scans) { System.currentTimeMillis() }
    val shown = remember(scans, range) { range.of(scans, now) }
    val hasData = remember(scans, trends) { trends.any { t -> scans.any { t.of(it) != null } } }
    var confirmReset by remember { mutableStateOf(false) }
    val haptics = rememberT1dmHaptics()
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
        if (shown.isEmpty()) {
            item { NeedsScansCard() }
        } else {
            items(trends, key = { it.key }) { TrendCard(it, shown) }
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
private fun TrendCard(trend: TwinTrend, scans: List<TwinScan>) {
    val cs = MaterialTheme.colorScheme
    val points = remember(scans, trend) { trend.points(scans) }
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
                    val conf = trend.conf?.let { c -> scans.lastOrNull { trend.of(it) != null }?.let(c) }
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
            TrendChart(points, trend, unit, Modifier.fillMaxWidth().height(120.dp).padding(top = 8.dp))
        } else {
            Text(
                stringResource(R.string.twin_needs_scans),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TrendChart(points: List<Pair<Long, Double>>, trend: TwinTrend, unit: String, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val axis = MaterialTheme.typography.labelSmall.copy(color = cs.onSurfaceVariant)
    val tip = MaterialTheme.typography.labelSmall.copy(color = cs.onSurface)
    var scrubX by remember { mutableStateOf<Float?>(null) }
    val locale = LocalConfiguration.current.locales[0]
    val stamp = remember(locale) { SimpleDateFormat("MMM d HH:mm", locale) }
    Canvas(
        modifier
            .pointerInput(points) { detectTapGestures { scrubX = if (scrubX == null) it.x else null } }
            .pointerInput(points) {
                // Horizontal only: a vertical drag must still scroll the list of cards.
                detectHorizontalDragGestures(onDragEnd = { scrubX = null }, onDragCancel = { scrubX = null }) { change, _ ->
                    scrubX = change.position.x
                }
            },
    ) {
        val t0 = points.first().first.toDouble()
        val t1 = points.last().first.toDouble().let { if (it == t0) t0 + 1 else it }
        var lo = points.minOf { it.second }
        var hi = points.maxOf { it.second }
        if (hi - lo < 1e-9) {
            lo -= 1
            hi += 1
        }
        val pad = (hi - lo) * 0.12
        lo -= pad
        hi += pad
        val left = 0f
        val right = size.width
        val top = 4.dp.toPx()
        val bottom = size.height - 14.dp.toPx()
        fun x(t: Long) = (left + (t - t0) / (t1 - t0) * (right - left)).toFloat()
        fun y(v: Double) = (bottom - (v - lo) / (hi - lo) * (bottom - top)).toFloat()

        val grid = cs.onSurface.copy(alpha = 0.08f)
        listOf(top, (top + bottom) / 2, bottom).forEach { gy -> drawLine(grid, Offset(left, gy), Offset(right, gy), 1.dp.toPx()) }
        drawText(measurer.measure(fmt(hi - pad, trend, unit), axis), topLeft = Offset(left, bottom + 1.dp.toPx()))

        val line = Path()
        val area = Path()
        points.forEachIndexed { i, (t, v) ->
            val px = x(t)
            val py = y(v)
            if (i == 0) {
                line.moveTo(px, py)
                area.moveTo(px, bottom)
                area.lineTo(px, py)
            } else {
                line.lineTo(px, py)
                area.lineTo(px, py)
            }
        }
        area.lineTo(x(points.last().first), bottom)
        area.close()
        drawPath(area, Brush.verticalGradient(listOf(cs.primary.copy(alpha = 0.18f), Color.Transparent), top, bottom))
        drawPath(line, cs.primary, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val last = points.last()
        drawCircle(cs.surface, 6.dp.toPx(), Offset(x(last.first), y(last.second)))
        drawCircle(cs.primary, 4.dp.toPx(), Offset(x(last.first), y(last.second)))

        scrubX?.let { sx ->
            val near = points.minBy { abs(x(it.first) - sx) }
            val px = x(near.first)
            val py = y(near.second)
            drawLine(cs.onSurfaceVariant.copy(alpha = 0.5f), Offset(px, top), Offset(px, bottom), 1.dp.toPx())
            drawCircle(cs.surface, 6.dp.toPx(), Offset(px, py))
            drawCircle(cs.secondary, 4.dp.toPx(), Offset(px, py))
            val label = measurer.measure("${fmt(near.second, trend, unit)} | ${stamp.format(Date(near.first))}", tip)
            val lx = (px - label.size.width / 2f).coerceIn(0f, size.width - label.size.width)
            val box = 4.dp.toPx()
            drawRoundRect(
                cs.surface, Offset(lx - box, top), Size(label.size.width + box * 2, label.size.height.toFloat()),
                CornerRadius(box),
            )
            drawText(label, topLeft = Offset(lx, top))
        }
    }
}

private fun fmt(v: Double, t: TwinTrend, unit: String): String = t.format(v, unit)
