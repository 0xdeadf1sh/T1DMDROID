package com.t1dm.feature.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import com.t1dm.ui.game.GameTrack
import com.t1dm.ui.game.appendGroundFill
import kotlin.math.abs
import kotlin.math.sin

/** Hours over which the sky turns, centred on sunrise and sunset. */
private const val DAWN_H = 6f
private const val DUSK_H = 18f
private const val TURN_H = 1.2f

/** How far up the plot the low-sun glow reaches, and its strength at the horizon. */
private const val GLOW_REACH = 0.62f
private const val GLOW_ALPHA = 0.55f

/** Dp of ridge scrolled per world metre the camera moves: the far range, then the near one. */
private const val FAR_SCROLL = 0.05f
private const val NEAR_SCROLL = 0.14f

/** Ridge baselines as shares of the plot's height from its top, and their relief in dp. */
private const val FAR_BASE = 0.50f
private const val NEAR_BASE = 0.66f
private const val FAR_RELIEF_DP = 34f
private const val NEAR_RELIEF_DP = 26f

/** Dp between ridge samples. */
private const val RIDGE_STEP_DP = 10f

/** Turf thickness, and the depth each soil stratum starts at, in dp. */
private const val TURF_DP = 5f
private const val STRATUM_1_DP = 16f
private const val STRATUM_2_DP = 44f
private const val STRATUM_3_DP = 96f

/** Past the plot's bottom, so a stratum shifted down still closes off-screen. */
private const val FILL_SLACK_DP = 140f

/** 0 at night, 1 by day, eased across [TURN_H] either side of sunrise and sunset. */
internal fun dayness(hour: Float): Float {
    if (!hour.isFinite()) return 1f
    val up = ((hour - (DAWN_H - TURN_H)) / (2f * TURN_H)).coerceIn(0f, 1f)
    val down = (((DUSK_H + TURN_H) - hour) / (2f * TURN_H)).coerceIn(0f, 1f)
    val k = minOf(up, down)
    return k * k * (3f - 2f * k)
}

/** 1 at sunrise and sunset, 0 an hour and a half either side. */
internal fun twilight(hour: Float): Float {
    if (!hour.isFinite()) return 0f
    val d = minOf(abs(hour - DAWN_H), abs(hour - DUSK_H))
    return (1f - d / (TURN_H * 1.25f)).coerceIn(0f, 1f)
}

/** Scratch paths, strokes and the sky's brushes; rebuilt only when the plot's height changes. */
class SceneArt(val dpPx: Float) {
    val ridge = Path()
    val fill = Path()
    val turfStroke = Stroke(width = TURF_DP * dpPx, cap = StrokeCap.Butt, join = StrokeJoin.Round)

    private var top = Float.NaN
    private var bottom = Float.NaN
    private var skinFor: GameSkin? = null
    var night: Brush? = null
        private set
    var day: Brush? = null
        private set
    var glow: Brush? = null
        private set

    fun ensure(skin: GameSkin, plotTop: Float, plotBottom: Float) {
        if (plotTop == top && plotBottom == bottom && skin === skinFor) return
        top = plotTop
        bottom = plotBottom
        skinFor = skin
        night = Brush.verticalGradient(listOf(skin.skyNightTop, skin.skyNightLow), plotTop, plotBottom)
        day = Brush.verticalGradient(listOf(skin.skyDayTop, skin.skyDayLow), plotTop, plotBottom)
        val h = plotBottom - plotTop
        glow = Brush.verticalGradient(
            listOf(Color.Transparent, skin.skyGlow.copy(alpha = GLOW_ALPHA)),
            plotBottom - h * GLOW_REACH,
            plotBottom,
        )
    }
}

/** Sky, then two ranges of hills; all of it behind the ground and none of it world-anchored. */
internal fun DrawScope.drawBackdrop(
    art: SceneArt,
    skin: GameSkin,
    camLeft: Float,
    plotW: Float,
    plotTop: Float,
    plotBottom: Float,
    hour: Float,
) {
    art.ensure(skin, plotTop, plotBottom)
    val plotH = (plotBottom - plotTop).coerceAtLeast(1f)
    val topLeft = Offset(0f, plotTop)
    val box = Size(plotW, plotH)
    val day = dayness(hour)
    art.night?.let { drawRect(it, topLeft, box) }
    if (day > 0f) art.day?.let { drawRect(it, topLeft, box, alpha = day) }
    val low = twilight(hour)
    if (low > 0f) art.glow?.let { drawRect(it, topLeft, box, alpha = low) }

    drawRidge(
        art, lerp(skin.hillFarNight, skin.hillFarDay, day), camLeft * FAR_SCROLL, 0.0061f, 1.7f,
        plotW, plotTop + plotH * FAR_BASE, FAR_RELIEF_DP * art.dpPx, plotBottom,
    )
    drawRidge(
        art, lerp(skin.hillNearNight, skin.hillNearDay, day), camLeft * NEAR_SCROLL, 0.0093f, 4.1f,
        plotW, plotTop + plotH * NEAR_BASE, NEAR_RELIEF_DP * art.dpPx, plotBottom,
    )
}

/** Three sines of unrelated period: no table, no seam, the same range every time it scrolls by. */
private fun DrawScope.drawRidge(
    art: SceneArt,
    color: Color,
    scrollDp: Float,
    freq: Float,
    phase: Float,
    plotW: Float,
    baseY: Float,
    relief: Float,
    plotBottom: Float,
) {
    val step = RIDGE_STEP_DP * art.dpPx
    val p = art.ridge
    p.rewind()
    p.moveTo(0f, plotBottom)
    var x = 0f
    while (true) {
        val u = x / art.dpPx + scrollDp
        val h = 0.58f * sin(u * freq + phase) + 0.30f * sin(u * freq * 2.31f + phase * 1.9f) +
            0.12f * sin(u * freq * 5.17f + phase * 0.7f)
        p.lineTo(x, baseY - relief * h)
        if (x >= plotW) break
        x = (x + step).coerceAtMost(plotW)
    }
    p.lineTo(plotW, plotBottom)
    p.close()
    drawPath(p, color)
}

/** Soil under the trace in three strata that follow its shape. Call before the buried props. */
internal fun DrawScope.drawSoil(
    art: SceneArt,
    skin: GameSkin,
    track: GameTrack,
    camLeft: Float,
    camWidth: Float,
    pxX: Float,
    pxY: Float,
    floorPx: Float,
    plotBottom: Float,
) {
    val dp = art.dpPx
    track.appendGroundFill(art.fill, camLeft, camWidth, pxX, floorPx, pxY, plotBottom + FILL_SLACK_DP * dp)
    drawPath(art.fill, skin.soil)
    translate(top = STRATUM_1_DP * dp) { drawPath(art.fill, skin.soilMid) }
    translate(top = STRATUM_2_DP * dp) { drawPath(art.fill, skin.soilDeep) }
    translate(top = STRATUM_3_DP * dp) { drawPath(art.fill, skin.bedrock) }
}

/** The grass: the ground line's own path, stroked wide and sunk so the trace stays its top edge. */
internal fun DrawScope.drawTurf(art: SceneArt, skin: GameSkin, groundLine: Path) {
    translate(top = TURF_DP * art.dpPx * 0.5f) { drawPath(groundLine, skin.turf, style = art.turfStroke) }
}
