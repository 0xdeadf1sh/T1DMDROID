package com.t1dm.feature.twin

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/** A box beside the track, in metres; [z] is along it, [seed] picks its lit windows. */
internal class RunBlock {
    var x = 0f
    var z = 0f
    var halfW = 0f
    var h = 0f
    var halfD = 0f
    var seed = 0f
}

/** The roadside, a pure function of the slot index, so it never ends and never changes. */
internal object RunScenery {
    const val BUILDING_PITCH_M = 16f
    const val PALM_PITCH_M = 11f
    const val ARCH_PITCH_M = 90f
    const val PALM_X_M = 4.3f
    const val ARCH_HALF_W_M = 3.4f
    const val ARCH_H_M = 6.5f

    /** Floats per palm vertex: xyz, then 0 on the trunk rising to 1 at a frond's tip. */
    const val PALM_STRIDE = 4
    private const val PALM_H = 55f
    private const val FRONDS = 9
    private const val FROND_LEN = 24f

    /** 0 until 1, the same for the same [i] and [salt]. */
    fun hash(i: Int, salt: Int): Float {
        var h = i * 374761393 + salt * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFFFF) / 16777216f
    }

    /** [side] is -1 or 1; [row] 0 lines the track, 1 is the skyline behind it. */
    fun building(slot: Int, side: Int, row: Int, out: RunBlock) {
        val k = slot * 4 + (side + 1) + row
        val tall = hash(k, 3)
        out.z = slot * BUILDING_PITCH_M + (hash(k, 5) - 0.5f) * 4f
        out.seed = hash(k, 6) * 97f
        if (row == 0) {
            out.x = side * (12f + 5f * hash(k, 1))
            out.halfW = 3f + 2.5f * hash(k, 2)
            out.h = 7f + 24f * tall * tall
            out.halfD = 4.5f + 2f * hash(k, 4)
        } else {
            out.x = side * (31f + 12f * hash(k, 1))
            out.halfW = 5f + 4f * hash(k, 2)
            out.h = 26f + 48f * tall
            out.halfD = 6f
        }
    }

    /** Some slots stand empty, and so do those at the start, where the camera swings through. */
    fun hasPalm(slot: Int, side: Int) = slot !in -1..1 && hash(slot * 2 + (side + 1) / 2, 11) < 0.8f

    fun palmSize(slot: Int, side: Int) = 0.8f + 0.5f * hash(slot * 2 + (side + 1) / 2, 12)

    fun palmTurn(slot: Int, side: Int) = 2f * PI.toFloat() * hash(slot * 2 + (side + 1) / 2, 13)

    /** One palm as triangles in decimetres, its foot at the origin. */
    fun palmMesh(): FloatArray {
        val out = ArrayList<Float>()
        fun v(x: Float, y: Float, z: Float, glow: Float) {
            out += x
            out += y
            out += z
            out += glow
        }
        val rings = 8
        fun ring(i: Int, corner: Int): FloatArray {
            val t = i / (rings - 1f)
            val r = 1.7f - 0.8f * t
            val a = (corner % 4) * PI.toFloat() / 2f + PI.toFloat() / 4f
            return floatArrayOf(9f * t * t + cos(a) * r, PALM_H * t, sin(a) * r)
        }
        for (i in 0 until rings - 1) for (c in 0 until 4) {
            val a = ring(i, c)
            val b = ring(i, c + 1)
            val d = ring(i + 1, c)
            val e = ring(i + 1, c + 1)
            for (p in arrayOf(a, b, e, a, e, d)) v(p[0], p[1], p[2], 0f)
        }
        val segs = 6
        for (f in 0 until FRONDS) {
            val a = f * 2f * PI.toFloat() / FRONDS
            val lift = if (f % 2 == 0) 0.55f else 0.2f
            fun at(s: Int, edge: Int): FloatArray {
                val t = s / segs.toFloat()
                val along = FROND_LEN * t
                val half = 3.4f * sin(PI.toFloat() * (0.08f + 0.92f * t)) * edge
                val y = PALM_H + FROND_LEN * (lift * t - 0.95f * t * t)
                return floatArrayOf(9f + cos(a) * along - sin(a) * half, y, sin(a) * along + cos(a) * half, 0.35f + 0.65f * t)
            }
            for (s in 0 until segs) {
                val p0 = at(s, -1)
                val p1 = at(s, 1)
                val p2 = at(s + 1, -1)
                val p3 = at(s + 1, 1)
                for (p in arrayOf(p0, p1, p3, p0, p3, p2)) v(p[0], p[1], p[2], p[3])
            }
        }
        return out.toFloatArray()
    }
}

/** The view: it opens on the panel's framing and swings round behind the runner. */
internal class RunCamera {
    val eye = FloatArray(3)
    val look = FloatArray(3)
    var fovDeg = PANEL_FOV
        private set

    /** 0 on the panel's framing, 1 once the world is in view. */
    var reveal = 0f
        private set
    private var x = 0f
    private var pace = 0f
    private var pull = 0f
    private var shake = 0f
    private var t = 0f

    /** Shakes the view; [amount] in decimetres. */
    fun kick(amount: Float) {
        shake = max(shake, amount)
    }

    fun step(dt: Float, g: RunGame) {
        t += dt
        val fast = (g.speed - RunGame.START_SPEED) / (RunGame.MAX_SPEED - RunGame.START_SPEED)
        val moving = g.phase == RunPhase.Running || g.phase == RunPhase.Paused
        x += (-g.x * 10f * FOLLOW - x) * (1f - exp(-dt * 10f))
        pace += ((if (moving) 0.25f + 0.75f * fast else 0f) - pace) * (1f - exp(-dt * 2.5f))
        pull += ((if (g.phase == RunPhase.Crashed) 1f else 0f) - pull) * (1f - exp(-dt * 3f))
        shake *= exp(-dt * 9f)
        val u = g.intro
        val s = u * u * u * (u * (u * 6f - 15f) + 10f)
        reveal = ((u - 0.12f) / 0.6f).coerceIn(0f, 1f)
        val a = PI.toFloat() * s
        val r = PANEL_R + (CHASE_R - PANEL_R) * s - pull * CRASH_PULL - pace * PACE_PULL
        eye[0] = x * s + sin(a) * r + shake * sin(t * 61f)
        eye[1] = PANEL_Y + (CHASE_Y - PANEL_Y) * s - pace * PACE_DROP + shake * cos(t * 47f)
        eye[2] = cos(a) * r
        look[0] = x * s
        look[1] = PANEL_Y + (LOOK_Y - PANEL_Y) * s
        // The aim leaves the body late, or the swing would carry it out of a portrait frame.
        look[2] = LOOK_Z * s * s * s * s * s * s
        fovDeg = PANEL_FOV + (CHASE_FOV - PANEL_FOV) * s + pace * PACE_FOV
    }

    private companion object {
        /** TwinRenderer's framing at rest: its field of view, distance and aim, feet at y 0. */
        const val PANEL_FOV = 35f
        const val PANEL_R = 37.4f
        const val PANEL_Y = 9.5f
        const val CHASE_FOV = 60f
        const val CHASE_R = 52f
        const val CHASE_Y = 31f
        const val LOOK_Y = 13f
        const val LOOK_Z = 70f
        const val FOLLOW = 0.65f
        const val PACE_FOV = 22f
        const val PACE_DROP = 5f
        const val PACE_PULL = 8f
        const val CRASH_PULL = 12f
    }
}
