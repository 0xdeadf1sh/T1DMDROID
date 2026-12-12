package com.polyphemus.feature.analyze

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.polyphemus.core.design.LocalAnimationsEnabled
import com.polyphemus.core.design.LocalPolyphemusFonts
import com.polyphemus.core.design.LocalPolyphemusSemantics
import com.polyphemus.core.design.ThemeIds
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** How a section comes in: one per theme. */
internal enum class Reveal { SCAN, LANES, SECTOR, POP, RAIN, NONE }

/** How a section is outlined. */
internal enum class Frame { CUT, LINE, ROUND, PLAIN, BRACKET }

/** The current theme as the report draws it; [animate] false draws every final state at once. */
internal class ReportStyle(
    val themeId: String,
    val primary: Color,
    val secondary: Color,
    val ink: Color,
    val muted: Color,
    val grid: Color,
    val surface: Color,
    val reveal: Reveal,
    val frame: Frame,
    /** Numbers resolve from hex glyphs; otherwise they count up. */
    val scramble: Boolean,
    val animate: Boolean,
)

@Composable
internal fun rememberReportStyle(): ReportStyle {
    val p = LocalPolyphemusSemantics.current
    val on = LocalAnimationsEnabled.current
    return remember(p, on) {
        val (reveal, frame, scramble) = when (p.id) {
            ThemeIds.POLYPHEMUS -> Triple(Reveal.SCAN, Frame.CUT, true)
            ThemeIds.TRON -> Triple(Reveal.LANES, Frame.LINE, true)
            ThemeIds.UMBRELLA -> Triple(Reveal.SECTOR, Frame.CUT, true)
            ThemeIds.HELLO_KITTY -> Triple(Reveal.POP, Frame.ROUND, false)
            ThemeIds.MATRIX -> Triple(Reveal.RAIN, Frame.BRACKET, true)
            else -> Triple(Reveal.NONE, Frame.PLAIN, false)
        }
        val animate = on && p.id != ThemeIds.EINK
        ReportStyle(
            p.id, p.primary, p.secondary, p.ink, p.inkMuted, p.grid, p.surface,
            if (animate) reveal else Reveal.NONE, frame, scramble, animate,
        )
    }
}

/** Seconds since the report opened; sections start [STAGGER_S] apart and take [SECTION_S]. */
internal fun sectionProgress(elapsed: Float, index: Int): Float = ((elapsed - index * STAGGER_S) / SECTION_S).coerceIn(0f, 1f)

internal const val STAGGER_S = 0.16f
internal const val SECTION_S = 0.75f

/** Seconds until section [sections] - 1 has finished. */
internal fun revealSeconds(sections: Int): Float = (sections - 1) * STAGGER_S + SECTION_S

/** Letters and digits past the resolved prefix show as hex glyphs that change with [tick]. */
internal fun scramble(text: String, p: Float, tick: Int): String {
    if (p >= 1f) return text
    val keep = (text.length * p).toInt()
    return buildString(text.length) {
        text.forEachIndexed { i, c ->
            append(if (i < keep || !c.isLetterOrDigit()) c else GLYPHS[(hash(i, tick) * GLYPHS.length).toInt().coerceIn(0, GLYPHS.length - 1)])
        }
    }
}

private const val GLYPHS = "0123456789abcdef"

