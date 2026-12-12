package com.polyphemus.core.common

import com.polyphemus.core.model.BallState
import com.polyphemus.core.model.GolfCup

/** Refcounted, freed by a JVM Cleaner; leaks until GC unless held in remember{} and closed. */
interface GolfWorld : AutoCloseable {
    /** x of the last heightfield sample; a trailing dropout puts it PAST [cup]`.x1`, the rim. */
    val trackLength: Float

    /** Geometry the hole is drawn from; fixed at construction. */
    val cup: GolfCup

    /** [dtMs] wall-clock, fixed 1/120s ticks, surplus dropped. */
    fun step(dtMs: Float): BallState

    /** The current frame without advancing. */
    fun state(): BallState

    /** Ignored unless the ball is at rest and the round is still playing; speed is capped. */
    fun shoot(vx: Float, vy: Float): BallState

    /** First solid ground at or after [x] (world metres), scorecard back to zero. */
    fun teeAt(x: Float): BallState

    /** Replays the same hole from the tee this round started at. */
    fun reset(): BallState
}
