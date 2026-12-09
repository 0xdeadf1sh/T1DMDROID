package com.t1dm.feature.twin

import java.util.Random
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class RunPhase { Ready, Running, Paused, Crashed }

enum class RunInput { Left, Right, Jump, Slide, Tap, Pause }

/** [Low] is jumped, [High] is slid under, [Wall] is dodged. */
enum class Barrier { Low, High, Wall }

/** [lane] -1..1, screen left to right; [z] metres along the track. */
internal class RunObstacle(val z: Float, val lane: Int, val kind: Barrier)

internal class RunPickup(val z: Float, val lane: Int, val y: Float) {
    var taken = false
}

data class RunHud(val phase: RunPhase, val score: Int, val pickups: Int)

/** The endless runner's rules; metres and seconds, fixed [TICK_S] steps, one thread. */
internal class RunGame(seed: Long) {
    var phase = RunPhase.Ready
        private set
    var dist = 0f
        private set
    var speed = START_SPEED
        private set
    var lane = 0
        private set

    /** Sideways position, easing to [lane] × [LANE_W]. */
    var x = 0f
        private set

    /** Feet above the ground. */
    var y = 0f
        private set
    var slideS = 0f
        private set
    var pickups = 0
        private set
    val obstacles = ArrayList<RunObstacle>()
    val items = ArrayList<RunPickup>()
    val score: Int get() = dist.toInt() + pickups * PICKUP_SCORE
    val airborne: Boolean get() = y > 0f || vy > 0f

    private val rng = Random(seed)
    private var vy = 0f
    private var slideQueued = false
    private var nextRowZ = FIRST_ROW_M
    private var acc = 0f
    private var crashedS = 0f

    fun hud() = RunHud(phase, score, pickups)

    fun input(i: RunInput) {
        when (phase) {
            RunPhase.Crashed -> if (i == RunInput.Tap && crashedS >= RETRY_LOCK_S) {
                reset()
                phase = RunPhase.Running
            }
            RunPhase.Ready, RunPhase.Paused -> if (i != RunInput.Pause) {
                phase = RunPhase.Running
                move(i)
            }
            RunPhase.Running -> if (i == RunInput.Pause) phase = RunPhase.Paused else move(i)
        }
    }

    private fun move(i: RunInput) {
        when (i) {
            RunInput.Left -> lane = max(-1, lane - 1)
            RunInput.Right -> lane = min(1, lane + 1)
            RunInput.Jump -> if (!airborne) {
                vy = JUMP_V
                slideS = 0f
            }
            RunInput.Slide -> if (airborne) {
                vy = min(vy, -DIVE_V)
                slideQueued = true
            } else {
                slideS = SLIDE_S
            }
            RunInput.Tap, RunInput.Pause -> Unit
        }
    }

    /** Wall-clock [dt]; a stall is capped, never caught up. */
    fun advance(dt: Float) {
        if (phase == RunPhase.Crashed) crashedS += dt
        if (phase != RunPhase.Running) return
        acc = min(acc + dt, MAX_CATCHUP_S)
        while (acc >= TICK_S && phase == RunPhase.Running) {
            acc -= TICK_S
            tick()
        }
    }

    private fun tick() {
        val h = TICK_S
        speed = min(MAX_SPEED, speed + ACCEL * h)
        dist += speed * h
        val dx = lane * LANE_W - x
        x += dx.coerceIn(-LANE_RATE * h, LANE_RATE * h)
        if (airborne) {
            vy -= GRAVITY * h
            y += vy * h
            if (y <= 0f) {
                y = 0f
                vy = 0f
                if (slideQueued) slideS = SLIDE_S
                slideQueued = false
            }
        }
        if (slideS > 0f) slideS = max(0f, slideS - h)
        while (nextRowZ < dist + AHEAD_M) spawnRow()
        while (obstacles.isNotEmpty() && obstacles[0].z < dist - BEHIND_M) obstacles.removeAt(0)
        while (items.isNotEmpty() && items[0].z < dist - BEHIND_M) items.removeAt(0)
        collect()
        if (hit()) {
            phase = RunPhase.Crashed
            crashedS = 0f
        }
    }

