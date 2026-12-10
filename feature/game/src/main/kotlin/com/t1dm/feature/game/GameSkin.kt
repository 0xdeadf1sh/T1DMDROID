package com.t1dm.feature.game

import androidx.compose.ui.graphics.Color

/** Rows of a keyframe: sky top to horizon, ridges far to near, then the rest. */
private const val SKY_TOP = 0
private const val SKY_MID = 1
private const val SKY_LOW = 2
private const val RIDGE_0 = 3
private const val GROUND = 7
private const val FIGURE = 8
private const val SUN = 9
private const val TRACE = 10
private const val CLOUD = 11

private val NIGHT = longArrayOf(
    0xFF0B1026, 0xFF1B2447, 0xFF3A4A72, 0xFF31406A, 0xFF253258, 0xFF1A2444, 0xFF111832,
    0xFF0A0F22, 0xFF05070F, 0xFFF2F0E0, 0xFFBFD0F0, 0xFF46557E,
)
private val DAWN = longArrayOf(
    0xFF4A5A8C, 0xFFD98C8A, 0xFFFFD7A8, 0xFFC79A9C, 0xFF9A7890, 0xFF6C5A7E, 0xFF453F63,
    0xFF2A2848, 0xFF1A1830, 0xFFFFF1C8, 0xFFFFE9D0, 0xFFFFE3CC,
)
private val DAY = longArrayOf(
    0xFF5FA8C8, 0xFF9ED0D8, 0xFFE6F1E4, 0xFFB7D6D8, 0xFF8DBAC2, 0xFF5F97A6, 0xFF3F7184,
    0xFF234A5C, 0xFF14303E, 0xFFFFFBEA, 0xFFF4FBF6, 0xFFF6FBF8,
)
private val DUSK = longArrayOf(
    0xFF2C2A5E, 0xFFB4527A, 0xFFFFA86A, 0xFFC0607A, 0xFF8A4670, 0xFF5A3262, 0xFF37224C,
    0xFF1E1436, 0xFF120C22, 0xFFFFD9A0, 0xFFFFD8B8, 0xFFF2A68C,
)

/** Hours the keyframes hold and turn at. */
private const val DAWN_FROM_H = 4.5f
private const val DAWN_H = 6f
private const val DAY_FROM_H = 8f
private const val DAY_TO_H = 16f
private const val DUSK_H = 18f
private const val NIGHT_FROM_H = 19.5f

private val WARM = Color(0xFFE9584A)
private val GOLD = Color(0xFFFFD27A)
private val AMBER = Color(0xFFF0A030)
private val PAPER = Color(0xFFF7F4EC)

/** The game's own colours, set by the trace's local hour; the app theme has no say here. */
class GameSkin {
    private var hourFor = Float.NaN
    private var from = DAY
    private var to = DAY
    private var t = 0f

    /** 1 in full night, 0 by day; stars and lit windows fade on it. */
    var night = 0f
        private set

    /** 1 at sunrise and sunset; the low sun's halo swells on it. */
    var low = 0f
        private set

    var skyTop = Color.Black
    var skyMid = Color.Black
    var skyLow = Color.Black
    val ridges = LongArray(4)
    var ground = Color.Black
    var groundDeep = Color.Black
    var figure = Color.Black
    var sun = Color.White
    var trace = Color.White
    var cloud = Color.White
    var haze = Color.White
    var star = Color.White
    var bird = Color.Black

    /** The car: a silhouette a step off the ground's, so it reads where a hill rises behind it. */
    var body = Color.Black
    var bodyDeep = Color.Black
    var glass = Color.White
    var tyre = Color.Black
    var rim = Color.Black
    var hub = Color.Black
    var smoke = Color.White
    var dust = Color.White
    var marker = Color.White
    var shadow = Color.Black

    /** The golfer: a silhouette in the figure's tone, each part a step off it. */
    var shirt = Color.Black
    var trousers = Color.Black
    var flesh = Color.Black
    var club = Color.Black

    /** The HUD's ink: the trace's own light, so it reads on every sky. */
    var ink = Color.White