internal fun Modifier.reveal(style: ReportStyle, seed: Int, progress: () -> Float): Modifier = when (style.reveal) {
    Reveal.NONE -> this
    Reveal.POP -> graphicsLayer {
        val p = progress()
        val s = 0.82f + 0.18f * p + 0.1f * sin(p * PI.toFloat())
        scaleX = s
        scaleY = s
        alpha = (p * 3f).coerceIn(0f, 1f)
    }
    else -> drawWithContent {
        val p = progress()
        val w = size.width
        val h = size.height
        when {
            p >= 1f -> drawContent()
            p <= 0f -> Unit
            style.reveal == Reveal.SCAN -> {
                val y = h * p
                clipRect(bottom = y) { this@drawWithContent.drawContent() }
                drawRect(style.primary.copy(alpha = 0.18f), Offset(0f, y), Size(w, min(18f, h - y)))
                drawRect(style.secondary, Offset(0f, y - 2f), Size(w, 2f))
            }
            style.reveal == Reveal.LANES -> {
                val x = w * p
                clipRect(right = x) { this@drawWithContent.drawContent() }
                drawRect(style.primary, Offset(x - 3f, 0f), Size(3f, h))
                for (k in 1..3) drawRect(style.primary.copy(alpha = 0.5f), Offset(x, h * k / 4f), Size(min(48f, w - x), 2f))
            }
            style.reveal == Reveal.SECTOR -> {
                val c = Offset(w / 2f, h / 2f)
                val r = max(w, h)
                val wedge = Path().apply {
                    moveTo(c.x, c.y)
                    arcTo(Rect(c.x - r, c.y - r, c.x + r, c.y + r), -90f, 359.9f * p, false)
                    close()
                }
                clipPath(wedge) { this@drawWithContent.drawContent() }
                val a = (-90f + 360f * p) * PI.toFloat() / 180f
                drawLine(style.primary, c, Offset(c.x + r * cos(a), c.y + r * sin(a)), 2f)
            }
            else -> {
                val cw = w / RAIN_COLUMNS
                for (i in 0 until RAIN_COLUMNS) {
                    val q = (p * 1.5f - hash(i, seed) * 0.5f).coerceIn(0f, 1f)
                    if (q <= 0f) continue
                    clipRect(left = i * cw, right = (i + 1) * cw, bottom = h * q) { this@drawWithContent.drawContent() }
                    if (q < 1f) drawRect(style.primary, Offset(i * cw + 1f, h * q - 6f), Size(cw - 2f, 6f), alpha = 0.85f)
                }
            }
        }
    }
}

private const val RAIN_COLUMNS = 14

internal fun Modifier.reportFrame(style: ReportStyle): Modifier = drawBehind {
    val w = size.width
    val h = size.height
    val line = 1.5.dp.toPx()
    when (style.frame) {
        Frame.CUT -> {
            val c = 12.dp.toPx()
            val path = Path().apply {
                moveTo(0f, 0f); lineTo(w - c, 0f); lineTo(w, c); lineTo(w, h); lineTo(c, h); lineTo(0f, h - c); close()
            }
            drawPath(path, style.surface.copy(alpha = 0.72f))
            drawPath(path, style.primary.copy(alpha = 0.75f), style = Stroke(line))
            drawRect(style.secondary, Offset(0f, 0f), Size(c * 2f, line * 2f))
        }
        Frame.LINE -> {
            drawRect(style.surface.copy(alpha = 0.6f))
            drawRect(style.primary.copy(alpha = 0.14f), style = Stroke(line * 5f))
            drawRect(style.primary.copy(alpha = 0.8f), style = Stroke(line))
            val k = 5.dp.toPx()
            listOf(Offset(0f, 0f), Offset(w - k, 0f), Offset(0f, h - k), Offset(w - k, h - k)).forEach { drawRect(style.secondary, it, Size(k, k)) }
        }
        Frame.ROUND -> {
            val r = CornerRadius(18.dp.toPx())
            drawRoundRect(style.surface, cornerRadius = r)
            drawRoundRect(style.primary, cornerRadius = r, style = Stroke(line * 1.6f))
            drawCircle(style.secondary, 4.dp.toPx(), Offset(w - 16.dp.toPx(), 16.dp.toPx()))
        }
        Frame.PLAIN -> drawRect(style.muted, style = Stroke(1.dp.toPx()))
        Frame.BRACKET -> {
            drawRect(style.surface.copy(alpha = 0.5f))
            val k = 14.dp.toPx()
            fun corner(x: Float, y: Float, dx: Float, dy: Float) {
                drawLine(style.primary, Offset(x, y), Offset(x + dx * k, y), line)
                drawLine(style.primary, Offset(x, y), Offset(x, y + dy * k), line)
            }
            corner(0f, 0f, 1f, 1f); corner(w, 0f, -1f, 1f); corner(0f, h, 1f, -1f); corner(w, h, -1f, -1f)
        }
    }
}