    private fun hit(): Boolean {
        for (o in obstacles) {
            if (o.z - dist > NEAR_M) break
            if (abs(o.z - dist) > halfDepth(o.kind) + BODY_HALF_DEPTH) continue
            if (abs(x - o.lane * LANE_W) >= HIT_HALF_W) continue
            val struck = when (o.kind) {
                Barrier.Low -> y < LOW_H
                Barrier.High -> slideS <= 0f
                Barrier.Wall -> true
            }
            if (struck) return true
        }
        return false
    }

    private fun collect() {
        for (p in items) {
            if (p.z - dist > NEAR_M) break
            if (p.taken || abs(p.z - dist) > PICKUP_REACH) continue
            if (abs(x - p.lane * LANE_W) > PICKUP_REACH || abs(y + BODY_MID - p.y) > PICKUP_REACH) continue
            p.taken = true
            pickups++
        }
    }

    /** One barrier row and its pickups; at least one lane is never a [Barrier.Wall]. */
    private fun spawnRow() {
        val z = nextRowZ
        val kinds = arrayOfNulls<Barrier>(3)
        for (l in 0 until 3) {
            val r = rng.nextFloat()
            kinds[l] = when {
                r < 0.35f -> null
                r < 0.60f -> Barrier.Low
                r < 0.80f -> Barrier.High
                else -> Barrier.Wall
            }
        }
        if (kinds.all { it == Barrier.Wall }) kinds[rng.nextInt(3)] = null
        for (l in 0 until 3) kinds[l]?.let { obstacles += RunObstacle(z, l - 1, it) }
        val gap = max(MIN_GAP_M, speed * REACT_S) * (1f + rng.nextFloat() * 0.5f)
        if (rng.nextFloat() < PICKUP_CHANCE) {
            val open = (0 until 3).filter { kinds[it] != Barrier.Wall }
            val l = open[rng.nextInt(open.size)]
            if (kinds[l] == Barrier.Low) items += RunPickup(z, l - 1, PICKUP_ARC_Y)
            var pz = z + PICKUP_LEAD_M
            while (pz <= z + gap - PICKUP_LEAD_M && pz <= z + PICKUP_LEAD_M + PICKUP_STEP_M * 4) {
                items += RunPickup(pz, l - 1, PICKUP_Y)
                pz += PICKUP_STEP_M
            }
        }
        nextRowZ = z + gap
    }

    private fun reset() {
        dist = 0f
        speed = START_SPEED
        lane = 0
        x = 0f
        y = 0f
        vy = 0f
        slideS = 0f
        slideQueued = false
        pickups = 0
        acc = 0f
        nextRowZ = FIRST_ROW_M
        obstacles.clear()
        items.clear()
    }

    companion object {
        const val TICK_S = 1f / 120f
        const val MAX_CATCHUP_S = 0.1f
        const val LANE_W = 1.5f
        const val START_SPEED = 9f
        const val MAX_SPEED = 22f
        const val ACCEL = 0.12f
        const val LANE_RATE = 9f
        const val GRAVITY = 30f
        const val JUMP_V = 8.8f
        const val DIVE_V = 14f
        const val SLIDE_S = 0.7f
        const val RETRY_LOCK_S = 0.5f
        const val PICKUP_SCORE = 10

        /** Feet this high clear a [Barrier.Low]. */
        const val LOW_H = 0.6f
        const val HIGH_BASE = 1.05f
        const val HIGH_BAR_H = 0.5f
        const val WALL_H = 2.6f
        const val BARRIER_HALF_W = 0.65f
        const val HIT_HALF_W = 0.8f
        const val BODY_HALF_DEPTH = 0.25f
        const val BODY_MID = 0.9f
        const val PICKUP_Y = 0.8f
        const val PICKUP_ARC_Y = 1.9f
        const val PICKUP_REACH = 0.7f
        const val PICKUP_CHANCE = 0.7f
        const val PICKUP_LEAD_M = 3f
        const val PICKUP_STEP_M = 2f
        const val FIRST_ROW_M = 30f
        const val MIN_GAP_M = 14f
        const val REACT_S = 1f
        const val AHEAD_M = 120f
        const val BEHIND_M = 10f
        const val NEAR_M = 4f

        fun halfDepth(kind: Barrier) = when (kind) {
            Barrier.Low -> 0.2f
            Barrier.High -> 0.15f
            Barrier.Wall -> 1f
        }
    }
}
