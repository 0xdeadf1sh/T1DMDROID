package com.t1dm.feature.game

import com.t1dm.core.model.CarState
import com.t1dm.core.model.CgmReading
import com.t1dm.core.model.CgmSourceId
import com.t1dm.core.model.ReadingFlag
import com.t1dm.core.model.ReadingProvenance
import com.t1dm.core.model.RunState
import com.t1dm.core.model.UnitSpace
import com.t1dm.ui.game.GameTrack
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val GRAVITY = 34f
private const val DT = 1f / 60f

/** One reading per five minutes; a null BG is a reading that never arrived. */
private fun trackOf(n: Int, bg: (Int) -> Int?): GameTrack {
    val t0 = 1_700_000_000_000L / 300_000L * 300_000L
    val readings = (0 until n).mapNotNull { i ->
        val v = bg(i) ?: return@mapNotNull null
        CgmReading(
            sourceId = CgmSourceId("test"),
            tsMs = t0 + i * 300_000L,
            bgMgdl = v,
            trendTenthsPerMin = 0,
            minFromStart = 120 + i * 5,
            quality = 1,
            provenance = ReadingProvenance.MEASURED,
            flag = ReadingFlag.NORMAL,
            tzOffsetMin = 0,
            rxWallMs = t0 + i * 300_000L,
            rssi = -60,
        )
    }
    return runBlocking { loadGameScene(readings, emptyList(), UnitSpace.MgDl, null, 20, 250).track }
}

private fun car(
    x: Float,
    y: Float = 0f,
    angle: Float = 0f,
    airborne: Boolean = false,
    distanceM: Float = x,
    run: RunState = RunState.Running,
) = CarState(
    x = x, y = y, angle = angle, vx = 0f, vy = 0f, angularVelocity = 0f,
    rearX = x, rearY = y, rearAngle = 0f, rearOmega = 0f, rearContact = !airborne,
    frontX = x, frontY = y, frontAngle = 0f, frontOmega = 0f, frontContact = !airborne,
    rpm = 0f, throttleApplied = 0f, impactImpulse = 0f, roughness = 0f, airborne = airborne,
    distanceM = distanceM, run = run, elapsedS = 0f,
)

class PickupsTest {
    private val flat = trackOf(300) { 120 }

    @Test
    fun a_flat_trace_lays_lines_at_riding_height() {
        val p = buildPickups(flat, GRAVITY)
        assertTrue(p.size > 0)
        for (i in 0 until p.size) {
            assertEquals(flat.groundAt(p.xs[i]) + RIDE_M, p.ys[i], 1e-3f)
            if (i > 0) assertTrue(p.xs[i] - p.xs[i - 1] >= 6f)
        }
    }

    @Test
    fun the_same_trace_lays_the_same_gems() {
        val a = buildPickups(flat, GRAVITY)
        val b = buildPickups(flat, GRAVITY)
        assertTrue(a.xs.contentEquals(b.xs))
        assertTrue(a.ys.contentEquals(b.ys))
    }

    @Test
    fun a_chasm_is_bridged_and_never_carries_a_line() {
        val gapped = trackOf(300) { i -> if (i in 100..108) null else 120 }
        val p = buildPickups(gapped, GRAVITY)
        var over = 0
        for (i in 0 until p.size) {
            if (gapped.groundAt(p.xs[i]).isNaN()) {
                over++
                assertTrue(p.ys[i] >= gapped.groundAt(1f) + RIDE_M - 1e-3f)
            }
        }
        assertTrue("a clearable chasm carries gems", over > 0)
    }

    @Test
    fun a_trace_too_short_for_one_cluster_lays_nothing() {
        assertEquals(0, buildPickups(trackOf(4) { 120 }, GRAVITY).size)
    }

    @Test
    fun the_first_gem_at_or_after_an_x_is_found() {
        val p = PickupField(floatArrayOf(10f, 20f, 30f), floatArrayOf(0f, 0f, 0f))
        assertEquals(0, p.firstFrom(-5f))
        assertEquals(1, p.firstFrom(20f))
        assertEquals(2, p.firstFrom(20.5f))
        assertEquals(3, p.firstFrom(31f))
    }
}

class DriveScoreTest {
    private fun field() = PickupField(floatArrayOf(100f, 200f, 300f), floatArrayOf(8f, 8f, 40f))

    private fun started(p: PickupField = field()): DriveScore =
        DriveScore(p).also { it.start(car(0f, y = 8f)) }

