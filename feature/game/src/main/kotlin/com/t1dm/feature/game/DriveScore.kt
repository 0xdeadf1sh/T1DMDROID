package com.t1dm.feature.game

import com.t1dm.core.model.CarState
import com.t1dm.core.model.RunState
import kotlin.math.PI
import kotlin.math.abs

private const val TAU = (2.0 * PI).toFloat()

/** Points: a metre, a gem, a full rotation, a second in the air past [AIR_MIN_S], the finish. */
internal const val GEM_POINTS = 50
internal const val FLIP_POINTS = 400
internal const val AIR_POINTS_PER_S = 40f
internal const val FINISH_POINTS = 500

/** Shorter hops are suspension, not a jump. */
internal const val AIR_MIN_S = 0.5f

/** Radians a rotation may fall short by and still count: the wheels meet the ground early. */
private const val FLIP_SLACK_RAD = 0.7f

/** A gem is taken inside this box about the chassis centre; the car is 28 m long. */
private const val TAKE_HALF_W_M = 16f
private const val TAKE_HALF_H_M = 10f

/** Shares of the gems on the run that earn the second and third star. */
private const val STAR2_SHARE = 0.5f
private const val STAR3_SHARE = 0.8f

/** Shortest run a best is kept for: under it one gem line decides the rate. */
internal const val RATED_MIN_M = 300f

/** What the end card reads out; built once, when the run ends. */
data class DriveSummary(
    val score: Int,
    val gems: Int,
    val gemTotal: Int,
    val flips: Int,
    val bestAirS: Float,
    val stars: Int,
    /** Points per kilometre driven, finish bonus left out; 0 for a run too short to rate. */
    val perKm: Int,
)

/** What one frame added, for the screen to answer; reused in place. */
internal enum class ScoreEvent { None, Gem, Air, Flip, Finish }

/** Game thread only. Scored on the car's motion alone; the trace's values are never read. */
internal class DriveScore(private val pickups: PickupField) {
    var score = 0
        private set
    var gems = 0
        private set
    var gemTotal = 0
        private set
    var flips = 0
        private set
    var bestAirS = 0f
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
    private var distanceM = 0f

    fun start(s: CarState) {
        pickups.reset()
        // Gems behind the bonnet at the drop are not on this run.
        cursor = pickups.firstFrom(s.x + TAKE_HALF_W_M)
        gemTotal = pickups.size - cursor
        score = 0
        gems = 0
        flips = 0
        bestAirS = 0f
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
        val stars = if (!finished) {
            0
        } else {
            1 + (if (gems >= gemTotal * STAR2_SHARE) 1 else 0) + (if (gems >= gemTotal * STAR3_SHARE) 1 else 0)
        }
        val earned = score - (if (finished) FINISH_POINTS else 0)
        val perKm = if (distanceM < RATED_MIN_M) 0 else (earned * 1000f / distanceM).toInt()
        return DriveSummary(score, gems, gemTotal, flips, bestAirS, stars, perKm)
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
        val xs = pickups.xs
        // Gems the car has wholly passed leave the window for good: x never needs them again.
        while (cursor < xs.size && xs[cursor] < s.x - TAKE_HALF_W_M * 4f) cursor++
        var i = cursor
        while (i < xs.size && xs[i] <= s.x + TAKE_HALF_W_M) {
            if (pickups.takenAtS[i].isNaN() &&
                abs(xs[i] - s.x) <= TAKE_HALF_W_M && abs(pickups.ys[i] - s.y) <= TAKE_HALF_H_M
            ) {
                pickups.takenAtS[i] = simS
                gems++
                award(ScoreEvent.Gem, GEM_POINTS)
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
