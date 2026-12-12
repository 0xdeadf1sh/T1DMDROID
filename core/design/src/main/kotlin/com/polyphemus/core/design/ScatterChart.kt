package com.polyphemus.core.design

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp

/** One dot per (x, y); axes span the data, labelled at their ends. No fitted line. */
@Composable
fun ScatterChart(
    points: List<Pair<Double, Double>>,
    formatX: (Double) -> String,
    formatY: (Double) -> String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val axis = MaterialTheme.typography.labelSmall.copy(color = cs.onSurfaceVariant)
    Canvas(modifier) {
        if (points.isEmpty()) return@Canvas
        fun span(vs: List<Double>): Pair<Double, Double> {
            var lo = vs.min()
            var hi = vs.max()
            if (hi - lo < 1e-9) {
                lo -= 1
                hi += 1
            }
            val pad = (hi - lo) * 0.08
            return (lo - pad) to (hi + pad)
        }
        val (x0, x1) = span(points.map { it.first })
        val (y0, y1) = span(points.map { it.second })
        val yTop = measurer.measure(formatY(points.maxOf { it.second }), axis)
        val yBottom = measurer.measure(formatY(points.minOf { it.second }), axis)
        val xLeft = measurer.measure(formatX(points.minOf { it.first }), axis)
        val xRight = measurer.measure(formatX(points.maxOf { it.first }), axis)
        val left = maxOf(yTop.size.width, yBottom.size.width) + 6.dp.toPx()
        val right = size.width - 4.dp.toPx()
        val top = 4.dp.toPx()
        val bottom = size.height - xLeft.size.height - 4.dp.toPx()
        fun px(v: Double) = (left + (v - x0) / (x1 - x0) * (right - left)).toFloat()
        fun py(v: Double) = (bottom - (v - y0) / (y1 - y0) * (bottom - top)).toFloat()

        val grid = cs.onSurface.copy(alpha = 0.08f)
        listOf(top, (top + bottom) / 2, bottom).forEach { gy -> drawLine(grid, Offset(left, gy), Offset(right, gy), 1.dp.toPx()) }
        drawLine(grid, Offset(left, top), Offset(left, bottom), 1.dp.toPx())
        drawText(yTop, topLeft = Offset(0f, py(points.maxOf { it.second }) - yTop.size.height / 2f).coerceTop(0f))
        if (yBottom.layoutInput.text != yTop.layoutInput.text) drawText(
            yBottom,
            topLeft = Offset(0f, (py(points.minOf { it.second }) - yBottom.size.height / 2f).coerceAtMost(bottom - yBottom.size.height)),
        )
        drawText(xLeft, topLeft = Offset(px(points.minOf { it.first }) - xLeft.size.width / 2f, bottom + 2.dp.toPx()).coerceLeft(left))
        if (xRight.layoutInput.text != xLeft.layoutInput.text) drawText(
            xRight,
            topLeft = Offset((px(points.maxOf { it.first }) - xRight.size.width / 2f).coerceAtMost(size.width - xRight.size.width), bottom + 2.dp.toPx()),
        )

        val dot = cs.primary.copy(alpha = 0.7f)
        val r = 3.5.dp.toPx()
        points.forEach { (x, y) -> drawCircle(dot, r, Offset(px(x), py(y))) }
    }
}

private fun Offset.coerceTop(min: Float) = Offset(x, y.coerceAtLeast(min))

private fun Offset.coerceLeft(min: Float) = Offset(x.coerceAtLeast(min), y)
