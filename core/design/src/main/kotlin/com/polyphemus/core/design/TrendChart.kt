package com.polyphemus.core.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.abs

/** Oldest first, at least two points; [second] shares the axes and draws unfilled. */
@Composable
fun TrendChart(
    points: List<Pair<Long, Double>>,
    format: (Double) -> String,
    modifier: Modifier = Modifier,
    second: List<Pair<Long, Double>> = emptyList(),
) {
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
        val all = points + second
        val t0 = all.minOf { it.first }.toDouble()
        val t1 = all.maxOf { it.first }.toDouble().let { if (it == t0) t0 + 1 else it }
        var lo = all.minOf { it.second }
        var hi = all.maxOf { it.second }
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
        drawText(measurer.measure(format(hi - pad), axis), topLeft = Offset(left, bottom + 1.dp.toPx()))

        fun line(series: List<Pair<Long, Double>>): Path = Path().apply {
            series.forEachIndexed { i, (t, v) -> if (i == 0) moveTo(x(t), y(v)) else lineTo(x(t), y(v)) }
        }
        val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        if (second.size >= 2) drawPath(line(second), cs.secondary, style = stroke)
        val area = line(points).apply {
            lineTo(x(points.last().first), bottom)
            lineTo(x(points.first().first), bottom)
            close()
        }
        drawPath(area, Brush.verticalGradient(listOf(cs.primary.copy(alpha = 0.18f), Color.Transparent), top, bottom))
        drawPath(line(points), cs.primary, style = stroke)
        val last = points.last()
        drawCircle(cs.surface, 6.dp.toPx(), Offset(x(last.first), y(last.second)))
        drawCircle(cs.primary, 4.dp.toPx(), Offset(x(last.first), y(last.second)))

        scrubX?.let { sx ->
            val near = all.minBy { abs(x(it.first) - sx) }
            val px = x(near.first)
            val py = y(near.second)
            drawLine(cs.onSurfaceVariant.copy(alpha = 0.5f), Offset(px, top), Offset(px, bottom), 1.dp.toPx())
            drawCircle(cs.surface, 6.dp.toPx(), Offset(px, py))
            drawCircle(cs.secondary, 4.dp.toPx(), Offset(px, py))
            val label = measurer.measure("${format(near.second)} | ${stamp.format(Date(near.first))}", tip)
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
