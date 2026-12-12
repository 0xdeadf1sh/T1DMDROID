package com.polyphemus.feature.game

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.polyphemus.core.design.AppPalette

/** Rows of a keyframe: sky top to horizon, ridges far to near, then the rest. */
private const val SKY_TOP = 0
private const val SKY_MID = 1
private const val SKY_LOW = 2
private const val RIDGE_0 = 3
private const val GROUND = 7
private const val SUN = 8
private const val CLOUD = 9
private const val ROWS = 10

/** Hours the keyframes hold and turn at. */
private const val DAWN_FROM_H = 4.5f
private const val DAWN_H = 6f
private const val DAY_FROM_H = 8f
private const val DAY_TO_H = 16f
private const val DUSK_H = 18f
private const val NIGHT_FROM_H = 19.5f

/** How far each ridge, far to near, leans to the in-range hue and then to the dark neutral. */
private val RIDGE_HUE = floatArrayOf(0.12f, 0.20f, 0.28f, 0.36f)
private val RIDGE_DARK = floatArrayOf(0.04f, 0.10f, 0.18f, 0.26f)

/** The app theme's colours, laid out as four keyframes the trace's local hour turns between. */
class GameSkin(p: AppPalette) {
    private val darkN: Color = if (p.dark) p.background else p.ink
    private val lightN: Color = if (p.dark) p.ink else p.background

    private val day = IntArray(ROWS)
    private val night = IntArray(ROWS)
    private val dawn = IntArray(ROWS)
    private val dusk = IntArray(ROWS)

    private var hourFor = Float.NaN
    private var from = day
    private var to = day
    private var t = 0f

    /** 1 in full night, 0 by day; stars and lit windows fade on it. */
    var night01 = 0f
        private set

    /** 1 at sunrise and sunset; the low sun's halo swells on it. */
    var low = 0f
        private set

    var skyTop = Color.Black
    var skyMid = Color.Black
    var skyLow = Color.Black
    private val ridges = IntArray(4)
    var ground = Color.Black
    var groundDeep = Color.Black
    var sun = Color.White
    var cloud = Color.White
    var star = Color.White
    var smoke = Color.White
    var dust = Color.White

    /** The terrain's top edge IS the BG trace, so it is stroked in the trace's own ink. */
    val trace: Color = p.primary

    /** Every silhouette that is not scenery: the golfer, the posts, the car's dark parts. */
    val figure: Color = p.ink
    val ink: Color = p.ink

    /** The car: flat fills, mixed and never alpha, since it is drawn OVER terrain. */
    val body: Color = p.inRange
    val bodyDeep: Color = mix(p.inRange, darkN, 0.45f)
    val glass: Color = mix(p.secondary, lightN, 0.35f)
    val tyre: Color = p.ink
    val rim: Color = p.surfaceVariant
    val hub: Color = p.inkMuted
    val accent: Color = p.secondary
    val lamp: Color = p.high
    val marker: Color = p.inkMuted
    val finish: Color = p.urgentHigh
    val flagLight: Color = lightN
    val shadow: Color = darkN.copy(alpha = if (p.dark) 0.45f else 0.22f)
    val bird: Color = p.inkMuted
    val window: Color = p.high

    val gem: Color = p.high
    val gemLight: Color = mix(p.high, lightN, 0.6f)
    val gemDeep: Color = mix(p.high, darkN, 0.3f)

    /** A golf ball is the light neutral in every theme. */
    val ball: Color = lightN
    val shirt: Color = p.secondary
    val trousers: Color = mix(p.ink, p.surface, 0.30f)
    val flesh: Color = mix(p.ink, p.surface, if (p.dark) 0.55f else 0.40f)
    val club: Color = p.inkMuted
    val cap: Color = p.primary

    val signLow: Color = p.urgentLow
    val signHigh: Color = p.urgentHigh
    val signText: Color = if (p.dark) p.background else p.surface
    /** A nitro bottle is red in every theme; its flame the warm colour. */
    val nitro: Color = p.urgentHigh
    val nitroLight: Color = mix(p.urgentHigh, lightN, 0.55f)
    val nitroDeep: Color = mix(p.urgentHigh, darkN, 0.35f)
    val flame: Color = p.high

    /** Pedals and the nitro button: metal plates on a dark sole, lit in the theme's primary. */
    val pedalSole: Color = mix(p.surface, darkN, if (p.dark) 0.55f else 0.78f).copy(alpha = 0.82f)
    val pedalPlate: Color = mix(p.surfaceVariant, lightN, if (p.dark) 0.10f else 0.35f)
    val pedalPlateDeep: Color = mix(p.surfaceVariant, darkN, 0.35f)
    val pedalGroove: Color = mix(p.surfaceVariant, darkN, 0.60f)
    val pedalLit: Color = p.primary

    /** Gauge faces: a smoked disc behind ticks in ink. */
    val gaugeFace: Color = mix(p.surface, darkN, if (p.dark) 0.35f else 0.10f).copy(alpha = 0.72f)

