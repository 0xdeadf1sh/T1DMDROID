package com.t1dm.feature.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.floor
import kotlin.math.sin

/** Cosmetic only: nothing here reaches the physics or the score. */
internal enum class Weather { Clear, Snow, Rain, Fog }

/** Shares of traces, in hundredths, that get snow, rain and fog; the rest are clear. */
private const val SNOW_PCT = 25
private const val RAIN_PCT = 18
private const val FOG_PCT = 15

/** The same trace always has the same weather: it is a property of the day, not of the run. */
internal fun weatherOf(startMs: Long): Weather {
    val roll = (hash01((startMs / 60_000L).toInt()) * 100f).toInt()
    return when {
        roll < SNOW_PCT -> Weather.Snow
        roll < SNOW_PCT + RAIN_PCT -> Weather.Rain
        roll < SNOW_PCT + RAIN_PCT + FOG_PCT -> Weather.Fog
        else -> Weather.Clear
    }
}

/** Particles per layer; the far layer is drawn behind the ground, the near one over it. */
private const val FLAKES = 46
private const val DROPS = 60

/** Fall speeds in dp/s, the near layer's; the far layer falls at [FAR] of it and is that small. */
private const val SNOW_FALL_DP = 46f
private const val RAIN_FALL_DP = 620f
private const val FAR = 0.55f

/** Dp of sideways slip per world metre of camera travel: the near layer streams past. */
private const val SLIP_DP = 0.5f

/** Rain's lean, as run over fall, and a streak's length in dp. */
private const val RAIN_LEAN = 0.22f
private const val RAIN_LEN_DP = 13f

/** Fog bands: how many, and how much of the plot's height each covers. */
private const val FOG_BANDS = 3
private const val FOG_BAND_H = 0.16f

/** Stateless: a particle's place is a function of the clock and the camera; nothing is stored. */
internal fun DrawScope.drawWeather(
    weather: Weather,
    skin: GameSkin,
    dp: Float,
    camLeft: Float,
    plotW: Float,
    plotTop: Float,
    plotBottom: Float,
    tS: Float,
    near: Boolean,
) {
    if (weather == Weather.Clear || plotW <= 1f) return
    val plotH = (plotBottom - plotTop).coerceAtLeast(1f)
    val depth = if (near) 1f else FAR
    val salt = if (near) 0 else 1000
    val slip = camLeft * SLIP_DP * dp * depth
    when (weather) {
        Weather.Snow -> for (i in 0 until FLAKES) {
            val k = 0.6f + 0.8f * hash01(i * 3 + salt)
            val sway = 7f * dp * sin(tS * (0.6f + hash01(i * 7 + salt)) + i)
            val x = wrap(hash01(i * 11 + salt) * plotW - slip * k + sway, plotW)
            val y = plotTop + wrap(hash01(i * 13 + salt) * plotH + SNOW_FALL_DP * dp * depth * k * tS, plotH)
            drawCircle(skin.trace, (0.9f + 1.3f * k) * dp * depth, Offset(x, y), alpha = 0.35f + 0.3f * depth * k)
        }
        Weather.Rain -> for (i in 0 until DROPS) {
            val k = 0.7f + 0.6f * hash01(i * 5 + salt)
            val fall = RAIN_FALL_DP * dp * depth * k
            val y = plotTop + wrap(hash01(i * 13 + salt) * plotH + fall * tS, plotH)
            val x = wrap(hash01(i * 11 + salt) * plotW - slip - fall * tS * RAIN_LEAN, plotW)
            val len = RAIN_LEN_DP * dp * depth * k
            drawLine(
                skin.trace, Offset(x, y), Offset(x - len * RAIN_LEAN, y + len),
                strokeWidth = 1f * dp * depth, cap = StrokeCap.Round, alpha = 0.22f + 0.2f * depth,
            )
        }
        Weather.Fog -> {
            if (!near) return
            drawRect(skin.haze, Offset(0f, plotTop), Size(plotW, plotH), alpha = 0.16f)
            for (i in 0 until FOG_BANDS) {
                // Long flat lozenges drifting at different paces, wrapped across a doubled width.
                val w = plotW * (0.9f + 0.5f * hash01(i * 17))
                val x = wrap(hash01(i * 19) * plotW * 2f + tS * (6f + 5f * i) * dp - slip * 0.3f, plotW * 2f) - w
                val y = plotTop + plotH * (0.38f + 0.17f * i)
                drawLine(
                    skin.haze, Offset(x, y), Offset(x + w, y),
                    strokeWidth = plotH * FOG_BAND_H, cap = StrokeCap.Round, alpha = 0.20f,
                )
            }
        }
        Weather.Clear -> Unit
    }
}

private fun wrap(v: Float, span: Float): Float = v - floor(v / span) * span