    val accent: Color = WARM
    val lamp: Color = GOLD
    val window: Color = GOLD
    val gem: Color = GOLD
    val gemLight: Color = PAPER
    val gemDeep: Color = AMBER
    val finish: Color = WARM
    val flagLight: Color = PAPER
    val ball: Color = PAPER
    val cap: Color = WARM
    val signFace: Color = PAPER
    val signLow: Color = WARM
    val signHigh: Color = AMBER
    val signText: Color = Color(0xFF1A1830)
    val pedalIdle: Color = PAPER.copy(alpha = 0.06f)
    val pedalDown: Color = PAPER.copy(alpha = 0.22f)
    val pedalInk: Color = PAPER.copy(alpha = 0.55f)

    init {
        at(12f)
    }

    fun ridge(i: Int): Color = Color(ridges[i].toULong())

    /** Sets every hour-bound colour; a non-finite hour is noon. Allocates nothing. */
    fun at(hour: Float) {
        val h = if (hour.isFinite()) hour else 12f
        if (kotlin.math.abs(h - hourFor) < 0.01f) return
        hourFor = h
        when {
            h < DAWN_FROM_H || h >= NIGHT_FROM_H -> span(NIGHT, NIGHT, 0f)
            h < DAWN_H -> span(NIGHT, DAWN, (h - DAWN_FROM_H) / (DAWN_H - DAWN_FROM_H))
            h < DAY_FROM_H -> span(DAWN, DAY, (h - DAWN_H) / (DAY_FROM_H - DAWN_H))
            h < DAY_TO_H -> span(DAY, DAY, 0f)
            h < DUSK_H -> span(DAY, DUSK, (h - DAY_TO_H) / (DUSK_H - DAY_TO_H))
            else -> span(DUSK, NIGHT, (h - DUSK_H) / (NIGHT_FROM_H - DUSK_H))
        }
        night = weight(NIGHT)
        low = weight(DAWN) + weight(DUSK)

        skyTop = key(SKY_TOP)
        skyMid = key(SKY_MID)
        skyLow = key(SKY_LOW)
        for (i in 0 until 4) ridges[i] = key(RIDGE_0 + i).value.toLong()
        ground = key(GROUND)
        figure = key(FIGURE)
        sun = key(SUN)
        trace = key(TRACE)
        cloud = key(CLOUD)
        haze = skyLow
        groundDeep = mix(ground, figure, 0.7f)
        star = sun.copy(alpha = 0.85f * night)
        bird = mix(figure, skyMid, 0.25f)

        body = mix(figure, skyMid, 0.14f)
        bodyDeep = figure
        glass = mix(skyLow, figure, 0.25f)
        tyre = figure
        rim = mix(figure, skyLow, 0.30f)
        hub = mix(figure, skyLow, 0.18f)
        smoke = mix(skyLow, trace, 0.5f)
        dust = mix(ground, skyLow, 0.55f)
        marker = mix(figure, skyLow, 0.35f)
        shadow = figure.copy(alpha = 0.30f)

        shirt = body
        trousers = figure
        flesh = mix(figure, skyMid, 0.22f)
        club = mix(figure, skyLow, 0.30f)

        ink = trace
    }

    private fun span(a: LongArray, b: LongArray, u: Float) {
        from = a
        to = b
        val k = u.coerceIn(0f, 1f)
        t = k * k * (3f - 2f * k)
    }

    private fun weight(k: LongArray): Float = (if (from === k) 1f - t else 0f) + (if (to === k) t else 0f)

    private fun key(row: Int): Color {
        val a = from[row]
        val b = to[row]
        return Color(
            red = ch(a, b, 16) / 255f,
            green = ch(a, b, 8) / 255f,
            blue = ch(a, b, 0) / 255f,
        )
    }

    private fun ch(a: Long, b: Long, shift: Int): Float {
        val x = ((a shr shift) and 0xFF).toFloat()
        val y = ((b shr shift) and 0xFF).toFloat()
        return x + (y - x) * t
    }
}

/** Gamma-space mix in sRGB; the Compose `lerp` runs through Oklab and costs more per frame. */
internal fun mix(a: Color, b: Color, k: Float): Color = Color(
    red = a.red + (b.red - a.red) * k,
    green = a.green + (b.green - a.green) * k,
    blue = a.blue + (b.blue - a.blue) * k,
    alpha = a.alpha + (b.alpha - a.alpha) * k,
)