    /** Course props: stone, bark and its cut face, the pad's frame and its spring mat. */
    val rock: Color = mix(p.inkMuted, p.surfaceVariant, 0.45f)
    val rockDeep: Color = mix(p.inkMuted, darkN, 0.35f)
    val bark: Color = mix(mix(p.high, p.inRange, 0.25f), darkN, 0.55f)
    val wood: Color = mix(p.high, lightN, 0.35f)
    val padFrame: Color = p.inkMuted
    val padMat: Color = p.secondary

    init {
        val dayTop = mix(p.background, p.secondary, if (p.dark) 0.40f else 0.34f)
        val dayLow = mix(p.background, p.secondary, if (p.dark) 0.14f else 0.06f)
        val nightTop = if (p.dark) mix(p.background, p.secondary, 0.04f) else mix(p.background, p.ink, 0.62f)
        val nightLow = if (p.dark) mix(p.background, p.secondary, 0.20f) else mix(p.background, p.ink, 0.40f)
        val soil = mix(mix(p.surfaceVariant, p.inRange, 0.35f), darkN, if (p.dark) 0.45f else 0.30f)
        fill(day, dayTop, dayLow, 1f, soil, p.high, mix(lightN, dayTop, if (p.dark) 0.62f else 0.10f))
        fill(night, nightTop, nightLow, 0.4f, mix(soil, darkN, 0.4f), mix(lightN, p.high, 0.12f), mix(nightLow, lightN, 0.12f))
        // Twilight is half way between the two, with the horizon lit in the theme's warm colour.
        for (r in 0 until ROWS) {
            val half = mix(Color(day[r]), Color(night[r]), 0.5f)
            val warm = when (r) {
                SKY_TOP, GROUND -> 0f
                SKY_MID -> 0.16f
                SKY_LOW -> 0.50f
                SUN -> 1f
                else -> 0.14f
            }
            dawn[r] = mix(half, p.high, warm).toArgb()
            dusk[r] = mix(half, if (r == SKY_MID) p.urgentHigh else p.high, warm).toArgb()
        }
        at(12f)
    }

    private fun fill(k: IntArray, top: Color, low: Color, hue: Float, soil: Color, sun: Color, cloud: Color) {
        k[SKY_TOP] = top.toArgb()
        k[SKY_MID] = mix(top, low, 0.5f).toArgb()
        k[SKY_LOW] = low.toArgb()
        for (i in 0 until 4) {
            k[RIDGE_0 + i] = mix(mix(low, body, RIDGE_HUE[i] * hue), darkN, RIDGE_DARK[i]).toArgb()
        }
        k[GROUND] = soil.toArgb()
        k[SUN] = sun.toArgb()
        k[CLOUD] = cloud.toArgb()
    }

    fun ridge(i: Int): Color = Color(ridges[i])

    /** Sets every hour-bound colour; a non-finite hour is noon. Allocates nothing. */
    fun at(hour: Float) {
        val h = if (hour.isFinite()) hour else 12f
        if (kotlin.math.abs(h - hourFor) < 0.01f) return
        hourFor = h
        when {
            h < DAWN_FROM_H || h >= NIGHT_FROM_H -> span(night, night, 0f)
            h < DAWN_H -> span(night, dawn, (h - DAWN_FROM_H) / (DAWN_H - DAWN_FROM_H))
            h < DAY_FROM_H -> span(dawn, day, (h - DAWN_H) / (DAY_FROM_H - DAWN_H))
            h < DAY_TO_H -> span(day, day, 0f)
            h < DUSK_H -> span(day, dusk, (h - DAY_TO_H) / (DUSK_H - DAY_TO_H))
            else -> span(dusk, night, (h - DUSK_H) / (NIGHT_FROM_H - DUSK_H))
        }
        night01 = weight(night)
        low = weight(dawn) + weight(dusk)

        skyTop = key(SKY_TOP)
        skyMid = key(SKY_MID)
        skyLow = key(SKY_LOW)
        for (i in 0 until 4) ridges[i] = key(RIDGE_0 + i).toArgb()
        ground = key(GROUND)
        groundDeep = mix(ground, darkN, 0.45f)
        sun = key(SUN)
        cloud = key(CLOUD)
        star = lightN.copy(alpha = 0.85f * night01)
        smoke = mix(skyLow, lightN, 0.4f)
        dust = mix(ground, lightN, 0.45f)
    }

    private fun span(a: IntArray, b: IntArray, u: Float) {
        from = a
        to = b
        val k = u.coerceIn(0f, 1f)
        t = k * k * (3f - 2f * k)
    }

    private fun weight(k: IntArray): Float = (if (from === k) 1f - t else 0f) + (if (to === k) t else 0f)

    private fun key(row: Int): Color {
        val a = from[row]
        val b = to[row]
        return Color(
            red = ch(a, b, 16) / 255f,
            green = ch(a, b, 8) / 255f,
            blue = ch(a, b, 0) / 255f,
        )
    }

    private fun ch(a: Int, b: Int, shift: Int): Float {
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
