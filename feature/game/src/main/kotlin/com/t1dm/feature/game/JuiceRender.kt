package com.t1dm.feature.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import com.t1dm.ui.game.GameTrack
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Seconds a touchdown's dust hangs, puffs per wheel, and how far the hardest one throws them. */
private const val DUST_S = 0.55f
private const val DUST_PUFFS = 5
private const val DUST_THROW_M = 9f
private const val DUST_R_M = 2.6f

/** Seconds an award floats over the car, and the dp it climbs. */
private const val POP_S = 0.9f
private const val POP_RISE_DP = 34f

/** Confetti: pieces, seconds aloft, launch speed in dp/s, and the gravity that brings them down. */
private const val CONFETTI = 36
private const val CONFETTI_S = 2.0f
private const val CONFETTI_SPEED_DP = 300f
private const val CONFETTI_G_DP = 420f
private const val CONFETTI_W_DP = 5f

/** Stateless: each puff's place is a function of the touchdown's age, so nothing is stored. */
internal fun DrawScope.drawDust(
    f: CarFrame,
    art: CarArt,
    skin: GameSkin,
    camLeft: Float,
    floorPx: Float,
    pxX: Float,
    pxY: Float,
) {
    val age = f.fxS - f.dustAtS
    if (!(age >= 0f) || age > DUST_S || f.dustK <= 0f) return
    val k = age / DUST_S
    val out = 1f - (1f - k) * (1f - k)
    val alpha = (1f - k) * 0.5f * f.dustK
    for (wheel in 0..1) {
        val wx = if (wheel == 0) f.rearX else f.frontX
        val wy = (if (wheel == 0) f.rearY else f.frontY) - art.wheelRadius
        for (i in 0 until DUST_PUFFS) {
            // Fanned low to both sides: dust is thrown along the ground, not up.
            val side = if (i % 2 == 0) -1f else 1f
            val reach = DUST_THROW_M * f.dustK * (0.35f + 0.65f * hash01(i * 7 + wheel)) * out
            val lift = DUST_R_M * (0.4f + hash01(i * 13 + 3)) * out
            drawCircle(
                skin.dust,
                (DUST_R_M * (0.5f + 0.9f * k)) * pxX,
                Offset((wx + side * reach - camLeft) * pxX, floorPx - (wy + lift) * pxY),
                alpha = alpha,
            )
        }
    }
}

/** "+N" over the car, rising and fading; in the world's translate, so it rides the camera. */
internal fun DrawScope.drawPop(
    f: CarFrame,
    digits: DigitStrip,
    skin: GameSkin,
    camLeft: Float,
    floorPx: Float,
    pxX: Float,
    pxY: Float,
    liftM: Float,
    dpPx: Float,
) = with(digits) {
    val age = f.fxS - f.popAtS
    if (!(age >= 0f) || age > POP_S || f.popPoints <= 0) return@with
    val k = age / POP_S
    val alpha = if (k < 0.7f) 1f else (1f - k) / 0.3f
    val cx = (f.x - camLeft) * pxX
    val top = floorPx - (f.y + liftM) * pxY - height - POP_RISE_DP * dpPx * (1f - (1f - k) * (1f - k))
    val w = widthOf(f.popPoints)
    val left = drawNumber(f.popPoints, cx + w * 0.5f + cell * 0.3f, top, skin.gemLight, alpha)
    drawPlus(left, top, skin.gemLight, alpha)
}

/** A burst from a world point: screen-space ballistics, so it reads the same at any zoom. */
internal fun DrawScope.drawConfetti(
    f: WorldFrame,
    skin: GameSkin,
    camLeft: Float,
    floorPx: Float,
    pxX: Float,
    pxY: Float,
    dpPx: Float,
) {
    val t = f.fxS - f.burstAtS
    if (!(t >= 0f) || t > CONFETTI_S) return
    val ox = (f.burstX - camLeft) * pxX
    val oy = floorPx - f.burstY * pxY
    val fade = if (t < CONFETTI_S * 0.6f) 1f else (CONFETTI_S - t) / (CONFETTI_S * 0.4f)
    val w = CONFETTI_W_DP * dpPx
    for (i in 0 until CONFETTI) {
        val a = -PI.toFloat() * (0.15f + 0.7f * hash01(i * 3 + 1))
        val v = CONFETTI_SPEED_DP * dpPx * (0.45f + 0.55f * hash01(i * 5 + 2))
        // Drag as a time squash: quick out, then floating.
        val tt = t / (1f + 0.6f * t)
        val x = ox + cos(a) * v * tt
        val y = oy + sin(a) * v * tt + 0.5f * CONFETTI_G_DP * dpPx * t * t * 0.5f
        val color = skin.confetti(i)
        rotate(degrees = (hash01(i * 11) * 360f + t * (200f + 400f * hash01(i * 17))), pivot = Offset(x, y)) {
            drawRect(color, Offset(x - w * 0.5f, y - w * 0.3f), Size(w, w * 0.6f), alpha = fade)
        }
    }
}

/** Metres over its resting height at which a body's shadow has faded out. */
private const val SHADOW_FADE_M = 45f

/** A body's shadow on the ground under it, lying along the slope; fainter the higher it rides. */
internal fun DrawScope.drawGroundShadow(
    skin: GameSkin,
    track: GameTrack,
    x: Float,
    y: Float,
    restM: Float,
    halfWPx: Float,
    camLeft: Float,
    floorPx: Float,
    pxX: Float,
    pxY: Float,
) {
    val ground = track.groundAt(x)
    if (ground.isNaN()) return
    val up = ((y - restM - ground) / SHADOW_FADE_M).coerceIn(0f, 1f)
    if (up >= 1f) return
    val spanM = halfWPx / pxX.coerceAtLeast(1e-3f)
    val a = track.groundAt(x - spanM)
    val b = track.groundAt(x + spanM)
    val deg = if (a.isNaN() || b.isNaN()) 0f else -atan2((b - a) * pxY, 2f * spanM * pxX) * DEG_PER_RAD
    val w = halfWPx * (1f - 0.35f * up)
    val h = (w * 0.14f).coerceAtLeast(1.5f)
    val cx = (x - camLeft) * pxX
    val cy = floorPx - ground * pxY
    rotate(degrees = deg, pivot = Offset(cx, cy)) {
        drawOval(skin.shadow, Offset(cx - w, cy - h * 0.5f), Size(2f * w, h), alpha = 1f - up)
    }
}

private const val DEG_PER_RAD = (180.0 / PI).toFloat()

/** The ball's wake, oldest first: each point smaller and fainter than the one after it. */
internal fun DrawScope.drawTrail(
    trail: BallTrail,
    skin: GameSkin,
    camLeft: Float,
    floorPx: Float,
    pxX: Float,
    pxY: Float,
    dyPx: Float,
    rPx: Float,
) {
    val n = trail.count
    if (n < 2) return
    val cap = BallTrail.TRAIL_POINTS
    val head = trail.head
    for (k in 0 until n - 1) {
        val i = ((head - n + k) % cap + cap) % cap
        val t = (k + 1f) / n
        drawCircle(
            skin.ball,
            rPx * (0.25f + 0.6f * t),
            Offset((trail.xs[i] - camLeft) * pxX, floorPx - trail.ys[i] * pxY + dyPx),
            alpha = 0.4f * t,
        )
    }
}

/** The burst's colours, cycled; all the palette's own, so it matches every theme. */
internal fun GameSkin.confetti(i: Int): Color = when (i % 5) {
    0 -> gem
    1 -> accent
    2 -> finish
    3 -> body
    else -> gemLight
}
