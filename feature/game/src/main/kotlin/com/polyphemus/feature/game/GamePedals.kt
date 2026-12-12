package com.polyphemus.feature.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput

/** Hold-to-press: true on the first finger down, false once every finger is up. */
private fun Modifier.held(onPressed: (Boolean) -> Unit, set: (Boolean) -> Unit): Modifier =
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            set(true)
            onPressed(true)
            do {
                val event = awaitPointerEvent()
            } while (event.changes.any { it.pressed })
            set(false)
            onPressed(false)
        }
    }

/** pressed reads only in the draw lambda: a press invalidates this zone's draw, not composition. */
@Composable
internal fun PedalZone(
    skin: GameSkin,
    modifier: Modifier,
    brake: Boolean,
    onPressed: (Boolean) -> Unit,
) {
    DisposableEffect(Unit) { onDispose { onPressed(false) } }
    var pressed by remember { mutableStateOf(false) }
    Canvas(modifier.held(onPressed) { pressed = it }) { drawPedal(skin, brake, pressed) }
}

/** A floor pedal on its sole: the brake broad and square, the throttle tall and narrow. */
private fun DrawScope.drawPedal(skin: GameSkin, brake: Boolean, pressed: Boolean) {
    val s = size.minDimension
    val c = Offset(size.width * 0.5f, size.height * 0.5f)
    drawRoundRect(
        skin.pedalSole, Offset(c.x - s * 0.5f, c.y - s * 0.5f), Size(s, s), CornerRadius(s * 0.2f),
    )
    val w = s * (if (brake) 0.74f else 0.46f)
    val h = s * (if (brake) 0.56f else 0.80f)
    // Pressed sinks the plate and shrinks it a touch: it moves away under the foot.
    val k = if (pressed) 0.93f else 1f
    val pw = w * k
    val ph = h * k
    val drop = if (pressed) s * 0.015f else s * 0.045f
    val left = c.x - pw * 0.5f
    val top = c.y - ph * 0.5f + (if (pressed) s * 0.03f else 0f)
    val corner = CornerRadius(s * 0.08f)
    drawRoundRect(skin.pedalPlateDeep, Offset(left, top + drop), Size(pw, ph), corner)
    drawRoundRect(skin.pedalPlate, Offset(left, top), Size(pw, ph), corner)
    val grooves = if (brake) 4 else 6
    val gh = ph * 0.055f
    val inset = pw * 0.14f
    for (i in 0 until grooves) {
        val y = top + ph * (i + 1f) / (grooves + 1f) - gh * 0.5f
        drawRoundRect(
            skin.pedalGroove, Offset(left + inset, y), Size(pw - inset * 2f, gh), CornerRadius(gh * 0.5f),
        )
    }
    if (pressed) {
        drawRoundRect(
            skin.pedalLit, Offset(left, top), Size(pw, ph), corner,
            style = Stroke(width = s * 0.035f),
        )
        drawRoundRect(skin.pedalLit, Offset(left, top), Size(pw, ph), corner, alpha = 0.18f)
    }
}

/** The nitro button: the tank as a ring around a bottle; dim while empty. */
@Composable
internal fun NitroButton(
    skin: GameSkin,
    bus: GameFrameBus,
    modifier: Modifier,
    onPressed: (Boolean) -> Unit,
) {
    DisposableEffect(Unit) { onDispose { onPressed(false) } }
    var pressed by remember { mutableStateOf(false) }
    val path = remember { Path() }
    Canvas(modifier.held(onPressed) { pressed = it }) {
        // Draw-phase read: the ring follows the tank without recomposing.
        if (bus.tick == 0L) return@Canvas
        val f = bus.published
        val s = size.minDimension
        val c = Offset(size.width * 0.5f, size.height * 0.5f)
        val r = s * 0.5f
        val full = f.nitro > 0f
        drawCircle(skin.pedalSole, r, c)
        val ring = r * 0.12f
        val box = Size((r - ring) * 2f, (r - ring) * 2f)
        val at = Offset(c.x - r + ring, c.y - r + ring)
        drawArc(skin.pedalGroove, -90f, 360f, false, at, box, style = Stroke(ring))
        if (full) {
            drawArc(
                skin.nitro, -90f, 360f * f.nitro.coerceIn(0f, 1f), false, at, box,
                style = Stroke(ring, cap = StrokeCap.Round),
            )
        }
        val burning = f.boosting || (pressed && full)
        if (burning) drawCircle(skin.flame, r * 0.62f, c, alpha = 0.28f)
        drawCanister(skin, path, c.x, c.y + (if (pressed) s * 0.02f else 0f), r * 0.42f, alpha = if (full) 1f else 0.4f)
    }
}
