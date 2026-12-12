package com.polyphemus.feature.game

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.polyphemus.core.common.GameWorld
import com.polyphemus.core.model.AlertThresholds
import com.polyphemus.core.model.CarState
import com.polyphemus.core.model.CgmReading
import com.polyphemus.core.model.GamePropDensity
import com.polyphemus.core.model.PaintStroke
import com.polyphemus.core.model.RunState
import com.polyphemus.core.model.UnitSpace
import com.polyphemus.ui.game.GameTrack
import com.polyphemus.ui.game.PropSet
import com.polyphemus.ui.game.TrackTrace
import com.polyphemus.ui.game.WorldPaint
import com.polyphemus.ui.game.buildGameTrack
import com.polyphemus.ui.game.buildProps
import com.polyphemus.ui.game.buildWorldPaint
import com.polyphemus.ui.graph.buildGraphFrame
import com.polyphemus.ui.graph.buildPaintFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** Decimation lifted out: min/max envelope decimation orders extremes by time, not the data. */
private const val TRACK_MAX_POINTS = 1_000_000

/** Immutable; shared by the loop and the draw. */
internal class GameScene(
    val track: GameTrack,
    val paint: WorldPaint,
    /** The unit the trace was cut in, not the live setting. */
    val unit: UnitSpace,
    val tzOffsetMin: Int,
    val props: PropSet,
    /** Drive only: the course laid over [track]; props stand on its ground, not the trace's. */
    val course: DriveCourse? = null,
)

/** [readings] is the run's window: the chosen start day's midnight to the newest reading. */
internal suspend fun loadGameScene(
    readings: List<CgmReading>,
    strokes: List<PaintStroke>,
    unit: UnitSpace,
    kovatchevF: ((Double) -> Double)?,
    rangeMinMgdl: Int,
    rangeMaxMgdl: Int,
    thresholds: AlertThresholds? = null,
    propDensity: GamePropDensity = GamePropDensity.Sparse,
    /** Lays a drive course over the built track; null for golf. */
    courseOf: ((GameTrack) -> DriveCourse)? = null,
): GameScene = withContext(Dispatchers.Default) {
    val frame = buildGraphFrame(
        readings, unit, maxPoints = TRACK_MAX_POINTS,
        kovatchevFClinicalBatch = kovatchevF?.let { f -> { mgdl -> DoubleArray(mgdl.size) { f(mgdl[it]) } } },
    )
    val track = buildGameTrack(TrackTrace.of(frame), rangeMinMgdl, rangeMaxMgdl, kovatchevF)
    val paint = if (strokes.isEmpty() || !track.isPlayable) {
        WorldPaint.EMPTY
    } else {
        buildWorldPaint(buildPaintFrame(strokes), track)
    }
    val course = if (track.isPlayable) courseOf?.invoke(track) else null
    val ground = course?.track ?: track
    GameScene(track, paint, unit, frame.tzOffsetMin, buildProps(ground, readings, thresholds, propDensity), course)
}

/** Rebuilt at HUD_PERIOD_NS, never at frame rate: the one cell whose change recomposes anything. */
data class GameHud(
    val distanceM: Float,
    val run: RunState,
    val hold: GameHold?,
    /** Null until the run ends. */
    val summary: DriveSummary? = null,
) {
    companion object {
        val EMPTY = GameHud(0f, RunState.Running, null)
    }
}

/** Own holder, so the terminal card is the only composable that reads it. */
class HudState {
    var value by mutableStateOf(GameHud.EMPTY)
}

/** 4 Hz: the terminal card and exit confirm need nothing faster. */
private const val HUD_PERIOD_NS = 250_000_000L

private const val SMOKE_IDLE_HZ = 4f

private const val SMOKE_HZ = 26f

/** Used only modulo the puff count; wraps to keep the phase out of float's coarse range. */
private const val SMOKE_PHASE_WRAP = 1_048_576f

