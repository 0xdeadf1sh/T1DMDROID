package com.polyphemus.feature.game

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.polyphemus.core.common.GolfWorld
import com.polyphemus.core.model.BallState
import com.polyphemus.core.model.GolfRun
import com.polyphemus.ui.game.GameTrack
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.hypot

/** Rebuilt at HUD_PERIOD_NS, never at frame rate: the one cell whose change recomposes anything. */
data class GolfHud(
    val strokes: Int,
    val penalties: Int,
    val run: GolfRun,
    val hold: GameHold?,
    /** 0 when the hole has none. */
    val par: Int = 0,
) {
    /** What the end card reads out: a penalty costs a stroke. */
    val score: Int get() = strokes + penalties

    /** 3 under par, 2 at it, 1 within two over; 0 past that or with no par to rate against. */
    val stars: Int
        get() = when {
            par <= 0 || run == GolfRun.Playing -> 0
            score < par -> 3
            score == par -> 2
            score <= par + 2 -> 1
            else -> 0
        }

    companion object {
        val EMPTY = GolfHud(0, 0, GolfRun.Playing, null)
    }
}

/** Own holder, so the card is the only composable that reads it. */
class GolfHudState {
    var value by mutableStateOf(GolfHud.EMPTY)
}

/** A par shot's reach in `v²/g`: `carry_probe` has a full 45° shot carry 1.17 and roll 0.80. */
private const val PAR_REACH = 1.35f

/** Shots to cover [distanceM] at par pace, plus the one that holes it; 0 when either is unknown. */
internal fun golfPar(distanceM: Float, carryM: Float): Int {
    if (!(distanceM > 0f) || !(carryM > 0f)) return 0
    val shots = ceil(distanceM / (carryM * PAR_REACH))
    return if (shots.isFinite()) shots.toInt().coerceIn(1, 998) + 1 else 0
}

/** The ball's last positions, newest last; loop-written, draw-read, plain memory. */
internal class BallTrail {
    val xs = FloatArray(TRAIL_POINTS)
    val ys = FloatArray(TRAIL_POINTS)

    /** Slot the next point goes in, and how many are live. */
    @Volatile
    var head = 0

    @Volatile
    var count = 0

    fun push(x: Float, y: Float) {
        xs[head] = x
        ys[head] = y
        head = (head + 1) % TRAIL_POINTS
        if (count < TRAIL_POINTS) count++
    }

    fun clear() {
        count = 0
    }

    companion object {
        const val TRAIL_POINTS = 16
    }
}

/** 4 Hz: the end card and exit confirm need nothing faster. */
private const val HUD_PERIOD_NS = 250_000_000L

/** Seconds a splash ring stays on the panel after the ball is lost. */
private const val SPLASH_LIFE_S = 1.1f

