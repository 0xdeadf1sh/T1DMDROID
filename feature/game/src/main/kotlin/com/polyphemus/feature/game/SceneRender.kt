package com.polyphemus.feature.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import com.polyphemus.ui.game.GameTrack
import com.polyphemus.ui.game.appendGroundFill
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin

/** Hours the sun is up; the moon takes the same arc through the other twelve. */
private const val SUNRISE_H = 6f
private const val SUNSET_H = 18f

/** Flat bands the sky is laid in: at ~10 px each a step is under two levels, so none shows. */
private const val SKY_BANDS = 64

/** Where the middle sky colour sits, as a share of the plot's height from its top. */
private const val SKY_MID_AT = 0.55f

private const val STAR_COUNT = 40
private const val TAU = (2.0 * PI).toFloat()

/** Disc radius in dp, and the rings of its halo: each wider and fainter than the last. */
private const val SUN_R_DP = 22f
private const val SUN_R_MAX = 0.07f

/** The arc, as shares of the plot's height: its ends clear the far ridge's highest peak. */
private const val SUN_LOW = 0.25f
private const val SUN_ARC = 0.16f
private const val HALO_RINGS = 5
private const val HALO_STEP = 0.55f
private const val HALO_ALPHA = 0.07f

/** Phase past rise or set a body takes to sink out (~50 min), and its drop per unit phase. */
private const val BODY_FADE = 0.07f
private const val BODY_SINK = 3.9f

/** Ridges far to near: dp scrolled per world metre, then baseline and relief as plot shares. */
private val RIDGE_SCROLL = floatArrayOf(0.015f, 0.04f, 0.08f, 0.14f)
private val RIDGE_BASE = floatArrayOf(0.44f, 0.54f, 0.64f, 0.74f)
private val RIDGE_RELIEF = floatArrayOf(0.11f, 0.09f, 0.07f, 0.055f)
private val RIDGE_FREQ = floatArrayOf(0.0105f, 0.0088f, 0.0081f, 0.0097f)
private val RIDGE_PHASE = floatArrayOf(1.7f, 4.1f, 0.6f, 2.9f)

/** How much of a ridge is peaks rather than swells: the far ranges are mountains. */
private val RIDGE_JAG = floatArrayOf(0.85f, 0.55f, 0.2f, 0f)

/** Dp between ridge samples. */
private const val RIDGE_STEP_DP = 8f

/** Dp under the trace the ground's deeper tone starts at. */
private const val DEEP_DP = 54f

/** Past the plot's bottom, so the shifted fill still closes off-screen. */
private const val FILL_SLACK_DP = 100f

/** Scratch paths; one per panel. */
class SceneArt(val dpPx: Float) {
    val ridge = Path()
    val fill = Path()
}