/** The theme's motif behind the header; it moves only while [style] animates. */
@Composable
internal fun ReportBackdrop(style: ReportStyle, modifier: Modifier = Modifier) {
    if (style.themeId == ThemeIds.EINK) return
    val t by produceState(0f, style.animate) {
        if (!style.animate) return@produceState
        val start = withFrameNanos { it }
        while (true) withFrameNanos { value = (it - start) / 1e9f }
    }
    Canvas(modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        when (style.themeId) {
            ThemeIds.TRON -> {
                val horizon = h * 0.35f
                for (k in 0..7) {
                    val f = ((k + t * 0.6f) % 8f) / 8f
                    val y = horizon + (h - horizon) * f * f
                    drawLine(style.primary.copy(alpha = 0.10f + 0.25f * f), Offset(0f, y), Offset(w, y), 1.5f)
                }
                for (k in -6..6) drawLine(style.primary.copy(alpha = 0.16f), Offset(w / 2f + k * w / 28f, horizon), Offset(w / 2f + k * w / 5f, h), 1.5f)
            }
            ThemeIds.UMBRELLA -> {
                val c = Offset(w * 0.82f, h * 0.5f)
                for (ring in 1..3) {
                    rotate(t * 12f * (if (ring % 2 == 0) -1 else 1), c) {
                        val r = h * 0.28f * ring
                        val oct = Path().apply {
                            for (i in 0 until 8) {
                                val a = (i * 45f + 22.5f) * PI.toFloat() / 180f
                                val p = Offset(c.x + r * cos(a), c.y + r * sin(a))
                                if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
                            }
                            close()
                        }
                        drawPath(oct, style.primary.copy(alpha = 0.32f - ring * 0.07f), style = Stroke(2f))
                    }
                }
            }
            ThemeIds.HELLO_KITTY -> {
                val step = 26.dp.toPx()
                var y = -step + (t * 8f) % step
                var row = 0
                while (y < h + step) {
                    var x = if (row % 2 == 0) 0f else step / 2f
                    while (x < w + step) {
                        drawCircle(if ((row + (x / step).toInt()) % 3 == 0) style.secondary else style.primary, 3.dp.toPx(), Offset(x, y), alpha = 0.22f)
                        x += step
                    }
                    y += step
                    row++
                }
            }
            ThemeIds.MATRIX -> {
                val cw = 14.dp.toPx()
                val cols = (w / cw).toInt()
                for (x in 0 until cols) {
                    val head = ((t * (0.25f + hash(x, 4) * 0.5f) + hash(x, 9)) % 1.3f) * h
                    for (k in 0 until 7) {
                        drawRect(style.primary, Offset(x * cw, head - k * cw), Size(cw * 0.45f, cw * 0.7f), alpha = (0.42f - k * 0.06f).coerceAtLeast(0f))
                    }
                }
            }
            else -> {
                val step = 22.dp.toPx()
                var x = 0f
                while (x < w) {
                    drawLine(style.grid.copy(alpha = 0.35f), Offset(x, 0f), Offset(x, h), 1f)
                    x += step
                }
                var y = 0f
                while (y < h) {
                    drawLine(style.grid.copy(alpha = 0.35f), Offset(0f, y), Offset(w, y), 1f)
                    y += step
                }
                val sweep = (t * 0.35f % 1f) * h
                drawRect(style.primary.copy(alpha = 0.14f), Offset(0f, sweep), Size(w, 12f))
                if ((t % 2.3f) < 0.07f) drawRect(style.secondary.copy(alpha = 0.3f), Offset(0f, h * hash(t.toInt(), 3)), Size(w, 3f))
            }
        }
    }
}