    @Test
    fun a_metre_driven_is_a_point() {
        val s = started(PickupField.EMPTY)
        s.observe(car(42.7f, y = 8f), DT, 1f)
        assertEquals(42, s.score)
    }

    @Test
    fun a_gem_is_taken_once_and_only_inside_its_box() {
        val p = field()
        val s = started(p)
        assertEquals(3, s.gemTotal)
        s.observe(car(100f, y = 8f), DT, 2f)
        assertEquals(1, s.gems)
        assertEquals(ScoreEvent.Gem, s.event)
        assertEquals(2f, p.takenAtS[0], 0f)
        s.observe(car(101f, y = 8f), DT, 3f)
        assertEquals(1, s.gems)
        assertEquals(ScoreEvent.None, s.event)
        // The third hangs 32 m over the road.
        s.observe(car(300f, y = 8f), DT, 4f)
        assertEquals(1, s.gems)
        assertTrue(p.takenAtS[2].isNaN())
        assertEquals(300 + GEM_POINTS, s.score)
    }

    @Test
    fun gems_behind_the_drop_are_not_on_the_run() {
        val p = field()
        val s = DriveScore(p).also { it.start(car(150f, y = 8f)) }
        assertEquals(2, s.gemTotal)
    }

    @Test
    fun a_hop_pays_nothing_and_a_jump_pays_by_the_second() {
        val s = started(PickupField.EMPTY)
        repeat(12) { s.observe(car(0f, airborne = true), DT, 0f) }
        s.observe(car(0f), DT, 0f)
        assertEquals(0, s.score)
        assertEquals(0f, s.bestAirS, 0f)

        repeat(90) { s.observe(car(0f, airborne = true), DT, 0f) }
        s.observe(car(0f), DT, 0f)
        assertEquals(ScoreEvent.Air, s.event)
        assertEquals(1.5f, s.bestAirS, 0.02f)
        assertEquals(((1.5f - AIR_MIN_S) * AIR_POINTS_PER_S).toInt().toFloat(), s.score.toFloat(), 1.5f)
    }

    @Test
    fun a_rotation_in_the_air_is_a_flip_across_the_wrap_seam() {
        val s = started(PickupField.EMPTY)
        val frames = 60
        for (i in 0..frames) {
            var a = (2.0 * Math.PI * i / frames).toFloat()
            if (a > Math.PI) a -= (2.0 * Math.PI).toFloat()
            s.observe(car(0f, angle = a, airborne = true), DT, 0f)
        }
        s.observe(car(0f), DT, 0f)
        assertEquals(1, s.flips)
        assertEquals(ScoreEvent.Flip, s.event)
        assertTrue(s.score >= FLIP_POINTS)
    }

    @Test
    fun half_a_rotation_is_not_a_flip() {
        val s = started(PickupField.EMPTY)
        for (i in 0..30) s.observe(car(0f, angle = (Math.PI * i / 30).toFloat(), airborne = true), DT, 0f)
        s.observe(car(0f, angle = Math.PI.toFloat()), DT, 0f)
        assertEquals(0, s.flips)
    }

    @Test
    fun a_crash_pays_for_nothing_still_in_the_air() {
        val s = started(PickupField.EMPTY)
        repeat(120) { s.observe(car(0f, airborne = true), DT, 0f) }
        s.observe(car(0f, run = RunState.Crashed), DT, 0f)
        assertEquals(0, s.score)
        assertEquals(0, s.summary().stars)
    }

    @Test
    fun the_finish_pays_once_and_rates_the_run() {
        val p = field()
        val s = started(p)
        s.observe(car(100f, y = 8f), DT, 0f)
        s.observe(car(200f, y = 8f), DT, 0f)
        s.observe(car(400f, y = 8f, run = RunState.Finished), DT, 0f)
        s.observe(car(400f, y = 8f, run = RunState.Finished), DT, 0f)
        val sum = s.summary()
        assertEquals(400 + 2 * GEM_POINTS + FINISH_POINTS, sum.score)
        // Two of three gems: past half, short of four fifths.
        assertEquals(2, sum.stars)
        assertEquals((400 + 2 * GEM_POINTS) * 1000 / 400, sum.perKm)
    }

    @Test
    fun a_run_too_short_to_rate_has_no_rate() {
        val s = started(PickupField.EMPTY)
        s.observe(car(RATED_MIN_M - 1f, run = RunState.Finished), DT, 0f)
        assertEquals(0, s.summary().perKm)
    }