/** Runs on PolyphemusDispatchers.game, never inference/default; snapshot touched by commit/HUD. */
internal suspend fun runGolfLoop(
    /** World x of the tap: where the ball is teed, not the track's origin. */
    teeAtX: Float,
    /** Once, on the game thread, after the first publish; caller keeps the chart up until then. */
    onFirstFrame: suspend () -> Unit,
    /** World x the camera opens on; the track's lead must sit outside the view, not shift it. */
    seatAtX: Float,
    world: GolfWorld,
    track: GameTrack,
    bus: GolfFrameBus,
    camera: GameCamera,
    zoom: GameZoom,
    controls: GolfControls,
    viewport: GameViewport,
    gate: GamePauseGate,
    commands: GolfCommands,
    hud: GolfHudState,
    feel: GolfFeelSink = GolfFeelSink.None,
    /** Advanced on the frame it is published with; null leaves the figure undrawn. */
    golfer: Golfer? = null,
    pacer: FrameClockPacer = FrameClockPacer(),
    /** A full-power 45° shot's carry, `v²/g`; 0 leaves the hole without a par. */
    carryM: Float = 0f,
    trail: BallTrail? = null,
) {
    val cup = world.cup
    var par = 0
    // Bound once: a method reference is an allocation, and this one is taken every frame.
    val groundAt: (Float) -> Float = track::groundAt
    var placed = false
    var signalled = false
    var hudAtNs = 0L
    var lastPaused = false
    var presentNs = 0L
    // One frame behind the solver; zeroed on placement so a restart opens at rest.
    var lastSpeed = 0f
    var teeX = 0f
    var teeY = 0f
    var penalties = 0
    var splashX = 0f
    var splashY = 0f
    var splash = 0f
    // Presentation seconds, and the one the ball dropped at: the ending outlives the solver.
    var fxS = 0f
    var burstAtS = Float.NaN

    /** Teed at or past the lip reads as complete rather than dividing by nothing. */
    fun progressOf(x: Float): Float {
        val span = cup.x1 - teeX
        if (!span.isFinite() || span <= 1e-3f) return 1f
        val p = (x - teeX) / span
        return if (p.isFinite()) p.coerceIn(0f, 1f) else 0f
    }

    fun pushHud(s: BallState, atNs: Long) {
        hudAtNs = atNs
        hud.value = GolfHud(
            strokes = s.strokes,
            penalties = s.penalties,
            run = s.run,
            hold = gate.holds.primary,
            par = par,
        )
    }

    var simS = 0f
    // A released shot waits for the downswing to reach the ball; the figure swings first.
    var pendingShot = 0L
    var pendingS = 0f
    fun publish(s: BallState, viewW: Float, viewH: Float, dtS: Float, placing: Boolean) {
        val f = bus.back()
        f.set(
            s, camera, viewW, viewH, zoom.carShown, zoom.liftM, controls,
            teeX, teeY, splashX, splashY, splash, progressOf(s.x),
        )
        simS += dtS
        f.simS = simS
        f.shotPending = pendingShot != 0L
        f.fxS = fxS
        f.burstAtS = burstAtS
        f.burstX = (cup.x0 + cup.x1) * 0.5f
        f.burstY = cup.rimY
        // After the set, before the commit: the figure reads the frame it is published on.
        if (golfer != null) {
            val pxX = (viewport.widthPx - viewport.plotInsetPx).coerceAtLeast(1f) / viewW.coerceAtLeast(1e-3f)
            if (placing) golfer.place(f, groundAt, pxX) else golfer.advance(f, golfer.pullOf(f), dtS, groundAt, pxX)
        }
        bus.commit()
    }
    // A holed round is a hold: simulating it is sixty FFI round trips a second of a frozen frame.
    var terminal = false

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
            // Opens on the chart's span, so the panel matches before and after Golf is tapped.
            zoom.seatAt(viewport.visibleWidthM)
            lastSpeed = 0f
        }
        // Read BEFORE opening: off last frame's state the loop would owe the caller a frame of sim.
        val animating = !gate.paused && presentDt > 0f
        if (animating) fxS += presentDt / 1000f
        // Last frame's speed: the view is sized before the solver runs.
        val viewW = if (animating) zoom.step(viewport.zoomedWidthM, lastSpeed, presentDt / 1000f) else zoom.spanM
        // Same factor on both axes — see `GameZoom.fov`; the ball is true-scale.
        val viewH = viewport.worldHeightM * zoom.fov
        val opening = zoom.opening
        val paused = gate.paused || placing || terminal || opening
        val dtMs = pacer.tick(nowNs, paused)

        if (placing) {
            // Always teeAt, not only on a restart: state() leaves the ball at the track origin.
            val s = world.teeAt(teeAtX)
            commands.reset = false
            commands.takeShot()
            pendingShot = 0L
            controls.release()
            terminal = s.run != GolfRun.Playing
            teeX = s.x
            teeY = s.y
            par = golfPar(cup.x1 - teeX, carryM)
            penalties = s.penalties
            splash = 0f
            burstAtS = Float.NaN
            trail?.clear()
            // On the chart's viewport, not the ball: entering golf mode must not move the panel.
            camera.seatAt(seatAtX, s.y, viewH)
            publish(s, viewW, viewH, 0f, placing = true)
            if (!signalled) {
                signalled = true
                onFirstFrame()
            }
            placed = true
            // At once, not at cadence: this dismisses the end card the instant Restart hits.
            pushHud(s, nowNs)
        } else if (dtMs > 0f) {
            val shot = commands.takeShot()
            if (shot != 0L) {
                pendingShot = shot
                pendingS = 0f
            }
            if (pendingShot != 0L) {
                pendingS += dtMs / 1000f
                if (pendingS >= DOWNSWING_S) {
                    world.shoot(GolfCommands.shotVx(pendingShot), GolfCommands.shotVy(pendingShot))
                    pendingShot = 0L
                }
            }
            val s = world.step(dtMs)
            // The drop-back has already moved the ball, so the ring is pinned where it went in.
            if (s.penalties != penalties) {
                penalties = s.penalties
                splashX = s.x
                splashY = s.y
                splash = 1f
            } else if (splash > 0f) {
                splash = (splash - (dtMs / 1000f) / SPLASH_LIFE_S).coerceAtLeast(0f)
            }
            if (s.run != GolfRun.Playing && burstAtS.isNaN()) burstAtS = fxS
            if (s.atRest) trail?.clear() else trail?.push(s.x, s.y)
            camera.follow(s.x, s.y, s.vx, s.vy, viewW, viewH, cup.x1, dtMs / 1000f)
            publish(s, viewW, viewH, dtMs / 1000f, placing = false)
            // Simulated frames only: on a 120 Hz panel half the callbacks carry no timestep.
            feel.frame(s)
            lastSpeed = hypot(s.vx, s.vy)
            terminal = s.run != GolfRun.Playing

            // A pause change and the round ending must show at once; this frame is the last one.
            if (nowNs - hudAtNs >= HUD_PERIOD_NS || paused != lastPaused || terminal) {
                pushHud(s, nowNs)
            }
        } else if (opening && animating) {
            // Republish every frame; state() not step(): shown not played; camera eases the span.
            val s = world.state()
            camera.follow(s.x, s.y, 0f, 0f, viewW, viewH, cup.x1, presentDt / 1000f)
            publish(s, viewW, viewH, presentDt / 1000f, placing = false)
        } else if (terminal && animating && fxS - burstAtS < CELEBRATE_S) {
            // The solver is done; the frame is republished so the cheer and the burst play out.
            publish(world.state(), viewW, viewH, presentDt / 1000f, placing = false)
        } else if (paused != lastPaused || (paused && gate.holds.primary != hud.value.hold)) {
            // The reason can change while the answer does not, and the banner names the reason.
            hud.value = hud.value.copy(hold = gate.holds.primary)
        }
        // The haptic layer is finite and re-armed, so ceasing to ask IS the stop; synth must know.
        if (paused) feel.hold()
        lastPaused = paused
    }
}