/** A bar over [from]..[to], both fractions of the width, in the theme's stroke. */
internal fun DrawScope.themedBar(style: ReportStyle, from: Float, to: Float, color: Color = style.primary, h: Float = size.height) {
    val w = size.width
    val a = min(from, to).coerceIn(0f, 1f) * w
    val b = max(from, to).coerceIn(0f, 1f) * w
    when (style.frame) {
        Frame.ROUND -> {
            drawRoundRect(style.grid.copy(alpha = 0.25f), cornerRadius = CornerRadius(h / 2f))
            if (b > a) drawRoundRect(color, Offset(a, 0f), Size(max(b - a, h), h), CornerRadius(h / 2f))
        }
        Frame.PLAIN -> {
            drawRect(style.grid.copy(alpha = 0.5f), Offset(0f, h / 2f - 0.5f), Size(w, 1f))
            if (b > a) drawRect(color, Offset(a, h * 0.2f), Size(b - a, h * 0.6f))
        }
        Frame.LINE -> {
            drawRect(style.grid.copy(alpha = 0.35f), Offset(0f, h * 0.35f), Size(w, h * 0.3f))
            if (b > a) {
                drawRect(color.copy(alpha = 0.25f), Offset(a, 0f), Size(b - a, h))
                drawRect(color, Offset(a, h * 0.3f), Size(b - a, h * 0.4f))
                drawRect(style.secondary, Offset((if (to >= from) b else a) - 1.5f, 0f), Size(3f, h))
            }
        }
        else -> {
            val gap = 2f
            val seg = (w - gap * (SEGMENTS - 1)) / SEGMENTS
            for (i in 0 until SEGMENTS) {
                val x = i * (seg + gap)
                val lit = x + seg / 2f in a..b && b > a
                drawRect(if (lit) color else style.grid.copy(alpha = 0.3f), Offset(x, 0f), Size(seg, h))
            }
        }
    }
}

private const val SEGMENTS = 24

/** A 0..1 or signed bar; [fraction] is where the bar ends, [zero] where it starts. */
@Composable
internal fun Bar(style: ReportStyle, fraction: Float, modifier: Modifier = Modifier, zero: Float = 0f, progress: () -> Float = { 1f }) {
    Canvas(modifier.height(10.dp)) {
        val p = progress()
        themedBar(style, zero, zero + (fraction - zero) * p, if (fraction < zero) style.secondary else style.primary)
        if (zero > 0f) drawRect(style.ink, Offset(size.width * zero - 0.5f, 0f), Size(1f, size.height))
    }
}

/** A line through [pts]; [smooth] eases between them with horizontal tangents. */
internal fun linePath(pts: List<Offset>, smooth: Boolean): Path = Path().apply {
    if (pts.isEmpty()) return@apply
    moveTo(pts[0].x, pts[0].y)
    for (i in 1 until pts.size) {
        val a = pts[i - 1]
        val b = pts[i]
        if (smooth) cubicTo((a.x + b.x) / 2f, a.y, (a.x + b.x) / 2f, b.y, b.x, b.y) else lineTo(b.x, b.y)
    }
}

/** The theme's line: a glow under Tron, a heavier stroke under Hello Kitty, a hairline on E-ink. */
internal fun DrawScope.themedLine(style: ReportStyle, path: Path, width: Float) {
    when (style.frame) {
        Frame.LINE -> {
            drawPath(path, style.primary.copy(alpha = 0.18f), style = Stroke(width * 4f, cap = StrokeCap.Round))
            drawPath(path, style.primary.copy(alpha = 0.35f), style = Stroke(width * 2f, cap = StrokeCap.Round))
            drawPath(path, style.primary, style = Stroke(width, cap = StrokeCap.Round))
        }
        Frame.ROUND -> drawPath(path, style.primary, style = Stroke(width * 1.5f, cap = StrokeCap.Round))
        Frame.PLAIN -> drawPath(path, style.ink, style = Stroke(width * 0.6f))
        else -> drawPath(path, style.primary, style = Stroke(width, cap = StrokeCap.Square))
    }
}

