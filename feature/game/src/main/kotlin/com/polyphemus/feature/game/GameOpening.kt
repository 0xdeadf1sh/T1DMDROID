package com.polyphemus.feature.game

import com.polyphemus.core.model.CarTuning
import com.polyphemus.core.model.GolfTuning
import com.polyphemus.ui.game.METRES_PER_MINUTE

/** Seconds of play a drop must leave ahead, at the fastest pace the game allows. */
internal const val MIN_PLAY_S = 60f

/** Shots a minute of golf holds: aim, flight and roll take about six seconds each. */
private const val GOLF_SHOTS_PER_MIN = 10f

/** Record loaded per minute of ground asked for: CGM gaps take time and give no ground. */
private const val HISTORY_SLACK = 3f

/** Camera opens this many view spans behind the drop, so the car lands inside the frame. */
private const val SEAT_LEAD_SPANS = 0.25f

/** The limiter is the top speed, so this is ground a minute flat out covers. */
internal fun drivePlayM(t: CarTuning): Float = t.maxWheelOmega * t.wheelRadius * MIN_PLAY_S

/** Every shot at full carry: the most ground a minute of golf can use. */
internal fun golfPlayM(t: GolfTuning): Float =
    t.maxLaunchSpeed * t.maxLaunchSpeed / t.gravity * GOLF_SHOTS_PER_MIN * (MIN_PLAY_S / 60f)

/** Epoch-ms the record is read from; the span lead keeps ground left of the opening view. */
internal fun historyFromMs(nowMs: Long, playM: Float, spanMinutes: Float): Long {
    val minutes = playM / METRES_PER_MINUTE * HISTORY_SLACK + spanMinutes * TRACK_LEAD_SPANS
    return nowMs - (minutes.toDouble() * 60_000.0).toLong()
}

/** World x of the drop and of the camera's opening left edge. */
internal class Opening(val dropX: Float, val seatX: Float)

internal fun GameScene.opening(playM: Float, spanMinutes: Float): Opening {
    val drop = track.dropLeaving(playM)
    val lead = track.map.worldXOfMinutes(spanMinutes) * SEAT_LEAD_SPANS
    return Opening(drop, (drop - lead).coerceAtLeast(0f))
}