/** Sky, sun or moon, stars, then four ranges of hills; none of it world-anchored. */
internal fun DrawScope.drawBackdrop(
    art: SceneArt,
    skin: GameSkin,
    camLeft: Float,
    plotW: Float,
    plotTop: Float,
    plotBottom: Float,
    hour: Float,
    tS: Float,
) {
    val plotH = (plotBottom - plotTop).coerceAtLeast(1f)
    val band = plotH / SKY_BANDS
    for (i in 0 until SKY_BANDS) {
        val v = (i + 0.5f) / SKY_BANDS
        val c = if (v < SKY_MID_AT) {
            mix(skin.skyTop, skin.skyMid, v / SKY_MID_AT)
        } else {
            mix(skin.skyMid, skin.skyLow, (v - SKY_MID_AT) / (1f - SKY_MID_AT))
        }
        // A pixel of overlap: adjacent bands must not leave a seam at a fractional edge.
        drawRect(c, Offset(0f, plotTop + i * band), Size(plotW, band + 1f))
    }
    val dp = art.dpPx
    if (skin.night01 > 0f) {
        for (k in 0 until STAR_COUNT) {
            // A fixed constellation: golden-ratio stepping spreads the stars without a table.
            val fx = (k * 0.6180339f) % 1f
            val fy = ((k * 0.7548777f) % 1f) * 0.5f
            val twinkle = 0.6f + 0.4f * sin(tS * 1.3f + k * 1.7f)
            drawCircle(
                skin.star.copy(alpha = skin.star.alpha * twinkle),
                (0.6f + 0.7f * ((k * 0.377f) % 1f)) * dp,
                Offset(plotW * fx, plotTop + plotH * fy),
            )
        }
    }
    if (hour.isFinite()) {
        val base = minOf(SUN_R_DP * dp, plotH * SUN_R_MAX)
        drawBody(skin, bodyPhase(hour, SUNRISE_H), base * (1f + 0.4f * skin.low), plotW, plotTop, plotH)
        drawBody(skin, bodyPhase(hour, SUNSET_H), base * 0.7f, plotW, plotTop, plotH)
    }
    for (i in RIDGE_BASE.indices) {
        drawRidge(
            art, skin.ridge(i), camLeft * RIDGE_SCROLL[i], RIDGE_FREQ[i], RIDGE_PHASE[i], RIDGE_JAG[i],
            plotW, plotTop + plotH * RIDGE_BASE[i], plotH * RIDGE_RELIEF[i], plotBottom,
        )
    }
}

/** 0 as a body rises at [riseH], 1 as it sets twelve hours on; in [-0.5, 1.5), so it runs past. */
private fun bodyPhase(hour: Float, riseH: Float): Float {
    val since = ((hour - riseH + 6f) % 24f + 24f) % 24f - 6f
    return since / (SUNSET_H - SUNRISE_H)
}

/** In at the left, over the top at noon or midnight; past either end it sinks behind the ridges. */
private fun DrawScope.drawBody(skin: GameSkin, phase: Float, r: Float, plotW: Float, plotTop: Float, plotH: Float) {
    val over = maxOf(-phase, phase - 1f, 0f)
    if (over >= BODY_FADE) return
    val arc = sin(phase.coerceIn(0f, 1f) * PI.toFloat())
    val c = Offset(plotW * (0.10f + 0.80f * phase), plotTop + plotH * (SUN_LOW - SUN_ARC * arc + BODY_SINK * over))
    val u = over / BODY_FADE
    val alpha = 1f - u * u * (3f - 2f * u)
    val halo = HALO_ALPHA * (1f + 0.6f * skin.low) * alpha
    for (k in HALO_RINGS downTo 1) drawCircle(skin.sun.copy(alpha = halo), r * (1f + k * HALO_STEP), c)
    drawCircle(skin.sun, r, c, alpha = alpha)
}

/** A triangle wave in [-1, 1] with the period of `sin`. */
private fun tri(x: Float): Float {
    val u = x / TAU
    return 4f * abs(u - floor(u + 0.5f)) - 1f
}

/** Waves of unrelated period: no table, no seam; [jag] trades swells for peaks. */
private fun DrawScope.drawRidge(
    art: SceneArt,
    color: Color,
    scrollDp: Float,
    freq: Float,
    phase: Float,
    jag: Float,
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
        val a = u * freq + phase
        val b = u * freq * 2.31f + phase * 1.9f
        val c = u * freq * 5.17f + phase * 0.7f
        val soft = 0.58f * sin(a) + 0.30f * sin(b) + 0.12f * sin(c)
        val hard = 0.50f * tri(a) + 0.32f * tri(b) + 0.18f * tri(c)
        p.lineTo(x, baseY - relief * (soft + (hard - soft) * jag))
        if (x >= plotW) break
        x = (x + step).coerceAtMost(plotW)
    }
    p.lineTo(plotW, plotBottom)
    p.close()
    drawPath(p, color)
}

/** The ground under the trace: one flat tone, a deeper one sunk under it. */
internal fun DrawScope.drawGround(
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
    drawPath(art.fill, skin.ground)
    translate(top = DEEP_DP * dp) { drawPath(art.fill, skin.groundDeep) }
}
