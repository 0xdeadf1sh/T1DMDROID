package com.polyphemus.feature.game

import com.polyphemus.core.model.CarState
import com.polyphemus.core.model.RunState
import kotlin.math.exp
import kotlin.math.sin

/** Seconds awards keep adding into one pop-up before the next starts its own. */
private const val POP_MERGE_S = 0.35f

/** Touchdown intensity a landing must pass to move the camera; a crash always does. */
private const val SHAKE_FROM = 0.55f

/** Camera travel at full shake, world metres, and the seconds it takes to die to a third. */
private const val SHAKE_M = 1.6f
private const val SHAKE_TAU_S = 0.14f
private const val SHAKE_FLOOR = 0.03f

/** Seconds the loop keeps publishing after a run ends, so the finish can play out. */
internal const val CELEBRATE_S = 2.2f

/** Game thread only: what the screen answers a run's events with, written into each frame. */
internal class DriveFx(private val motion: Boolean = true) {
    private var fxS = 0f
    private var popPoints = 0
    private var popAtS = Float.NaN
    private var dustAtS = Float.NaN
    private var dustK = 0f
    private var burstAtS = Float.NaN
    private var burstX = 0f
    private var burstY = 0f
    private var endAtS = Float.NaN
    private var shake = 0f
    private var airborne = false
    private var run = RunState.Running

    /** True while an ended run still has something moving on screen. */
    val playing: Boolean get() = !endAtS.isNaN() && fxS - endAtS < CELEBRATE_S

    fun start(s: CarState) {
        popPoints = 0
        popAtS = Float.NaN
        dustAtS = Float.NaN
        burstAtS = Float.NaN
        endAtS = Float.NaN
        shake = 0f
        airborne = s.airborne
        run = s.run
    }

    /** Presentation time: called on every animating frame, simulated or not. */
    fun tick(dtS: Float) {
        fxS += dtS
        shake *= exp(-dtS / SHAKE_TAU_S)
    }

    fun observe(s: CarState, score: DriveScore?, feel: FeelSink) {
        if (run == RunState.Running && s.run != RunState.Running) {
            endAtS = fxS
            if (s.run == RunState.Crashed) shake = 1f
        }
        run = s.run
        if (airborne && !s.airborne && s.run != RunState.Crashed) {
            val k = FeelTracker.impactIntensity(s.impactImpulse)
            dustAtS = fxS
            dustK = k
            if (k > SHAKE_FROM && k > shake) shake = k
        }
        airborne = s.airborne

        if (s.launched) feel.launch()
        if (score == null || score.event == ScoreEvent.None) return
        val event = score.event
        if (score.eventPoints > 0) {
            val merges = !popAtS.isNaN() && fxS - popAtS < POP_MERGE_S
            popPoints = if (merges) popPoints + score.eventPoints else score.eventPoints
            popAtS = fxS
        }
        if (event == ScoreEvent.Finish) {
            burstAtS = fxS
            burstX = s.x
            burstY = s.y
        }
        feel.award(event)
    }

    /** After [CarFrame.set]: the shake is a camera offset, so it rides on what the camera chose. */
    fun write(f: CarFrame) {
        f.fxS = fxS
        f.popPoints = popPoints
        f.popAtS = popAtS
        f.dustAtS = dustAtS
        f.dustK = dustK
        f.burstAtS = burstAtS
        f.burstX = burstX
        f.burstY = burstY
        if (motion && shake > SHAKE_FLOOR) {
            f.camLeft += SHAKE_M * shake * sin(fxS * 71f)
            f.camBottom += SHAKE_M * 0.6f * shake * sin(fxS * 93f + 1.3f)
        }
    }
}
