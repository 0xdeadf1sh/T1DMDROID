package com.t1dm.feature.twin

import java.util.Random
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** [Intro] is the camera's fly-in; [Countdown] precedes every run and resume. */
enum class RunPhase { Intro, Countdown, Running, Paused, Crashed }

enum class RunInput { Left, Right, Jump, Slide, Tap, Pause }

/** What the screen answers with sound, haptics and particles; [Bump] is a lane change refused. */
enum class RunEvent { Count, Go, Lane, Bump, Jump, Land, Slide, Pickup, Crash, Milestone }

/** [Low] is jumped, [High] is slid under, [Wall] is dodged. */
enum class Barrier { Low, High, Wall }

/** [lane] -1..1, screen left to right; [z] metres along the track. */
internal class RunObstacle(val z: Float, val lane: Int, val kind: Barrier)

internal class RunPickup(val z: Float, val lane: Int, val y: Float) {
    var taken = false
}

/** [count] is the countdown's number while [phase] is [RunPhase.Countdown]. */
data class RunHud(val phase: RunPhase, val score: Int, val pickups: Int, val count: Int)

/** The endless runner's rules; metres and seconds, fixed [TICK_S] steps, one thread. */
internal class RunGame(seed: Long) {
    var phase = RunPhase.Intro
        private set

    /** Seconds in [phase]. */
    var phaseS = 0f
        private set
    var count = COUNTS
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

    /** Appended as they happen; the reader clears it. */
    val events = ArrayList<RunEvent>()
    val score: Int get() = dist.toInt() + pickups * PICKUP_SCORE
    val airborne: Boolean get() = y > 0f || vy > 0f

    /** 0 to 1 over the fly-in, 1 from then on. */
    val intro: Float get() = if (phase == RunPhase.Intro) min(phaseS / INTRO_S, 1f) else 1f

    private val rng = Random(seed)
    private var vy = 0f
    private var slideQueued = false
    private var nextRowZ = FIRST_ROW_M
    private var nextMilestone = MILESTONE_M
    private var acc = 0f
    private var countStep = COUNT_S

    fun hud() = RunHud(phase, score, pickups, count)

    fun input(i: RunInput) {
        when (phase) {
            RunPhase.Intro -> Unit
            RunPhase.Countdown -> if (i == RunInput.Pause) enter(RunPhase.Paused)
            RunPhase.Paused -> if (i != RunInput.Pause) countdown(RETRY_COUNT_S)
            RunPhase.Crashed -> if (i == RunInput.Tap && phaseS >= RETRY_LOCK_S) {
                reset()
                countdown(RETRY_COUNT_S)
            }
            RunPhase.Running -> if (i == RunInput.Pause) enter(RunPhase.Paused) else move(i)
        }
    }

    private fun enter(p: RunPhase) {
        phase = p
        phaseS = 0f
    }

    private fun countdown(step: Float) {
        enter(RunPhase.Countdown)
        countStep = step
        count = COUNTS
        events += RunEvent.Count
    }

    private fun move(i: RunInput) {
        when (i) {
            RunInput.Left, RunInput.Right -> {
                val to = (lane + if (i == RunInput.Left) -1 else 1).coerceIn(-1, 1)
                events += if (to == lane) RunEvent.Bump else RunEvent.Lane
                lane = to
            }
            RunInput.Jump -> if (!airborne) {
                vy = JUMP_V
                slideS = 0f
                events += RunEvent.Jump
            }
            RunInput.Slide -> if (airborne) {
                vy = min(vy, -DIVE_V)
                slideQueued = true
            } else {
                slideS = SLIDE_S
                events += RunEvent.Slide
            }
            RunInput.Tap, RunInput.Pause -> Unit
        }
    }

    /** Wall-clock [dt]; a stall is capped, never caught up. */
    fun advance(dt: Float) {
        phaseS += dt
        when (phase) {
            RunPhase.Intro -> if (phaseS >= INTRO_S) countdown(COUNT_S)
            RunPhase.Countdown -> {
                val n = COUNTS - (phaseS / countStep).toInt()
                if (n <= 0) {
                    enter(RunPhase.Running)
                    events += RunEvent.Go
                } else if (n != count) {
                    count = n
                    events += RunEvent.Count
                }
            }
            RunPhase.Running -> {
                acc = min(acc + dt, MAX_CATCHUP_S)
                while (acc >= TICK_S && phase == RunPhase.Running) {
                    acc -= TICK_S
                    tick()
                }
            }
            RunPhase.Paused, RunPhase.Crashed -> Unit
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
                events += RunEvent.Land
                if (slideQueued) {
                    slideS = SLIDE_S
                    events += RunEvent.Slide
                }
                slideQueued = false
            }
        }
        if (slideS > 0f) slideS = max(0f, slideS - h)
        if (dist >= nextMilestone) {
            nextMilestone += MILESTONE_M
            events += RunEvent.Milestone
        }
        while (nextRowZ < dist + AHEAD_M) spawnRow()
        while (obstacles.isNotEmpty() && obstacles[0].z < dist - BEHIND_M) obstacles.removeAt(0)
        while (items.isNotEmpty() && items[0].z < dist - BEHIND_M) items.removeAt(0)
        collect()
        if (hit()) {
            enter(RunPhase.Crashed)
            events += RunEvent.Crash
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
            events += RunEvent.Pickup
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
        nextMilestone = MILESTONE_M
        obstacles.clear()
        items.clear()
    }

    companion object {
        const val TICK_S = 1f / 120f
        const val MAX_CATCHUP_S = 0.1f
        const val INTRO_S = 2f
        const val COUNTS = 3
        const val COUNT_S = 0.55f
        const val RETRY_COUNT_S = 0.3f
        const val LANE_W = 1.5f
        const val START_SPEED = 16f
        const val MAX_SPEED = 40f
        const val ACCEL = 0.4f
        const val LANE_RATE = 14f
        const val GRAVITY = 38f
        const val JUMP_V = 10f
        const val DIVE_V = 16f
        const val SLIDE_S = 0.6f
        const val RETRY_LOCK_S = 0.6f
        const val PICKUP_SCORE = 10
        const val MILESTONE_M = 500f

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
        const val PICKUP_LEAD_M = 5f
        const val PICKUP_STEP_M = 4f
        const val FIRST_ROW_M = 50f
        const val MIN_GAP_M = 16f
        const val REACT_S = 0.8f
        const val AHEAD_M = 260f
        const val BEHIND_M = 10f
        const val NEAR_M = 4f

        fun halfDepth(kind: Barrier) = when (kind) {
            Barrier.Low -> 0.2f
            Barrier.High -> 0.15f
            Barrier.Wall -> 1f
        }
    }
}