/** Values oldest first, scaled to their own range; the last one is marked. */
@Composable
internal fun Sparkline(style: ReportStyle, values: List<Double>, modifier: Modifier = Modifier, fill: Boolean = false, progress: () -> Float = { 1f }) {
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val lo = values.min()
        val hi = values.max()
        val span = (hi - lo).takeIf { it > 0.0 } ?: 1.0
        val pad = 3.dp.toPx()
        fun at(i: Int) = Offset(
            if (values.size == 1) size.width - pad else pad + (size.width - 2 * pad) * i / (values.size - 1),
            if (hi == lo) size.height / 2f else size.height - pad - (size.height - 2 * pad) * ((values[i] - lo) / span).toFloat(),
        )
        val pts = values.indices.map(::at)
        val path = linePath(pts, style.frame == Frame.ROUND)
        clipRect(right = size.width * progress()) {
            if (fill && style.frame != Frame.PLAIN && pts.size > 1) {
                val area = Path().apply {
                    addPath(path)
                    lineTo(pts.last().x, size.height)
                    lineTo(pts.first().x, size.height)
                    close()
                }
                drawPath(area, style.primary.copy(alpha = 0.16f))
            }
            themedLine(style, path, 1.5.dp.toPx())
            val last = pts.last()
            if (style.frame == Frame.ROUND || style.frame == Frame.PLAIN) {
                drawCircle(style.secondary, 2.5.dp.toPx(), last)
            } else {
                drawRect(style.secondary, Offset(last.x - 2.dp.toPx(), last.y - 2.dp.toPx()), Size(4.dp.toPx(), 4.dp.toPx()))
            }
        }
    }
}

/** A 270° dial over [lo]..[hi]: [value] as the arc, [mark] as a tick across the track. */
@Composable
internal fun Dial(style: ReportStyle, value: Double, mark: Double?, lo: Double, hi: Double, size: Dp, progress: () -> Float) {
    Canvas(Modifier.size(size)) {
        val p = progress()
        val stroke = 9.dp.toPx()
        val inset = stroke / 2f + 6.dp.toPx()
        val box = Size(this.size.width - 2 * inset, this.size.height - 2 * inset)
        val origin = Offset(inset, inset)
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        val r = box.width / 2f
        fun frac(v: Double) = ((v - lo) / (hi - lo)).coerceIn(0.0, 1.0).toFloat()
        fun point(f: Float, radius: Float): Offset {
            val a = (DIAL_START + DIAL_SWEEP * f) * PI.toFloat() / 180f
            return Offset(c.x + radius * cos(a), c.y + radius * sin(a))
        }
        val cap = if (style.frame == Frame.ROUND) StrokeCap.Round else StrokeCap.Butt
        drawArc(style.grid.copy(alpha = 0.4f), DIAL_START, DIAL_SWEEP, false, origin, box, style = Stroke(stroke, cap = cap))
        for (k in 0..10) drawLine(style.muted, point(k / 10f, r + stroke / 2f + 2f), point(k / 10f, r + stroke / 2f + 5.dp.toPx()), 1.5f)
        if (style.frame == Frame.LINE) drawArc(style.primary.copy(alpha = 0.2f), DIAL_START, DIAL_SWEEP * frac(value) * p, false, origin, box, style = Stroke(stroke * 2f))
        drawArc(style.primary, DIAL_START, DIAL_SWEEP * frac(value) * p, false, origin, box, style = Stroke(stroke, cap = cap))
        mark?.let { drawLine(style.secondary, point(frac(it), r - stroke), point(frac(it), r + stroke), 3f) }
    }
}

private const val DIAL_START = 135f
private const val DIAL_SWEEP = 270f

