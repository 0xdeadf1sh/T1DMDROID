package com.polyphemus.feature.game

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import kotlin.math.PI
import kotlin.math.sin

private const val TAU = (2.0 * PI).toFloat()

/** Canister half-height in world metres, railed in dp so it reads at the chart's own span too. */
private const val CAN_R_M = 3.5f
private const val CAN_MIN_DP = 5f
private const val CAN_MAX_DP = 10f

/** Bob: metres of travel and its rate; each canister's phase comes off its own x. */
private const val CAN_BOB_M = 0.9f
private const val CAN_BOB_HZ = 0.8f

/** Seconds a taken canister's burst stays up. */
private const val CAN_POP_S = 0.35f

/** Digits laid out once; a number is drawn from them, so a changing score allocates nothing. */
internal class DigitStrip(measurer: TextMeasurer, style: TextStyle) {
    private val glyphs = Array(10) { measurer.measure(('0' + it).toString(), style) }
    private val plus = measurer.measure("+", style)

    /** One cell for every digit, so a counting number does not shiver. */
    val cell: Float = glyphs.maxOf { it.size.width }.toFloat()
    val height: Float = glyphs[0].size.height.toFloat()

    fun widthOf(value: Int): Float = digitsOf(value) * cell

    /** Right-aligned at [right]; returns the left edge it reached. */
    fun DrawScope.drawNumber(value: Int, right: Float, top: Float, color: Color, alpha: Float = 1f): Float {
        var v = if (value < 0) 0 else value
        var x = right
        do {
            val g = glyphs[v % 10]
            x -= cell
            drawText(g, color, Offset(x + (cell - g.size.width) * 0.5f, top), alpha)
            v /= 10
        } while (v > 0)
        return x
    }

    fun DrawScope.drawPlus(right: Float, top: Float, color: Color, alpha: Float): Float {
        val x = right - plus.size.width
        drawText(plus, color, Offset(x, top), alpha)
        return x
    }

    private fun digitsOf(value: Int): Int {
        var v = if (value < 0) 0 else value
        var n = 1
        while (v >= 10) {
            v /= 10
            n++
        }
        return n
    }
}

/** A nitro bottle, [r] its half-height, in its own glow. [path] is scratch for the flame. */
internal fun DrawScope.drawCanister(skin: GameSkin, path: Path, cx: Float, cy: Float, r: Float, alpha: Float = 1f) {
    drawCircle(skin.nitro, r * 1.8f, Offset(cx, cy), alpha = alpha * 0.12f)
    val w = r * 0.62f
    val top = cy - r * 0.72f
    drawRoundRect(
        skin.nitroDeep, Offset(cx - w, top), Size(2f * w, r * 1.72f),
        CornerRadius(w * 0.6f), alpha = alpha,
    )
    drawRoundRect(
        skin.nitro, Offset(cx - w, top), Size(w * 1.35f, r * 1.72f),
        CornerRadius(w * 0.6f), alpha = alpha,
    )
    drawRect(skin.nitroLight, Offset(cx - w * 0.62f, top + r * 0.25f), Size(w * 0.22f, r * 1.1f), alpha = alpha * 0.8f)
    drawRoundRect(
        skin.padFrame, Offset(cx - w * 0.38f, cy - r), Size(w * 0.76f, r * 0.32f),
        CornerRadius(w * 0.15f), alpha = alpha,
    )
    // The label: a flame on the bottle's face.
    path.rewind()
    path.moveTo(cx, cy - r * 0.32f)
    path.quadraticTo(cx + w * 0.55f, cy + r * 0.08f, cx + w * 0.22f, cy + r * 0.48f)
    path.quadraticTo(cx, cy + r * 0.62f, cx - w * 0.22f, cy + r * 0.48f)
    path.quadraticTo(cx - w * 0.55f, cy + r * 0.08f, cx, cy - r * 0.32f)
    path.close()
    drawPath(path, skin.flame, alpha = alpha)
}

/** Culled to the camera with one binary search; a taken canister bursts for [CAN_POP_S]. */
internal fun DrawScope.drawCanisters(
    field: PickupField,
    skin: GameSkin,
    path: Path,
    camLeft: Float,
    camWidth: Float,
    pxX: Float,
    pxY: Float,
    floorPx: Float,
    simS: Float,
    dpPx: Float,
) {
    if (field.size == 0 || camWidth <= 0f) return
    val r = (CAN_R_M * pxX).coerceIn(CAN_MIN_DP * dpPx, CAN_MAX_DP * dpPx)
    val right = camLeft + camWidth + CAN_R_M
    var i = field.firstFrom(camLeft - CAN_R_M)
    while (i < field.size && field.xs[i] <= right) {
        val x = (field.xs[i] - camLeft) * pxX
        val taken = field.takenAtS[i]
        if (taken.isNaN()) {
            val bob = sin(TAU * (simS * CAN_BOB_HZ + field.xs[i] * 0.013f)) * CAN_BOB_M
            drawCanister(skin, path, x, floorPx - (field.ys[i] + bob) * pxY, r)
        } else {
            val k = (simS - taken) / CAN_POP_S
            if (k in 0f..1f) {
                val y = floorPx - field.ys[i] * pxY - r * 2.2f * k
                drawCanister(skin, path, x, y, r * (1f + 0.5f * k), alpha = 1f - k)
                drawCircle(
                    skin.nitroLight, r * (1f + 2.4f * k), Offset(x, y),
                    alpha = (1f - k) * 0.8f, style = Stroke(width = r * 0.22f * (1f - k) + 1f),
                )
            }
        }
        i++
    }
}

/** Score, centred at the plot's top. */
internal fun DrawScope.drawScoreHud(
    f: CarFrame,
    digits: DigitStrip,
    centreX: Float,
    top: Float,
    ink: Color,
) = with(digits) {
    drawNumber(f.score, centreX + widthOf(f.score) * 0.5f, top, ink)
}

/** The excursion ahead, as a pulsing pill under the score; [low]/[high] laid out once. */
internal fun DrawScope.drawAlertBanner(
    f: CarFrame,
    skin: GameSkin,
    low: TextLayoutResult,
    high: TextLayoutResult,
    centreX: Float,
    top: Float,
    dpPx: Float,
) {
    if (f.alert == 0) return
    val text = if (f.alert == 1) low else high
    val fill = if (f.alert == 1) skin.signLow else skin.signHigh
    val pulse = 0.78f + 0.22f * sin(f.fxS * 7f)
    val padX = 10f * dpPx
    val padY = 3f * dpPx
    val arrow = text.size.height * 0.5f
    val w = text.size.width + padX * 2f + arrow + 4f * dpPx
    val h = text.size.height + padY * 2f
    val left = centreX - w * 0.5f
    drawRoundRect(fill, Offset(left, top), Size(w, h), CornerRadius(h * 0.5f), alpha = pulse)
    // An arrow the way the trace is headed: down into a low, up into a high.
    val ax = left + padX + arrow * 0.5f
    val ay = top + h * 0.5f
    val dir = if (f.alert == 1) 1f else -1f
    val s = arrow * 0.5f
    drawLine(skin.signText, Offset(ax, ay - s * dir), Offset(ax, ay + s * dir), 2f * dpPx)
    drawLine(skin.signText, Offset(ax - s * 0.7f, ay + s * 0.2f * dir), Offset(ax, ay + s * dir), 2f * dpPx)
    drawLine(skin.signText, Offset(ax + s * 0.7f, ay + s * 0.2f * dir), Offset(ax, ay + s * dir), 2f * dpPx)
    drawText(text, skin.signText, Offset(left + padX + arrow + 4f * dpPx, top + padY))
}
