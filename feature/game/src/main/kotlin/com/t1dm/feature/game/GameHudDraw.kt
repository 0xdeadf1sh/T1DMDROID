package com.t1dm.feature.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import kotlin.math.PI
import kotlin.math.sin

private const val TAU = (2.0 * PI).toFloat()

/** Gem half-height in world metres, railed in dp so it reads at the chart's own span too. */
private const val GEM_R_M = 3.5f
private const val GEM_MIN_DP = 4f
private const val GEM_MAX_DP = 9f

/** Bob: metres of travel and its rate; each gem's phase comes off its own x. */
private const val GEM_BOB_M = 0.9f
private const val GEM_BOB_HZ = 0.8f

/** Seconds a taken gem's burst stays up. */
private const val GEM_POP_S = 0.35f

/** Digits laid out once; a number is drawn from them, so a changing score allocates nothing. */
internal class DigitStrip(measurer: TextMeasurer, style: TextStyle) {
    private val glyphs = Array(10) { measurer.measure(('0' + it).toString(), style) }
    private val plus = measurer.measure("+", style)
    private val slash = measurer.measure("/", style)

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

    fun DrawScope.drawSlash(right: Float, top: Float, color: Color, alpha: Float): Float {
        val x = right - slash.size.width
        drawText(slash, color, Offset(x, top), alpha)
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

/** A cut stone, lit from the upper right like everything else in the scene. [path] is scratch. */
internal fun DrawScope.drawGem(skin: GameSkin, path: Path, cx: Float, cy: Float, r: Float, alpha: Float = 1f) {
    val w = r * 0.78f
    val girdle = cy - r * 0.28f
    path.rewind()
    path.moveTo(cx, cy - r)
    path.lineTo(cx + w, girdle)
    path.lineTo(cx, cy + r)
    path.lineTo(cx - w, girdle)
    path.close()
    drawPath(path, skin.gem, alpha = alpha)
    path.rewind()
    path.moveTo(cx, cy - r)
    path.lineTo(cx - w, girdle)
    path.lineTo(cx, cy + r)
    path.close()
    drawPath(path, skin.gemDeep, alpha = alpha)
    path.rewind()
    path.moveTo(cx, cy - r)
    path.lineTo(cx + w, girdle)
    path.lineTo(cx + w * 0.3f, girdle)
    path.close()
    drawPath(path, skin.gemLight, alpha = alpha)
    path.rewind()
    path.moveTo(cx, cy - r)
    path.lineTo(cx + w, girdle)
    path.lineTo(cx, cy + r)
    path.lineTo(cx - w, girdle)
    path.close()
    drawPath(path, skin.bodyEdge, alpha = alpha * 0.7f, style = Stroke(width = (r * 0.12f).coerceAtLeast(1f)))
}

/** Culled to the camera with one binary search; taken gems burst for [GEM_POP_S] then are gone. */
internal fun DrawScope.drawPickups(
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
    val r = (GEM_R_M * pxX).coerceIn(GEM_MIN_DP * dpPx, GEM_MAX_DP * dpPx)
    val right = camLeft + camWidth + GEM_R_M
    var i = field.firstFrom(camLeft - GEM_R_M)
    while (i < field.size && field.xs[i] <= right) {
        val x = (field.xs[i] - camLeft) * pxX
        val taken = field.takenAtS[i]
        if (taken.isNaN()) {
            val bob = sin(TAU * (simS * GEM_BOB_HZ + field.xs[i] * 0.013f)) * GEM_BOB_M
            drawGem(skin, path, x, floorPx - (field.ys[i] + bob) * pxY, r)
        } else {
            val k = (simS - taken) / GEM_POP_S
            if (k in 0f..1f) {
                val y = floorPx - field.ys[i] * pxY - r * 2.2f * k
                drawGem(skin, path, x, y, r * (1f + 0.5f * k), alpha = 1f - k)
                drawCircle(
                    skin.gemLight, r * (1f + 2.4f * k), Offset(x, y),
                    alpha = (1f - k) * 0.8f, style = Stroke(width = r * 0.22f * (1f - k) + 1f),
                )
            }
        }
        i++
    }
}

/** Score, right-aligned at the plot's top corner, with the gems taken beside it. */
internal fun DrawScope.drawScoreHud(
    f: CarFrame,
    digits: DigitStrip,
    skin: GameSkin,
    path: Path,
    right: Float,
    top: Float,
    ink: Color,
    dpPx: Float,
) = with(digits) {
    var x = drawNumber(f.score, right, top, ink)
    if (f.gemTotal > 0) {
        x -= 14f * dpPx
        x = drawNumber(f.gemTotal, x, top, ink, alpha = 0.6f)
        x = drawSlash(x, top, ink, alpha = 0.6f)
        x = drawNumber(f.gems, x, top, ink)
        val r = height * 0.30f
        drawGem(skin, path, x - r - 3f * dpPx, top + height * 0.52f, r)
    }
}