/** A track over [lo]..[hi] with labelled [ticks] and a marker at [value]. */
@Composable
internal fun Gauge(style: ReportStyle, value: Double, lo: Double, hi: Double, ticks: List<Double>, modifier: Modifier = Modifier, progress: () -> Float) {
    val measurer = rememberTextMeasurer(cacheSize = 8)
    val text = TextStyle(color = style.muted, fontSize = 10.sp, fontFamily = LocalPolyphemusFonts.current.mono)
    Canvas(modifier.fillMaxWidth().height(34.dp)) {
        val p = progress()
        val w = size.width
        val bar = 10.dp.toPx()
        fun x(v: Double) = (((v - lo) / (hi - lo)).coerceIn(0.0, 1.0) * w).toFloat()
        themedBar(style, 0f, x(value) / w * p, h = bar)
        ticks.forEach { tk ->
            drawRect(style.ink, Offset(x(tk) - 0.5f, 0f), Size(1f, bar + 3.dp.toPx()))
            label(measurer, trim(tk), text, x(tk), bar + 4.dp.toPx())
        }
        drawRect(style.secondary, Offset(x(value) * p - 1.5f, 0f), Size(3f, bar + 2.dp.toPx()))
    }
}

private fun trim(v: Double): String = if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()

/** [text] centred on [x] with its top at [y], kept inside the canvas. */
internal fun DrawScope.label(measurer: TextMeasurer, text: String, style: TextStyle, x: Float, y: Float) {
    val l = measurer.measure(text, style)
    val left = (x - l.size.width / 2f).coerceIn(0f, max(0f, size.width - l.size.width))
    drawText(l, topLeft = Offset(left, y.coerceIn(0f, max(0f, size.height - l.size.height))))
}

/** One chart point: [x] and [y] in data units, [text] drawn above it. */
internal class ChartPoint(val x: Double, val y: Double, val text: String, val xText: String)

