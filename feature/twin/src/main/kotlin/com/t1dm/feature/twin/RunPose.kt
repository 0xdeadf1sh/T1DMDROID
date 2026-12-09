package com.t1dm.feature.twin

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** The runner's pose per frame: a stride cycle blended with jump, slide and fall poses. */
internal class RunPose(body: TwinBody) {
    /** Pitch, yaw, roll (rad) per bone; see [TwinSkin.pose]. */
    val rot = FloatArray(body.boneCount * 3)

    private val root = bone(body, "root")
    private val spineLow = bone(body, "spine05")
    private val spineMid = bone(body, "spine03")
    private val spineTop = bone(body, "spine01")
    private val neck = bone(body, "neck01")
    private val head = bone(body, "head")
    private val upperArm = intArrayOf(bone(body, "upperarm01.L"), bone(body, "upperarm01.R"))
    private val lowerArm = intArrayOf(bone(body, "lowerarm01.L"), bone(body, "lowerarm01.R"))
    private val thigh = intArrayOf(bone(body, "upperleg01.L"), bone(body, "upperleg01.R"))
    private val shin = intArrayOf(bone(body, "lowerleg01.L"), bone(body, "lowerleg01.R"))
    private val foot = intArrayOf(bone(body, "foot.L"), bone(body, "foot.R"))

    private var phi = 0f
    private var run = 0f
    private var air = 0f
    private var slide = 0f
    private var fall = 0f
    private var lean = 0f

    fun step(dt: Float, g: RunGame) {
        val moving = g.phase == RunPhase.Running
        if (moving) phi += dt * 2f * PI.toFloat() * (STRIDE_HZ + g.speed * STRIDE_HZ_PER_MS)
        run = ease(run, if (g.phase == RunPhase.Ready) 0f else 1f, 8f, dt)
        air = ease(air, if (g.airborne) 1f else 0f, 12f, dt)
        slide = ease(slide, if (g.slideS > 0f) 1f else 0f, 14f, dt)
        fall = ease(fall, if (g.phase == RunPhase.Crashed) 1f else 0f, 6f, dt)
        val off = ((g.lane * RunGame.LANE_W - g.x) / RunGame.LANE_W).coerceIn(-1f, 1f)
        lean = ease(lean, if (moving) off else 0f, 12f, dt)
        write()
    }

    private fun write() {
        rot.fill(0f)
        val up = 1f - fall
        val ground = run * (1f - air) * (1f - slide) * up
        val a = air * up
        val s = slide * up
        val swing = sin(phi)
        set(root, PITCH, 0.12f * ground - 1.3f * s - 1.45f * fall)
        // Body faces +z and the camera sits behind it, so screen right is -x.
        set(root, ROLL, 0.2f * lean)
        set(root, YAW, -0.25f * lean - 0.08f * swing * ground)
        set(spineLow, PITCH, 0.25f * s)
        set(spineMid, PITCH, 0.25f * s)
        set(spineMid, YAW, 0.15f * swing * ground)
        set(spineTop, PITCH, 0.1f * ground + 0.2f * s + 0.1f * a)
        set(neck, PITCH, 0.25f * s)
        set(head, PITCH, -0.1f * ground)
        for (side in 0 until 2) {
            val sign = if (side == 0) 1f else -1f
            val p = if (side == 0) phi else phi + PI.toFloat()
            val lead = side == 0
            set(upperArm[side], ROLL, -0.62f * sign * up)
            set(
                upperArm[side], PITCH,
                0.75f * sign * swing * ground + (if (lead) 0.5f else -0.9f) * a + 0.6f * s,
            )
            set(lowerArm[side], PITCH, -(0.5f * ground + 0.4f * a + 0.2f * s))
            set(
                thigh[side], PITCH,
                (-0.25f - 0.7f * sin(p)) * ground + (if (lead) -1f else 0.2f) * a + (if (lead) -0.7f else -0.15f) * s,
            )
            set(
                shin[side], PITCH,
                (0.3f + 1.1f * (0.5f + 0.5f * cos(p + 0.6f))) * ground +
                    (if (lead) 1.3f else 0.9f) * a + (if (lead) 1.4f else 0.1f) * s,
            )
            set(foot[side], PITCH, 0.15f * sin(p) * ground)
        }
    }

    private fun set(bone: Int, axis: Int, v: Float) {
        rot[bone * 3 + axis] = v
    }

    private companion object {
        const val PITCH = 0
        const val YAW = 1
        const val ROLL = 2
        const val STRIDE_HZ = 1.3f
        const val STRIDE_HZ_PER_MS = 0.035f

        fun bone(body: TwinBody, name: String): Int =
            body.boneIndex(name).also { require(it >= 0) { "the run pose names a bone the asset lacks: $name" } }

        fun ease(from: Float, to: Float, rate: Float, dt: Float) = from + (to - from) * (1f - exp(-dt * rate))
    }
}
