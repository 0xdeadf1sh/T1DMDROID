package com.polyphemus.ui.graph

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.rememberTextMeasurer
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.LocalPolyphemusFonts
import com.polyphemus.core.design.LocalPolyphemusHaptics
import com.polyphemus.core.design.LocalPolyphemusSemantics
import com.polyphemus.core.design.logMarkerIcon
import com.polyphemus.core.model.AlertThresholds
import com.polyphemus.core.model.CurveKind
import com.polyphemus.core.model.LogMarker
import com.polyphemus.core.model.UnitSpace
import kotlin.math.abs

/** Fixed-viewport chart over one bout's glucose, no pinch/pan. */
@Composable
fun SessionScrubGraph(
    frame: GraphFrame,
    cursorMs: Long,
    windowStartMs: Long,
    windowSpanMs: Long,
    sessionStartMs: Long,
    sessionEndMs: Long,
    modifier: Modifier = Modifier,
    unit: UnitSpace = UnitSpace.MgDl,
    kovatchevF: ((Double) -> Double)? = null,
    thresholds: AlertThresholds? = null,
    /** Loaded over the review window, not the live Logs feed, which is bounded at 400 rows. */
    logMarkers: List<LogMarker> = emptyList(),
    /** Positions in logMarkers of every log behind the tapped mark, all lanes. */
    onMarkerTap: ((List<Int>) -> Unit)? = null,
    tzOffsetMin: Int = 0,
    rangeMinMgdl: Int? = null,
    rangeMaxMgdl: Int? = null,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val graphText = rememberGraphText()
    val labels = remember(graphText) { GraphLabelCache() }
    val font = LocalPolyphemusFonts.current.text
    // Draw-phase scratch: the cursor moves at pointer rate.
    val tracePath = remember { Path() }
    // Inks from SEMANTIC roles, not the Material projection: a mark is the colour of its channel.
    val dpPx = density.density
    val semantics = LocalPolyphemusSemantics.current
    val carbMarkPainter = rememberVectorPainter(logMarkerIcon(CurveKind.CARB))
    val insulinMarkPainter = rememberVectorPainter(logMarkerIcon(CurveKind.INSULIN))
    val exerciseMarkPainter = rememberVectorPainter(logMarkerIcon(CurveKind.EXERCISE))
    val carbTint = remember(semantics.carb) { ColorFilter.tint(semantics.carb) }
    val insulinTint = remember(semantics.insulin) { ColorFilter.tint(semantics.insulin) }
    val exerciseTint = remember(semantics.primary) { ColorFilter.tint(semantics.primary) }
    val carbLane = remember(logMarkers) { markerLane(logMarkers, CurveKind.CARB) }
    val insulinLane = remember(logMarkers) { markerLane(logMarkers, CurveKind.INSULIN) }
    val exerciseLane = remember(logMarkers) { markerLane(logMarkers, CurveKind.EXERCISE) }
    val markSepPx = logMarkerSeparationPx(dpPx)
    val markSizePx = LOG_MARKER_DP * dpPx
    val traceStroke = remember { Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round) }

    // From [GraphInsets], never transcribed, so both panels sit on the same axis.
    val leftDp = GraphInsets.left()
    val leftPx = with(density) { leftDp.toPx() }
    val rightPx = with(density) { GraphInsets.Right.toPx() }
    val topPx = with(density) { GraphInsets.top(false).toPx() }
    val bottomPx = with(density) { GraphInsets.Bottom.toPx() }

    val haptics = LocalPolyphemusHaptics.current
    val markerTap by rememberUpdatedState(onMarkerTap)
    // Clusters rebuilt per tap from the current window, exactly as the draw pass builds them.
    val hitMarkers by rememberUpdatedState<(Offset, Float, Float) -> List<Int>>({ pos, w, h ->
        val plotRight = w - rightPx
        val start = windowStartMs.toDouble()
        val span = windowSpanMs.toDouble()
        fun clusters(lane: MarkerLane) =
            clusterLogMarkers(lane.marks, start, span, leftPx, plotRight, markSepPx)
        hitTestLogMarkers(
            pos.x, pos.y, leftPx, plotRight, h - bottomPx, dpPx,
            insulinLane, clusters(insulinLane),
            carbLane, clusters(carbLane),
            exerciseLane, clusters(exerciseLane),
        )
    })

    Canvas(
        modifier.pointerInput(Unit) {
            detectLogMarkerTaps { pos ->
                val sink = markerTap ?: return@detectLogMarkerTaps
                val hit = hitMarkers(pos, size.width.toFloat(), size.height.toFloat())
                if (hit.isEmpty()) return@detectLogMarkerTaps
                haptics.perform(HapticEvent.Tap)
                sink(hit)
            }
        },
    ) {
        val plotLeft = leftPx
        val plotTop = topPx
        val plotRight = size.width - rightPx
        val plotBottom = size.height - bottomPx
        val plotWidth = (plotRight - plotLeft).toDouble().coerceAtLeast(1.0)
        val plotHeight = (plotBottom - plotTop).coerceAtLeast(1f)
        val viewStartMs = windowStartMs.toDouble()
        val viewSpanMs = windowSpanMs.toDouble().coerceAtLeast(1.0)
        val ppm = plotWidth / viewSpanMs

        // Over the whole frame, not a slice: axis settles once, holds still as the thumb travels.
        var yMin = Float.POSITIVE_INFINITY
        var yMax = Float.NEGATIVE_INFINITY
        for (i in 0 until frame.size) {
            if (frame.ys[i] < yMin) yMin = frame.ys[i]
            if (frame.ys[i] > yMax) yMax = frame.ys[i]
        }
        if (!yMin.isFinite() || !yMax.isFinite()) { yMin = 0f; yMax = 1f }
        val fixed = if (rangeMinMgdl != null && rangeMaxMgdl != null) {
            val (railLo, railHi) = axisRailsMgdl(unit, rangeMinMgdl, rangeMaxMgdl, thresholds)
            fixedYRange(yMin, yMax, unit, railLo, railHi, kovatchevF)
        } else {
            null
        }
        if (fixed != null) {
            yMin = fixed.first; yMax = fixed.second
        } else {
            val minSpanY = minValueSpan(unit)
            if (yMax - yMin < minSpanY) {
                val mid = (yMax + yMin) / 2f
                yMin = mid - minSpanY / 2f; yMax = mid + minSpanY / 2f
            }
            val padY = (yMax - yMin) * 0.08f
            yMin -= padY; yMax += padY
        }
        val ppv = plotHeight / (yMax - yMin)

        fun absToPx(ms: Double): Float = (plotLeft + (ms - viewStartMs) * ppm).toFloat()
        fun yToPx(v: Float): Float = plotBottom - (v - yMin) * ppv

        drawGraphFurniture(
            unit = unit,
            kovatchevF = kovatchevF,
            tzOffsetMin = tzOffsetMin,
            plotLeft = plotLeft, plotTop = plotTop, plotRight = plotRight, plotBottom = plotBottom,
            viewStartMs = viewStartMs, viewSpanMs = viewSpanMs,
            yMin = yMin, yMax = yMax,
            thresholds = thresholds,
            predictedClock = null,
            measurer = measurer,
            cs = cs,
            labels = labels,
            text = graphText,
            font = font,
        )

        clipRect(left = plotLeft, top = plotTop, right = plotRight, bottom = plotBottom) {
            // The bout itself, shaded: window past both ends, nothing else marks the stretch.
            val sx0 = absToPx(sessionStartMs.toDouble()).coerceIn(plotLeft, plotRight)
            val sx1 = absToPx(sessionEndMs.toDouble()).coerceIn(plotLeft, plotRight)
            if (sx1 - sx0 > 0.5f) {
                drawRect(
                    cs.primary.copy(alpha = 0.10f),
                    topLeft = Offset(sx0, plotTop),
                    size = Size(sx1 - sx0, plotBottom - plotTop),
                )
            }

            // Inside the clip and BEFORE the trace: an icon must never sit atop the glucose line.
            if (logMarkers.isNotEmpty()) {
                drawLogMarkers(
                    clusterLogMarkers(
                        insulinLane.marks, windowStartMs.toDouble(), windowSpanMs.toDouble(),
                        plotLeft, plotRight, markSepPx,
                    ),
                    insulinMarkPainter, insulinTint, markSizePx,
                    logMarkerLaneTop(CurveKind.INSULIN, plotBottom, dpPx),
                )
                drawLogMarkers(
                    clusterLogMarkers(
                        carbLane.marks, windowStartMs.toDouble(), windowSpanMs.toDouble(),
                        plotLeft, plotRight, markSepPx,
                    ),
                    carbMarkPainter, carbTint, markSizePx,
                    logMarkerLaneTop(CurveKind.CARB, plotBottom, dpPx),
                )
                drawLogMarkers(
                    clusterLogMarkers(
                        exerciseLane.marks, windowStartMs.toDouble(), windowSpanMs.toDouble(),
                        plotLeft, plotRight, markSepPx,
                    ),
                    exerciseMarkPainter, exerciseTint, markSizePx,
                    logMarkerLaneTop(CurveKind.EXERCISE, plotBottom, dpPx),
                )
            }

            // Breaks are honoured: a dropout must not be bridged by a line nothing measured.
            if (!frame.isEmpty) {
                val path = tracePath
                path.reset()
                var open = false
                fun flush() {
                    if (open) { drawPath(path, cs.primary, style = traceStroke); path.reset(); open = false }
                }
                for (i in 0 until frame.size) {
                    val x = absToPx(frame.absMs(i))
                    val y = yToPx(frame.ys[i])
                    if (!open) { path.moveTo(x, y); open = true } else path.lineTo(x, y)
                    if (i < frame.size - 1 && frame.breakAfter[i]) flush()
                }
                flush()
            }

            val cx = scrubCursorPx(cursorMs, viewStartMs, ppm, plotLeft, plotRight)
            drawLine(
                cs.onSurface.copy(alpha = 0.55f),
                Offset(cx, plotTop), Offset(cx, plotBottom),
                strokeWidth = 1.5f,
            )
        }
    }
}

