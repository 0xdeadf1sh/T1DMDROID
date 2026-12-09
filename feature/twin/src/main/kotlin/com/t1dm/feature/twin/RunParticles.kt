package com.t1dm.feature.twin

import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Sparks and speed streaks in the runner's frame (decimetres, the runner at z 0). */
internal class RunParticles(private val cap: Int = 420) {
    var count = 0
        private set
    private val pos = FloatArray(cap * 3)
    private val vel = FloatArray(cap * 3)
    private val rgb = FloatArray(cap * 3)
    private val life = FloatArray(cap)
    private val span = FloatArray(cap)
    private val alpha = FloatArray(cap)
    private val width = FloatArray(cap)
    private val tail = FloatArray(cap)
    private val gravity = FloatArray(cap)
    private val anchored = BooleanArray(cap)
    private val rng = Random(7)

    fun clear() {
        count = 0
    }

    /** [tailS] stretches it back along its motion; [anchor] leaves it behind with the ground. */
    fun emit(
        x: Float, y: Float, z: Float, vx: Float, vy: Float, vz: Float,
        color: FloatArray, a: Float, seconds: Float, w: Float, tailS: Float, g: Float, anchor: Boolean,
    ) {
        if (count == cap) return
        val i = count++
        pos[i * 3] = x
        pos[i * 3 + 1] = y
        pos[i * 3 + 2] = z
        vel[i * 3] = vx
        vel[i * 3 + 1] = vy
        vel[i * 3 + 2] = vz
        color.copyInto(rgb, i * 3, 0, 3)
        life[i] = seconds
        span[i] = seconds
        alpha[i] = a
        width[i] = w
        tail[i] = tailS
        gravity[i] = g
        anchored[i] = anchor
    }

    /** [n] sparks thrown out from a point at up to [speed], biased upwards by [up]. */
    fun burst(
        x: Float, y: Float, z: Float, n: Int, speed: Float, up: Float,
        color: FloatArray, seconds: Float, w: Float, g: Float, anchor: Boolean,
    ) {
        repeat(n) {
            val az = rng.nextFloat() * 2f * PI.toFloat()
            val el = (rng.nextFloat() - 0.5f) * PI.toFloat()
            val s = speed * (0.35f + 0.65f * rng.nextFloat())
            emit(
                x, y, z, cos(az) * cos(el) * s, sin(el) * s + up, sin(az) * cos(el) * s,
                color, 1f, seconds * (0.5f + 0.5f * rng.nextFloat()), w, 0.05f, g, anchor,
            )
        }
    }

    fun random() = rng.nextFloat()

    /** [scroll]: how fast the ground runs towards -z (dm/s). */
    fun step(dt: Float, scroll: Float) {
        var i = 0
        while (i < count) {
            life[i] -= dt
            vel[i * 3 + 1] -= gravity[i] * dt
            pos[i * 3] += vel[i * 3] * dt
            pos[i * 3 + 1] += vel[i * 3 + 1] * dt
            pos[i * 3 + 2] += (vel[i * 3 + 2] - if (anchored[i]) scroll else 0f) * dt
            if (pos[i * 3 + 1] < 0f && gravity[i] > 0f) {
                pos[i * 3 + 1] = 0f
                vel[i * 3 + 1] *= -0.4f
            }
            if (life[i] <= 0f || pos[i * 3 + 2] < BEHIND) move(--count, i) else i++
        }
    }

    private fun move(from: Int, to: Int) {
        if (from == to) return
        for (k in 0 until 3) {
            pos[to * 3 + k] = pos[from * 3 + k]
            vel[to * 3 + k] = vel[from * 3 + k]
            rgb[to * 3 + k] = rgb[from * 3 + k]
        }
        life[to] = life[from]
        span[to] = span[from]
        alpha[to] = alpha[from]
        width[to] = width[from]
        tail[to] = tail[from]
        gravity[to] = gravity[from]
        anchored[to] = anchored[from]
    }

    /** Six [STRIDE]-float vertices per particle into [out]; returns the vertex count. */
    fun fill(out: FloatArray, scroll: Float): Int {
        var o = 0
        for (i in 0 until count) {
            val vx = vel[i * 3]
            val vy = vel[i * 3 + 1]
            val vz = vel[i * 3 + 2] - if (anchored[i]) scroll else 0f
            val a = alpha[i] * sqrt(life[i] / span[i])
            for (c in CORNERS.indices step 2) {
                out[o++] = pos[i * 3]
                out[o++] = pos[i * 3 + 1]
                out[o++] = pos[i * 3 + 2]
                out[o++] = pos[i * 3] - vx * tail[i]
                out[o++] = pos[i * 3 + 1] - vy * tail[i]
                out[o++] = pos[i * 3 + 2] - vz * tail[i]
                out[o++] = CORNERS[c]
                out[o++] = CORNERS[c + 1] * width[i]
                out[o++] = rgb[i * 3]
                out[o++] = rgb[i * 3 + 1]
                out[o++] = rgb[i * 3 + 2]
                out[o++] = a
            }
        }
        return o / STRIDE
    }

    val vertexFloats: Int get() = cap * 6 * STRIDE

    companion object {
        /** Head xyz, tail xyz, how far along (0 head, 1 tail) and the signed half-width, rgba. */
        const val STRIDE = 12
        private const val BEHIND = -38f
        private val CORNERS = floatArrayOf(0f, -1f, 0f, 1f, 1f, 1f, 0f, -1f, 1f, 1f, 1f, -1f)
    }
}