/** A line over [points] on a fixed or fitted y range, drawn left to right by [progress]. */
@Composable
internal fun LineChart(
    style: ReportStyle,
    points: List<ChartPoint>,
    yRange: ClosedFloatingPointRange<Double>?,
    modifier: Modifier = Modifier,
    labelEvery: Int = 1,
    /** Dashed lines at the lowest and highest value. */
    guides: Boolean = false,
    selected: Int? = null,
    /** A touch or drag reports the nearest point's index. */
    onSelect: ((Int) -> Unit)? = null,
    progress: () -> Float = { 1f },
) {
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val mono = LocalPolyphemusFonts.current.mono
    val value = TextStyle(color = style.ink, fontSize = 10.sp, fontFamily = mono)
    val axis = TextStyle(color = style.muted, fontSize = 10.sp, fontFamily = mono)
    val scrub = if (onSelect == null || points.size < 2) {
        Modifier
    } else {
        Modifier.pointerInput(points) {
            val x0 = points.minOf { it.x }
            val x1 = points.maxOf { it.x }
            val edge = CHART_EDGE.toPx()
            fun nearest(x: Float): Int {
                val v = x0 + (x1 - x0) * ((x - edge) / (size.width - 2 * edge)).coerceIn(0f, 1f)
                return points.indices.minBy { kotlin.math.abs(points[it].x - v) }
            }
            awaitEachGesture {
                onSelect(nearest(awaitFirstDown(requireUnconsumed = false).position.x))
                do {
                    val event = awaitPointerEvent()
                    event.changes.firstOrNull()?.let { onSelect(nearest(it.position.x)) }
                } while (event.changes.any { it.pressed })
            }
        }
    }
    Canvas(modifier.fillMaxWidth().then(scrub)) {
        if (points.isEmpty()) return@Canvas
        val p = progress()
        val left = CHART_EDGE.toPx()
        val right = size.width - CHART_EDGE.toPx()
        val top = 18.dp.toPx()
        val bottom = size.height - 16.dp.toPx()
        val x0 = points.minOf { it.x }
        val x1 = points.maxOf { it.x }
        val fit = yRange ?: run {
            val lo = points.minOf { it.y }
            val hi = points.maxOf { it.y }
            val pad = ((hi - lo) * 0.15).takeIf { it > 0.0 } ?: 0.5
            (lo - pad)..(hi + pad)
        }
        fun px(v: Double) = if (x1 == x0) (left + right) / 2f else left + (right - left) * ((v - x0) / (x1 - x0)).toFloat()
        fun py(v: Double) = bottom - (bottom - top) * ((v - fit.start) / (fit.endInclusive - fit.start)).coerceIn(0.0, 1.0).toFloat()
        for (k in 0..2) {
            val y = top + (bottom - top) * k / 2f
            drawLine(style.grid.copy(alpha = 0.5f), Offset(left, y), Offset(right, y), 1f)
        }
        val pts = points.map { Offset(px(it.x), py(it.y)) }
        val line = linePath(pts, style.frame == Frame.ROUND)
        val area = Path().apply {
            addPath(line)
            lineTo(pts.last().x, bottom)
            lineTo(pts.first().x, bottom)
            close()
        }
        if (guides && points.size > 1) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
            listOf(points.minOf { it.y }, points.maxOf { it.y }).distinct().forEach { v ->
                drawLine(style.muted, Offset(left, py(v)), Offset(right, py(v)), 1f, pathEffect = dash)
            }
        }
        clipRect(right = left + (right - left) * p + CHART_EDGE.toPx() * p) {
            if (style.frame != Frame.PLAIN) drawPath(area, style.primary.copy(alpha = 0.14f))
            if (style.frame == Frame.CUT || style.frame == Frame.BRACKET) {
                pts.forEach { o -> drawLine(style.primary.copy(alpha = 0.28f), o, Offset(o.x, bottom), 1.5f) }
            }
            themedLine(style, line, 2.dp.toPx())
            pts.forEachIndexed { i, o ->
                val r = (if (i == selected) 6f else 3.5f).dp.toPx()
                when (style.frame) {
                    Frame.ROUND -> drawCircle(style.secondary, r, o)
                    Frame.PLAIN -> {
                        drawCircle(style.surface, r, o)
                        drawCircle(style.ink, r, o, style = Stroke(1.dp.toPx()))
                    }
                    else -> drawRect(style.secondary, Offset(o.x - r, o.y - r), Size(2 * r, 2 * r))
                }
                val labelled = if (selected != null) i == selected else i % labelEvery == 0 || i == points.lastIndex
                if (labelled) {
                    label(measurer, points[i].text, value, o.x, o.y - 18.dp.toPx())
                    label(measurer, points[i].xText, axis, o.x, bottom + 2.dp.toPx())
                }
            }
        }
        selected?.let { pts.getOrNull(it) }?.let { o -> drawLine(style.secondary, Offset(o.x, top), Offset(o.x, bottom), 1.5f) }
    }
}

private val CHART_EDGE = 14.dp

/** Section progress and glyph tick for one screen's reveal. */
internal class RevealClock(val at: (Int) -> () -> Float, val tick: () -> Int)

/** Runs once per [key]; with animations off every section is complete at once. */
@Composable
internal fun rememberRevealClock(key: Any, style: ReportStyle, sections: Int): RevealClock {
    val clock = remember(key) { Animatable(0f) }
    LaunchedEffect(key, style.animate, sections) {
        val total = revealSeconds(sections)
        if (style.animate) clock.animateTo(total, tween((total * 1000).toInt(), easing = LinearEasing)) else clock.snapTo(total)
    }
    return remember(clock, style.animate) {
        RevealClock({ i -> { if (style.animate) sectionProgress(clock.value, i) else 1f } }, { (clock.value * 18f).toInt() })
    }
}

/** A square thumbnail slot in the theme's frame. */
@Composable
internal fun FramedBox(style: ReportStyle, size: Dp, content: @Composable () -> Unit) {
    Box(
        Modifier.size(size).drawBehind {
            drawRect(style.surface)
        }.drawWithContent {
            drawContent()
            drawRect(style.primary, style = Stroke(1.5.dp.toPx()))
        },
    ) { content() }
}

@Composable
internal fun reportTitleColor(style: ReportStyle): Color = if (style.themeId == ThemeIds.EINK) MaterialTheme.colorScheme.onBackground else style.primary
