package com.polyphemus.feature.game

import com.polyphemus.core.model.CarState
import com.polyphemus.core.model.RunState
import kotlin.math.PI
import kotlin.math.abs

private const val TAU = (2.0 * PI).toFloat()

/** Points: a metre, a chasm cleared, a full rotation, a second in the air past [AIR_MIN_S]. */
internal const val JUMP_POINTS = 300
internal const val FLIP_POINTS = 400
internal const val AIR_POINTS_PER_S = 40f
internal const val FINISH_POINTS = 500

/** Shorter hops are suspension, not a jump. */
internal const val AIR_MIN_S = 0.5f

/** Radians a rotation may fall short by and still count: the wheels meet the ground early. */
private const val FLIP_SLACK_RAD = 0.7f

/** A canister is taken inside this box about the chassis centre; the car is 28 m long. */
private const val TAKE_HALF_W_M = 16f
private const val TAKE_HALF_H_M = 10f

/** A chasm counts as cleared once the car is this far past its far lip, still running. */
private const val CLEAR_PAST_M = 20f

/** Shares of the run's chasms that earn the second and third star. */
private const val STAR2_SHARE = 0.5f
private const val STAR3_SHARE = 0.8f

/** A full tank burns in this many seconds. */
private const val NITRO_BURN_S = 2.5f

/** Shortest run a best is kept for: under it one jump decides the rate. */
internal const val RATED_MIN_M = 300f

/** What the end card reads out; built once, when the run ends. */
data class DriveSummary(
    val score: Int,
    val jumps: Int,
    val jumpTotal: Int,
    val flips: Int,
    val bestAirS: Float,
    val stars: Int,
    /** Points per kilometre driven, finish bonus left out; 0 for a run too short to rate. */
    val perKm: Int,
)

/** What one frame added, for the screen to answer; reused in place. */
internal enum class ScoreEvent { None, Nitro, Jump, Air, Flip, Finish }

/** Game thread only. Scored on the car's motion alone; the trace's values are never read. */
internal class DriveScore(
    private val canisters: PickupField,
    /** Far lips of the course's chasms, ascending. */
    private val chasmEnds: FloatArray = FloatArray(0),
) {
    var score = 0
        private set
    var jumps = 0
        private set
    var jumpTotal = 0
        private set
    var flips = 0
        private set
    var bestAirS = 0f
        private set

    /** Nitro in the tank, [0, 1]. */
    var nitro = 0f
        private set

    /** This frame's award, if any: the latest kind, and everything the frame paid. */
    var event = ScoreEvent.None
        private set
    var eventPoints = 0
        private set

    /** Seconds in the air, live; 0 on the ground. */
    var airS = 0f
        private set

    private var bonus = 0
    private var spin = 0f
    private var lastAngle = 0f
    private var airborne = false
    private var run = RunState.Running
    private var cursor = 0
    private var chasm = 0
    private var distanceM = 0f

    fun start(s: CarState) {
        canisters.reset()
        // Canisters behind the bonnet at the drop are not on this run.
        cursor = canisters.firstFrom(s.x + TAKE_HALF_W_M)
        chasm = firstAtOrAfter(chasmEnds, s.x)
        jumpTotal = chasmEnds.size - chasm
        score = 0
        jumps = 0
        flips = 0
        bestAirS = 0f
        nitro = 0f
        bonus = 0
        spin = 0f
        airS = 0f
        lastAngle = s.angle
        airborne = s.airborne
        run = s.run
        distanceM = 0f
        event = ScoreEvent.None
        eventPoints = 0
    }

    /** Burns the tank while [held]; the boost for this step, 0 when empty. Game thread only. */
    fun burn(held: Boolean, dtS: Float): Float {
        if (!held || nitro <= 0f || run != RunState.Running || dtS <= 0f) return 0f
        nitro = (nitro - dtS / NITRO_BURN_S).coerceAtLeast(0f)
        return 1f
    }

    fun observe(s: CarState, dtS: Float, simS: Float) {
        event = ScoreEvent.None
        eventPoints = 0
        if (run != RunState.Running) return

        if (s.run == RunState.Crashed) {
            // A crash pays for nothing still in the air.
            run = s.run
            airS = 0f
            return
        }

        take(s, simS)
        while (chasm < chasmEnds.size && s.x >= chasmEnds[chasm] + CLEAR_PAST_M) {
            chasm++
            jumps++
            award(ScoreEvent.Jump, JUMP_POINTS)
        }

        var d = s.angle - lastAngle
        if (d > PI) d -= TAU else if (d < -PI) d += TAU
        lastAngle = s.angle
        if (s.airborne) {
            airS += dtS
            if (airborne) spin += d
        } else if (airborne) {
            land()
        }
        airborne = s.airborne

        distanceM = s.distanceM
        if (s.run == RunState.Finished) {
            run = s.run
            award(ScoreEvent.Finish, FINISH_POINTS)
        }
        score = distanceM.toInt() + bonus
    }

    fun summary(): DriveSummary {
        val finished = run == RunState.Finished
        val stars = when {
            !finished -> 0
            jumpTotal == 0 -> 3
            else -> 1 + (if (jumps >= jumpTotal * STAR2_SHARE) 1 else 0) + (if (jumps >= jumpTotal * STAR3_SHARE) 1 else 0)
        }
        val earned = score - (if (finished) FINISH_POINTS else 0)
        val perKm = if (distanceM < RATED_MIN_M) 0 else (earned * 1000f / distanceM).toInt()
        return DriveSummary(score, jumps, jumpTotal, flips, bestAirS, stars, perKm)
    }

    private fun land() {
        if (airS >= AIR_MIN_S) {
            if (airS > bestAirS) bestAirS = airS
            award(ScoreEvent.Air, ((airS - AIR_MIN_S) * AIR_POINTS_PER_S).toInt())
        }
        val turns = ((abs(spin) + FLIP_SLACK_RAD) / TAU).toInt()
        if (turns > 0) {
            flips += turns
            award(ScoreEvent.Flip, turns * FLIP_POINTS)
        }
        airS = 0f
        spin = 0f
    }

    private fun take(s: CarState, simS: Float) {
        val xs = canisters.xs
        // Canisters the car has wholly passed leave the window for good: x never needs them again.
        while (cursor < xs.size && xs[cursor] < s.x - TAKE_HALF_W_M * 4f) cursor++
        var i = cursor
        while (i < xs.size && xs[i] <= s.x + TAKE_HALF_W_M) {
            if (canisters.takenAtS[i].isNaN() &&
                abs(xs[i] - s.x) <= TAKE_HALF_W_M && abs(canisters.ys[i] - s.y) <= TAKE_HALF_H_M
            ) {
                canisters.takenAtS[i] = simS
                nitro = (nitro + CANISTER_FILL).coerceAtMost(1f)
                award(ScoreEvent.Nitro, 0)
            }
            i++
        }
    }

    private fun award(what: ScoreEvent, points: Int) {
        bonus += points
        event = what
        eventPoints += points
    }
}
