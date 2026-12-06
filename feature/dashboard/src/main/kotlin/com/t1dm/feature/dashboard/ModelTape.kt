package com.t1dm.feature.dashboard

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.LocalAnimationsEnabled
import com.t1dm.core.design.LocalT1dmFonts
import com.t1dm.core.design.rememberHapticDetent
import com.t1dm.core.design.rememberT1dmHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal enum class TapeFan { LIVE, LOADING, SHOWN, NONE }

private enum class Press { UP, DRAG, CANCEL }

/** Altimeter-style model tape: drag to preview, tap a name to go to it, long-press to select. */
@Composable
internal fun ModelTape(
    models: List<String>,
    selectedId: String?,
    centeredId: String?,
    fan: TapeFan,
    onCenter: (String) -> Unit,
    onCommit: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (models.isEmpty()) return
    val n = models.size
    val haptics = rememberT1dmHaptics()
    val detent = rememberHapticDetent(HapticEvent.ScrubTick)
    val scope = rememberCoroutineScope()
    val motion = LocalAnimationsEnabled.current
    val startIndex = models.indexOf(centeredId ?: selectedId).coerceAtLeast(0)
    val pos = remember { Animatable(startIndex.toFloat()) }
    var touching by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val currentModels by rememberUpdatedState(models)
    val currentCenter by rememberUpdatedState(onCenter)
    val currentCommit by rememberUpdatedState(onCommit)

    // A list or selection change from outside re-seats the tape unless a finger is on it.
    LaunchedEffect(models, centeredId, selectedId) {
        if (touching || pos.isRunning) return@LaunchedEffect
        val i = models.indexOf(centeredId ?: selectedId).coerceAtLeast(0)
        if (abs(pos.value - i) > 0.01f) pos.snapTo(i.toFloat())
        if (centeredId == null || centeredId !in models) models.getOrNull(i)?.let(onCenter)
    }
    LaunchedEffect(touching) {
        if (touching) expanded = true else { delay(COLLAPSE_AFTER_MS); expanded = false }
    }

    fun publish(index: Int) {
        val id = currentModels.getOrNull(index) ?: return
        detent.at(index)
        currentCenter(id)
    }

    fun settleTo(target: Int) {
        val t = target.coerceIn(0, currentModels.lastIndex)
        scope.launch {
            if (motion) pos.animateTo(t.toFloat(), spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow))
            else pos.snapTo(t.toFloat())
            publish(t)
            touching = false
        }
    }

    val width by animateDpAsState(
        if (expanded) EXPANDED_WIDTH else COLLAPSED_WIDTH,
        animationSpec = tween(if (motion) 180 else 0),
        label = "tapeWidth",
    )
    val pulse by rememberInfiniteTransition(label = "tapePulse").animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(520), RepeatMode.Reverse),
        label = "tapePulseAlpha",
    )
    val cs = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val mono = LocalT1dmFonts.current.mono
    val description = stringResource(R.string.dashboard_model_tape)

    Canvas(
        modifier
            .fillMaxHeight(0.5f)
            .width(width)
            .semantics { contentDescription = description }
            .pointerInput(n) {
                val spacing = ITEM_SPACING.toPx()
                val slop = viewConfiguration.touchSlop
                val longPressMs = viewConfiguration.longPressTimeoutMillis
                // One loop owns the whole touch, so [touching] cannot drop while a finger is down.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val openAtPress = expanded
                    touching = true
                    var cur = pos.value
                    scope.launch { pos.stop() }
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    fun move(dy: Float) {
                        cur = (cur - dy / spacing).coerceIn(-OVERSCROLL, n - 1 + OVERSCROLL)
                        val at = cur
                        scope.launch { pos.snapTo(at) }
                        publish(at.roundToInt().coerceIn(0, n - 1))
                    }
                    var travel = 0f
                    val press = withTimeoutOrNull(longPressMs) {
                        var result: Press? = null
                        while (result == null) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            result = when {
                                c == null -> Press.CANCEL
                                c.changedToUp() -> Press.UP
                                else -> {
                                    tracker.addPosition(c.uptimeMillis, c.position)
                                    travel += c.positionChange().y
                                    c.consume()
                                    if (abs(travel) > slop) Press.DRAG else null
                                }
                            }
                        }
                        result
                    }
                    when (press) {
                        null -> {
                            currentModels.getOrNull(cur.roundToInt().coerceIn(0, n - 1))?.let { id ->
                                haptics.perform(HapticEvent.Commit)
                                currentCommit(id)
                            }
                            do {
                                val e = awaitPointerEvent()
                                e.changes.forEach { it.consume() }
                            } while (e.changes.any { it.pressed })
                            touching = false
                        }
                        Press.UP ->
                            // A tap on the folded strip only unfolds it.
                            if (openAtPress) settleTo((cur + (down.position.y - size.height / 2f) / spacing).roundToInt())
                            else touching = false
                        Press.CANCEL -> settleTo(cur.roundToInt())
                        Press.DRAG -> {
                            move(travel - slop * kotlin.math.sign(travel))
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                if (c == null || c.changedToUp()) break
                                tracker.addPosition(c.uptimeMillis, c.position)
                                move(c.positionChange().y)
                                c.consume()
                            }
                            val fling = -tracker.calculateVelocity().y / spacing * FLING_SECONDS
                            settleTo((cur + fling).roundToInt())
                        }
                    }
                }
            },
    ) {
        val spacing = ITEM_SPACING.toPx()
        val cy = size.height / 2f
        val wide = width > COLLAPSED_WIDTH + 8.dp
        drawRoundRect(
            color = cs.surface.copy(alpha = if (wide) 0.86f else 0.55f),
            cornerRadius = CornerRadius(6.dp.toPx()),
        )
        clipRect {
            drawTicks(pos.value, n, spacing, cy, cs.onSurface)
            if (wide) {
                drawNames(
                    measurer, models, pos.value, spacing, cy, selectedId,
                    TextStyle(fontFamily = mono, fontSize = 11.sp, color = cs.onSurface),
                    cs.primary,
                )
            }
        }
        drawFades(cs.surface)
        val boxColor = when (fan) {
            TapeFan.NONE -> cs.outline
            TapeFan.LOADING -> cs.primary.copy(alpha = pulse)
            else -> cs.primary
        }
        drawReadout(
            measurer,
            models.getOrNull(pos.value.roundToInt().coerceIn(0, n - 1)).orEmpty(),
            selectedId,
            cy,
            wide,
            boxColor,
            TextStyle(
                fontFamily = mono,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (fan == TapeFan.NONE) cs.onSurface.copy(alpha = 0.45f) else cs.onSurface,
            ),
            cs.surface,
        )
    }
}