    @Test
    fun a_restart_clears_the_card_and_the_gems() {
        val p = field()
        val s = started(p)
        s.observe(car(100f, y = 8f), DT, 0f)
        s.start(car(0f, y = 8f))
        assertEquals(0, s.score)
        assertEquals(0, s.gems)
        assertTrue(p.takenAtS[0].isNaN())
        assertFalse(s.summary().stars > 0)
    }
}

class DriveFxTest {
    private class Awards : FeelSink {
        val seen = mutableListOf<ScoreEvent>()
        override fun frame(s: CarState) = Unit
        override fun hold() = Unit
        override fun award(event: ScoreEvent) {
            seen += event
        }
    }

    private fun frame(fx: DriveFx) = CarFrame().also { fx.write(it) }

    @Test
    fun two_gems_in_one_frame_are_one_pop_and_one_chime() {
        val p = PickupField(floatArrayOf(100f, 110f), floatArrayOf(8f, 8f))
        val score = DriveScore(p).also { it.start(car(0f, y = 8f)) }
        val fx = DriveFx().also { it.start(car(0f, y = 8f)) }
        val feel = Awards()
        // One frame takes both: the car's box spans them.
        score.observe(car(105f, y = 8f), DT, 0f)
        fx.observe(car(105f, y = 8f), score, feel)
        assertEquals(2 * GEM_POINTS, frame(fx).popPoints)
        fx.tick(0.1f)
        score.observe(car(106f, y = 8f, airborne = true), DT, 0f)
        fx.observe(car(106f, y = 8f, airborne = true), score, feel)
        assertEquals(listOf(ScoreEvent.Gem), feel.seen)
    }

    @Test
    fun a_touchdown_raises_dust_and_a_crash_does_not() {
        val fx = DriveFx().also { it.start(car(0f)) }
        fx.observe(car(0f, airborne = true), null, FeelSink.None)
        fx.tick(0.5f)
        fx.observe(car(0f), null, FeelSink.None)
        assertEquals(0.5f, frame(fx).dustAtS, 1e-6f)

        val crash = DriveFx().also { it.start(car(0f)) }
        crash.observe(car(0f, airborne = true), null, FeelSink.None)
        crash.observe(car(0f, run = RunState.Crashed), null, FeelSink.None)
        assertTrue(frame(crash).dustAtS.isNaN())
    }

    @Test
    fun an_ended_run_plays_out_and_then_stops_asking_for_frames() {
        val score = DriveScore(PickupField.EMPTY).also { it.start(car(0f)) }
        val fx = DriveFx().also { it.start(car(0f)) }
        assertFalse(fx.playing)
        val end = car(400f, run = RunState.Finished)
        score.observe(end, DT, 0f)
        fx.observe(end, score, FeelSink.None)
        assertTrue(fx.playing)
        assertEquals(400f, frame(fx).burstX, 0f)
        fx.tick(CELEBRATE_S + 0.1f)
        assertFalse(fx.playing)
        fx.start(car(0f))
        assertTrue(frame(fx).burstAtS.isNaN())
    }

    @Test
    fun the_shake_moves_the_camera_only_with_motion_on() {
        fun shaken(motion: Boolean): Float {
            val fx = DriveFx(motion).also { it.start(car(0f)) }
            fx.observe(car(0f, run = RunState.Crashed), null, FeelSink.None)
            fx.tick(0.01f)
            return frame(fx).camLeft
        }
        assertEquals(0f, shaken(false), 0f)
        assertTrue(shaken(true) != 0f)
    }
}

class GolfParTest {
    @Test
    fun par_is_the_shots_to_cover_the_hole_plus_the_one_that_holes_it() {
        assertEquals(2, golfPar(50f, 180f))
        assertEquals(2, golfPar(120f, 180f))
        assertEquals(3, golfPar(130f, 180f))
        assertEquals(36, golfPar(4320f, 180f))
    }

    @Test
    fun an_unknown_hole_has_no_par() {
        assertEquals(0, golfPar(0f, 180f))
        assertEquals(0, golfPar(100f, 0f))
        assertEquals(0, golfPar(Float.NaN, 180f))
    }

    @Test
    fun stars_follow_the_score_against_par() {
        fun hud(strokes: Int, par: Int) =
            GolfHud(strokes, 0, com.t1dm.core.model.GolfRun.Holed, null, par)
        assertEquals(3, hud(3, 4).stars)
        assertEquals(2, hud(4, 4).stars)
        assertEquals(1, hud(6, 4).stars)
        assertEquals(0, hud(7, 4).stars)
        assertEquals(0, hud(1, 0).stars)
    }
}