/** HELD in the plot box, not dropped past its edge: window ends wall-clock, cursor snaps. */
internal fun scrubCursorPx(
    cursorMs: Long,
    viewStartMs: Double,
    ppm: Double,
    plotLeft: Float,
    plotRight: Float,
): Float = (plotLeft + (cursorMs - viewStartMs) * ppm).toFloat()
    .coerceIn(plotLeft, plotRight.coerceAtLeast(plotLeft))

/** The instant a slider at fraction points at, snapped to the nearest multiple of gridMs. */
fun scrubCursorOf(windowStartMs: Long, windowSpanMs: Long, fraction: Float, gridMs: Long): Long {
    if (gridMs <= 0L) return windowStartMs
    val f = fraction.coerceIn(0f, 1f).toDouble()
    val raw = windowStartMs + (f * windowSpanMs.coerceAtLeast(0L)).toLong()
    return Math.floorDiv(raw + gridMs / 2, gridMs) * gridMs
}

/** The read-out as (label, value) pairs; a null value is a row with nothing measured there. */
fun sessionScrubRows(
    frame: GraphFrame,
    cursorMs: Long,
    gridMs: Long,
    unit: UnitSpace,
    tzOffsetMin: Int,
    text: GraphText,
): List<Pair<String, String?>> = listOf(
    text.local to formatClock(cursorMs, tzOffsetMin),
    "BG" to measuredAt(frame, cursorMs, gridMs)?.let { formatValue(it, unit) },
)

private fun measuredAt(frame: GraphFrame, cursorMs: Long, gridMs: Long): Float? {
    if (frame.isEmpty) return null
    val i = frame.nearestIndex(cursorMs.toDouble())
    if (i < 0) return null
    val half = (gridMs / 2).coerceAtLeast(1L)
    return if (abs(frame.absMs(i) - cursorMs) <= half) frame.ys[i] else null
}