/** Runs on PolyphemusDispatchers.game, never inference/default; snapshot touched by commit/HUD. */
internal suspend fun runGameLoop(
    /** World x of the tap, not the track's origin. */
    dropAtX: Float,
    /** Once, on the game thread, after the first publish; caller keeps the chart up until then. */
    onFirstFrame: suspend () -> Unit,
    /** World x the camera opens on; the track's lead must sit outside the view, not shift it. */
    seatAtX: Float,
    world: GameWorld,
    bus: GameFrameBus,
    camera: GameCamera,
    zoom: GameZoom,
    controls: GameControls,
    viewport: GameViewport,
    gate: GamePauseGate,
    commands: GameCommands,
    hud: HudState,
    feel: FeelSink = FeelSink.None,
    pacer: FrameClockPacer = FrameClockPacer(),
    score: DriveScore? = null,
    fx: DriveFx? = null,
    course: DriveCourse? = null,
) {
    val trackLength = world.trackLength
    var placed = false
    var signalled = false
    var hudAtNs = 0L
    var lastPaused = false
    var presentNs = 0L
    // One frame behind the solver; zeroed on placement so a restart opens at rest.
    var lastSpeed = 0f
    // Zero of the progress bar; CarState.distanceM is a monotone furthest-reached, not a position.
    var seatX = 0f
    // Advanced on the SIMULATED timestep, so the trail stops with the car during a hold.
    var exhaustPhase = 0f

    /** Seated at or past the finish reads as complete rather than dividing by nothing. */
    fun progressOf(x: Float): Float {
        val span = trackLength - seatX
        if (!span.isFinite() || span <= 1e-3f) return 1f
        val p = (x - seatX) / span
        return if (p.isFinite()) p.coerceIn(0f, 1f) else 0f
    }

    fun pushHud(s: CarState, atNs: Long) {
        hudAtNs = atNs
        hud.value = GameHud(
            distanceM = s.distanceM,
            run = s.run,
            hold = gate.holds.primary,
            summary = if (s.run == RunState.Running) null else score?.summary(),
        )
    }
    // A terminal run is a hold: simulating it is sixty FFI round trips a second of a frozen frame.
    var terminal = false
    var simS = 0f

    while (coroutineContext.isActive) {
        val nowNs = withFrameNanos { it }
        if (!viewport.ready) {
            // A hold, so the pacer doesn't bank the first-measure wait into the opening frame.
            pacer.tick(nowNs, paused = true)
            continue
        }
        // Presentation time, apart from simulation time: opening animates while the solver is HELD.
        val presentDt = if (presentNs == 0L) 0f else ((nowNs - presentNs) * 1e-6f).coerceIn(0f, 100f)
        presentNs = nowNs
        // Placement is itself a hold: the frame it consumes is dropped rather than simulated.
        val placing = !placed || commands.reset
        if (placing) {
            // Opens on the chart's span, so the panel matches before and after Drive is tapped.
            zoom.seatAt(viewport.visibleWidthM)
            lastSpeed = 0f
        }
        // Read BEFORE opening: off last frame's state the loop would owe the caller a frame of sim.
        val animating = !gate.paused && presentDt > 0f
        if (animating) fx?.tick(presentDt / 1000f)
        // Last frame's speed: the view is sized before the solver runs.
        val viewW = if (animating) zoom.step(viewport.zoomedWidthM, lastSpeed, presentDt / 1000f) else zoom.spanM
        // Same factor on both axes — see `GameZoom.fov`; the car is true-scale.
        val viewH = viewport.worldHeightM * zoom.fov
        val opening = zoom.opening
        val paused = gate.paused || placing || terminal || opening
        val dtMs = pacer.tick(nowNs, paused)

        if (placing) {
            // Always resetAt, not only on a restart: state() leaves the car at the track origin.
            val s = world.resetAt(dropAtX)
            commands.reset = false
            terminal = s.run != RunState.Running
            // On the chart's viewport, not on the car: entering drive mode must not move the panel.
            seatX = s.x
            score?.start(s)
            fx?.start(s)
            camera.seatAt(seatAtX, s.y, viewH)
            publish(bus, s, controls, camera, viewW, viewH, zoom.carShown, zoom.liftM, exhaustPhase, progressOf(s.x), simS, score, fx, course)
            if (!signalled) {
                signalled = true
                onFirstFrame()
            }
            placed = true
            // At once, not at cadence: this dismisses the terminal card the instant Restart hits.
            pushHud(s, nowNs)
        } else if (dtMs > 0f) {
            simS += dtMs / 1000f
            // Ramp before stepping: a boolean step from rest lifts the nose at this thrust ratio.
            controls.ramp(dtMs / 1000f)
            val boost = score?.burn(controls.boostHeld, dtMs / 1000f) ?: 0f
            val s = world.step(dtMs, controls.throttle, controls.brake, boost)
            score?.observe(s, dtMs / 1000f, simS)
            camera.follow(s.x, s.y, s.vx, s.vy, viewW, viewH, trackLength, dtMs / 1000f)
            // Simulated frames only: on a 120 Hz panel half the callbacks carry no timestep.
            feel.frame(s)
            // After the frame's own cues: an award is the later sound when both land at once.
            fx?.observe(s, score, feel)
            publish(bus, s, controls, camera, viewW, viewH, zoom.carShown, zoom.liftM, exhaustPhase, progressOf(s.x), simS, score, fx, course)
            lastSpeed = s.vx
            exhaustPhase = (
                exhaustPhase + (dtMs / 1000f) * (SMOKE_IDLE_HZ + (SMOKE_HZ - SMOKE_IDLE_HZ) * s.throttleApplied)
                ) % SMOKE_PHASE_WRAP
            terminal = s.run != RunState.Running

            // Pause changes and the run ending must show at once; this is the last frame simulated.
            if (nowNs - hudAtNs >= HUD_PERIOD_NS || paused != lastPaused || terminal) {
                pushHud(s, nowNs)
            }
        } else if (opening && animating) {
            // Republish every frame; state() not step(): shown not driven; camera eases the span.
            val s = world.state()
            camera.follow(s.x, s.y, 0f, 0f, viewW, viewH, trackLength, presentDt / 1000f)
            publish(bus, s, controls, camera, viewW, viewH, zoom.carShown, zoom.liftM, exhaustPhase, progressOf(s.x), simS, score, fx, course)
        } else if (terminal && animating && fx != null && fx.playing) {
            // The solver is done; the frame is republished so the ending plays out over it.
            val s = world.state()
            publish(bus, s, controls, camera, viewW, viewH, zoom.carShown, zoom.liftM, exhaustPhase, progressOf(s.x), simS, score, fx, course)
        } else if (paused != lastPaused || (paused && gate.holds.primary != hud.value.hold)) {
            // The reason can change while the answer does not, and the banner names the reason.
            hud.value = hud.value.copy(hold = gate.holds.primary)
        }
        // The haptic layer is finite and re-armed, so ceasing to ask IS the stop; synth must know.
        if (paused) feel.hold()
        lastPaused = paused
    }
}

private fun publish(
    bus: GameFrameBus,
    s: CarState,
    controls: GameControls,
    camera: GameCamera,
    camWidthM: Float,
    camHeightM: Float,
    carShown: Boolean,
    carLiftM: Float,
    exhaustPhase: Float,
    progress: Float,
    simS: Float,
    score: DriveScore?,
    fx: DriveFx?,
    course: DriveCourse?,
) {
    val f = bus.back()
    f.set(
        s, controls.throttle, controls.brake, camera,
        camWidthM, camHeightM, carShown, carLiftM, exhaustPhase, progress,
    )
    f.simS = simS
    if (score != null) {
        f.score = score.score
        f.nitro = score.nitro
    }
    f.alert = if (course != null && s.run == RunState.Running) course.alertAhead(s.x) else 0
    fx?.write(f)
    bus.commit()
}

/** Plain memory: a restart is a press, not state composition has reason to observe. */
class GameCommands {
    @Volatile
    var reset = false
}
