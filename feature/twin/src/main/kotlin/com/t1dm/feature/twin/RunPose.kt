package com.t1dm.feature.twin

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** The runner's pose per frame: baked clips crossfaded by what the game is doing. */
internal class RunPose(body: TwinBody, anim: TwinAnim) {
    /** Laid out as [TwinAnim.pose] describes. */
    val out = TwinAnim.pose(body.boneCount)

    private val idle = anim.clip("idle")
    private val sprint = anim.clip("sprint")
    private val jump = anim.clip("jump")
    private val roll = anim.clip("roll")
    private val death = anim.clip("death")
    private val scratch = TwinAnim.pose(body.boneCount)
    private val standing = TwinAnim.pose(body.boneCount)

    private var idleT = 0f
    private var runT = 0f
    private var jumpT = 0f
    private var rollT = 0f
    private var deathT = 0f
    private var run = 0f
    private var air = 0f
    private var slide = 0f
    private var fall = 0f
    private var lean = 0f
    private var wasAir = false

    init {
        require(anim.boneNames == body.boneNames) { "the clips were baked for another skeleton" }
    }

    fun step(dt: Float, g: RunGame) {
        val running = g.phase == RunPhase.Running
        val crashed = g.phase == RunPhase.Crashed
        val pace = (g.speed - RunGame.START_SPEED) / (RunGame.MAX_SPEED - RunGame.START_SPEED)
        idleT += dt
        if (running) runT += dt * (RUN_RATE + RUN_RATE_GAIN * pace)
        if (g.airborne && !wasAir) jumpT = JUMP_FROM_S
        if (g.airborne && running) jumpT += dt * JUMP_RATE
        wasAir = g.airborne
        if (g.slideS > 0f) rollT = ROLL_FROM_S + (1f - g.slideS / RunGame.SLIDE_S) * (ROLL_TO_S - ROLL_FROM_S)
        if (crashed) deathT = DEATH_FROM_S + g.phaseS * DEATH_RATE

        run = ease(run, if (running || g.phase == RunPhase.Paused) 1f else 0f, 6f, dt)
        air = ease(air, if (g.airborne) 1f else 0f, 14f, dt)
        slide = ease(slide, if (g.slideS > 0f) 1f else 0f, 16f, dt)
        fall = ease(fall, if (crashed) 1f else 0f, 12f, dt)
        val off = ((g.lane * RunGame.LANE_W - g.x) / RunGame.LANE_W).coerceIn(-1f, 1f)
        lean = ease(lean, if (running) off else 0f, 14f, dt)

        idle.sample(idleT, out)
        blend(sprint, runT, run)
        blend(jump, jumpT, air)
        blend(roll, rollT, slide)
        blend(death, deathT, fall)
        // The panel shows the body at rest, so the fly-in starts there.
        val rest = 1f - smooth(g.intro / REST_FRAC)
        if (rest > 0f) TwinAnim.mix(out, standing, rest, out)
        leanRoot()
    }

    private fun blend(clip: AnimClip, t: Float, w: Float) {
        if (w < 0.001f) return
        clip.sample(t, scratch)
        TwinAnim.mix(out, scratch, w, out)
    }

    /** Banks and turns the whole body into a lane change; screen right is -x. */
    private fun leanRoot() {
        val r = 0.2f * lean * 0.5f
        val y = -0.25f * lean * 0.5f
        // Ry · Rz as a quaternion, applied outside the root's own rotation.
        val lx = sin(y) * sin(r)
        val ly = sin(y) * cos(r)
        val lz = cos(y) * sin(r)
        val lw = cos(y) * cos(r)
        val x = out[3]
        val yy = out[4]
        val z = out[5]
        val w = out[6]
        out[3] = lw * x + lx * w + ly * z - lz * yy
        out[4] = lw * yy - lx * z + ly * w + lz * x
        out[5] = lw * z + lx * yy - ly * x + lz * w
        out[6] = lw * w - lx * x - ly * yy - lz * z
    }

    private companion object {
        const val RUN_RATE = 1f
        const val RUN_RATE_GAIN = 0.4f

        /** The jump clip opens on a crouch; play starts at the take-off. */
        const val JUMP_FROM_S = 0.17f
        const val JUMP_RATE = 1.5f

        /** The roll's low stretch, mapped onto the game's slide. */
        const val ROLL_FROM_S = 0.3f
        const val ROLL_TO_S = 1.03f
        const val DEATH_FROM_S = 0.2f
        const val DEATH_RATE = 1.4f
        const val REST_FRAC = 0.35f

        fun ease(from: Float, to: Float, rate: Float, dt: Float) = from + (to - from) * (1f - exp(-dt * rate))

        fun smooth(v: Float): Float {
            val c = v.coerceIn(0f, 1f)
            return c * c * (3f - 2f * c)
        }
    }
}