private fun DrawScope.drawTicks(pos: Float, n: Int, spacing: Float, cy: Float, ink: Color) {
    val x = size.width
    val visible = cy / spacing + 1f
    val first = floor((pos - visible) * MINOR_PER_ITEM).toInt()
    val last = ceil((pos + visible) * MINOR_PER_ITEM).toInt()
    for (k in first..last) {
        val v = k.toFloat() / MINOR_PER_ITEM
        if (v < 0f || v > n - 1) continue
        val y = cy + (v - pos) * spacing
        val major = k % MINOR_PER_ITEM == 0
        val len = (if (major) 12.dp else 6.dp).toPx()
        drawLine(
            ink.copy(alpha = if (major) 0.9f else 0.4f),
            Offset(x - len, y),
            Offset(x, y),
            strokeWidth = (if (major) 2.dp else 1.dp).toPx(),
        )
    }
    drawLine(ink.copy(alpha = 0.25f), Offset(x - 1.dp.toPx(), 0f), Offset(x - 1.dp.toPx(), size.height), 1.dp.toPx())
}

private fun DrawScope.drawNames(
    measurer: TextMeasurer,
    models: List<String>,
    pos: Float,
    spacing: Float,
    cy: Float,
    selectedId: String?,
    style: TextStyle,
    accent: Color,
) {
    val maxW = (size.width - 18.dp.toPx()).toInt().coerceAtLeast(1)
    val visible = (cy / spacing).toInt() + 2
    val c = pos.roundToInt()
    for (i in (c - visible)..(c + visible)) {
        val id = models.getOrNull(i) ?: continue
        val y = cy + (i - pos) * spacing
        val fade = (1f - abs(y - cy) / cy).coerceIn(0f, 1f)
        val color = (if (id == selectedId) accent else style.color).copy(alpha = 0.25f + 0.65f * fade)
        val layout = measurer.measure(
            id,
            style.copy(color = color),
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            constraints = Constraints(maxWidth = maxW),
        )
        drawText(layout, topLeft = Offset(size.width - 16.dp.toPx() - layout.size.width, y - layout.size.height / 2f))
    }
}

private fun DrawScope.drawFades(surface: Color) {
    val h = size.height * 0.22f
    drawRect(Brush.verticalGradient(listOf(surface, Color.Transparent), 0f, h), size = Size(size.width, h))
    drawRect(
        Brush.verticalGradient(listOf(Color.Transparent, surface), size.height - h, size.height),
        topLeft = Offset(0f, size.height - h),
        size = Size(size.width, h),
    )
}

private fun DrawScope.drawReadout(
    measurer: TextMeasurer,
    id: String,
    selectedId: String?,
    cy: Float,
    wide: Boolean,
    border: Color,
    style: TextStyle,
    fill: Color,
) {
    val h = 26.dp.toPx()
    val notch = 8.dp.toPx()
    val right = size.width
    val left = 2.dp.toPx()
    // The pointer: a box with a chevron biting into the tape on its right edge.
    val box = Path().apply {
        moveTo(left, cy - h / 2f)
        lineTo(right - notch, cy - h / 2f)
        lineTo(right, cy)
        lineTo(right - notch, cy + h / 2f)
        lineTo(left, cy + h / 2f)
        close()
    }
    drawPath(box, fill)
    drawPath(box, border, style = Stroke(width = 2.dp.toPx()))
    if (!wide) return
    val dot = if (id == selectedId) 10.dp.toPx() else 0f
    if (dot > 0f) drawCircle(border, radius = 3.dp.toPx(), center = Offset(left + 8.dp.toPx(), cy))
    val maxW = (right - notch - left - 8.dp.toPx() - dot).toInt().coerceAtLeast(1)
    val layout = measurer.measure(
        id, style, overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = maxW),
    )
    drawText(layout, topLeft = Offset(left + 5.dp.toPx() + dot, cy - layout.size.height / 2f))
}

private val ITEM_SPACING = 40.dp
private val COLLAPSED_WIDTH = 22.dp
private val EXPANDED_WIDTH = 124.dp
private const val MINOR_PER_ITEM = 4
private const val OVERSCROLL = 0.35f
private const val FLING_SECONDS = 0.18f
private const val COLLAPSE_AFTER_MS = 2_500L
