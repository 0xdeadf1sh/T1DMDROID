package com.polyphemus.feature.game

import com.polyphemus.core.model.AlertThresholds
import com.polyphemus.core.model.CarState
import com.polyphemus.core.model.CgmReading
import com.polyphemus.core.model.CgmSourceId
import com.polyphemus.core.model.ReadingFlag
import com.polyphemus.core.model.ReadingProvenance
import com.polyphemus.core.model.RunState
import com.polyphemus.core.model.UnitSpace
import com.polyphemus.ui.game.GameTrack
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

private const val DT = 1f / 60f

private val LIMITS = AlertThresholds(urgentLowMgdl = 55, lowMgdl = 70, highMgdl = 180, urgentHighMgdl = 250)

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

private fun courseOf(track: GameTrack, limits: AlertThresholds? = LIMITS) =
    buildDriveCourse(track, 0f, UnitSpace.MgDl, null, limits)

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

class DriveCourseTest {
    private val flat = trackOf(400) { 120 }

    @Test
    fun each_chasm_is_cut_wide_with_a_pad_before_it_and_its_far_lip_up() {
        val c = courseOf(flat)
        assertTrue("a long in-range trace takes a chasm", c.chasmStarts.isNotEmpty())
        val pads = c.obstacles.filterIndexed { i, _ -> c.kinds[i] == CourseProp.Pad.ordinal }
        assertEquals(c.chasmStarts.size, pads.size)
        for (k in c.chasmStarts.indices) {
            val lip = c.chasmStarts[k]
            assertEquals(CHASM_W_M, c.chasmEnds[k] - lip, 1f)
            assertTrue(c.track.groundAt(lip + CHASM_W_M * 0.5f).isNaN())
            val near = c.track.groundAt(lip - 2f)
            val far = c.track.groundAt(c.chasmEnds[k] + 2f)
            assertEquals(CHASM_RISE_M, far - near, 0.01f)
            val pad = pads[k]
            assertTrue(pad.x < lip && pad.x > lip - 20f)
            assertEquals(PAD_LAUNCH_MS, pad.launch, 0f)
        }
    }

    @Test
    fun the_same_trace_lays_the_same_course() {
        val a = courseOf(flat)
        val b = courseOf(flat)
        assertTrue(a.track.heights.contentEquals(b.track.heights))
        assertEquals(a.obstacles, b.obstacles)
        assertTrue(a.canisters.xs.contentEquals(b.canisters.xs))
    }

    @Test
    fun ground_out_of_range_is_rougher_than_ground_in_it() {
        fun roughest(bg: Int): Float {
            val t = trackOf(200) { bg }
            val c = courseOf(t)
            var worst = 0f
            for (i in t.heights.indices) {
                val x = i * t.dx
                // A chasm's run-up and raised landing are laid flat on purpose, not roughened.
                if (c.chasmStarts.indices.any { x > c.chasmStarts[it] - 70f && x < c.chasmEnds[it] + 80f }) continue
                val a = t.heights[i]
                val b = c.track.heights[i]
                if (a.isFinite() && b.isFinite()) worst = maxOf(worst, abs(b - a))
            }
            return worst
        }
        val inRange = roughest(120)
        assertTrue("in range is still bumpy", inRange > 0.2f)
        assertTrue("in range stays gentle", inRange < 1.5f)
        assertTrue("a high is rough", roughest(240) > 2f * inRange)
    }

    @Test
    fun out_of_range_ground_takes_no_chasm() {
        assertEquals(0, courseOf(trackOf(400) { 240 }).chasmStarts.size)
        assertEquals(0, courseOf(trackOf(400) { 50 }).chasmStarts.size)
    }

    @Test
    fun an_alert_marks_where_each_excursion_starts() {
        val t = trackOf(200) { i ->
            when {
                i < 60 -> 120
                i < 80 -> 55
                i < 120 -> 120
                // Chatter at the line is one excursion.
                i < 140 -> if (i % 2 == 0) 185 else 175
                else -> 120
            }
        }
        val c = courseOf(t)
        assertEquals(2, c.alertXs.size)
        assertTrue(c.alertLow[0])
        assertFalse(c.alertLow[1])
        val lowAt = c.alertXs[0]
        assertEquals(1, c.alertAhead(lowAt - 100f))
        assertEquals(0, c.alertAhead(lowAt - ALERT_AHEAD_M - 10f))
        assertEquals(2, c.alertAhead(c.alertXs[1] - 50f))
    }

    @Test
    fun without_limits_there_are_no_alerts() {
        assertEquals(0, courseOf(trackOf(200) { i -> if (i in 50..70) 50 else 120 }, null).alertXs.size)
    }

    @Test
    fun rocks_and_logs_stand_on_footed_ground_clear_of_the_chasms() {
        val c = courseOf(flat)
        for (i in c.obstacles.indices) {
            if (c.kinds[i] == CourseProp.Pad.ordinal) continue
            val o = c.obstacles[i]
            assertTrue(c.track.groundAt(o.x - 4f).isFinite() && c.track.groundAt(o.x + 4f).isFinite())
            for (k in c.chasmStarts.indices) {
                assertFalse(o.x > c.chasmStarts[k] - 40f && o.x < c.chasmEnds[k] + 50f)
            }
        }
        for (i in 1 until c.obstacles.size) assertTrue(c.obstacles[i].x >= c.obstacles[i - 1].x)
    }

    @Test
    fun a_canister_hangs_over_every_chasm() {
        val c = courseOf(flat)
        for (k in c.chasmStarts.indices) {
            val mid = c.chasmStarts[k] + CHASM_W_M * 0.5f
            assertTrue(c.canisters.xs.any { abs(it - mid) < 1f })
        }
    }
}

class DriveScoreTest {
    private fun field() = PickupField(floatArrayOf(100f, 200f, 300f), floatArrayOf(8f, 8f, 40f))

    private fun started(p: PickupField = field(), chasms: FloatArray = FloatArray(0)): DriveScore =
        DriveScore(p, chasms).also { it.start(car(0f, y = 8f)) }

    @Test
    fun a_metre_driven_is_a_point() {
        val s = started(PickupField.EMPTY)
        s.observe(car(42.7f, y = 8f), DT, 1f)
        assertEquals(42, s.score)
    }

    @Test
    fun a_canister_fills_the_tank_once_and_pays_nothing() {
        val p = field()
        val s = started(p)
        s.observe(car(100f, y = 8f), DT, 2f)
        assertEquals(ScoreEvent.Nitro, s.event)
        assertEquals(CANISTER_FILL, s.nitro, 1e-6f)
        assertEquals(2f, p.takenAtS[0], 0f)
        s.observe(car(101f, y = 8f), DT, 3f)
        assertEquals(CANISTER_FILL, s.nitro, 1e-6f)
        // The third hangs 32 m over the road.
        s.observe(car(300f, y = 8f), DT, 4f)
        assertTrue(p.takenAtS[2].isNaN())
        assertEquals(300, s.score)
    }

    @Test
    fun the_tank_burns_down_and_an_empty_tank_gives_nothing() {
        val s = started()
        assertEquals(0f, s.burn(true, DT), 0f)
        s.observe(car(100f, y = 8f), DT, 1f)
        assertEquals(0f, s.burn(false, DT), 0f)
        var burned = 0
        while (s.burn(true, DT) > 0f) burned++
        assertEquals(0f, s.nitro, 0f)
        assertTrue("a third of a tank lasts most of a second, burned $burned", burned in 40..60)
    }

    @Test
    fun a_chasm_cleared_is_a_jump_and_pays() {
        val s = started(PickupField.EMPTY, floatArrayOf(500f, 1500f))
        assertEquals(2, s.jumpTotal)
        s.observe(car(510f), DT, 1f)
        assertEquals(0, s.jumps)
        s.observe(car(530f), DT, 2f)
        assertEquals(1, s.jumps)
        assertEquals(ScoreEvent.Jump, s.event)
        assertEquals(530 + JUMP_POINTS, s.score)
    }

    @Test
    fun chasms_behind_the_drop_are_not_on_the_run() {
        val s = DriveScore(PickupField.EMPTY, floatArrayOf(100f, 900f)).also { it.start(car(400f)) }
        assertEquals(1, s.jumpTotal)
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
    fun the_finish_pays_once_and_stars_follow_the_jumps() {
        val s = started(PickupField.EMPTY, floatArrayOf(100f, 200f, 300f))
        s.observe(car(150f), DT, 0f)
        s.observe(car(250f), DT, 0f)
        s.observe(car(310f, run = RunState.Finished), DT, 0f)
        s.observe(car(310f, run = RunState.Finished), DT, 0f)
        val sum = s.summary()
        assertEquals(310 + 2 * JUMP_POINTS + FINISH_POINTS, sum.score)
        // Two of three: past half, short of four fifths.
        assertEquals(2, sum.stars)
        assertEquals((310 + 2 * JUMP_POINTS) * 1000 / 310, sum.perKm)
    }

    @Test
    fun a_finish_with_no_chasms_on_the_run_is_three_stars() {
        val s = started(PickupField.EMPTY)
        s.observe(car(400f, run = RunState.Finished), DT, 0f)
        assertEquals(3, s.summary().stars)
    }

    @Test
    fun a_run_too_short_to_rate_has_no_rate() {
        val s = started(PickupField.EMPTY)
        s.observe(car(RATED_MIN_M - 1f, run = RunState.Finished), DT, 0f)
        assertEquals(0, s.summary().perKm)
    }

    @Test
    fun a_restart_clears_the_card_the_tank_and_the_canisters() {
        val p = field()
        val s = started(p)
        s.observe(car(100f, y = 8f), DT, 0f)
        s.start(car(0f, y = 8f))
        assertEquals(0, s.score)
        assertEquals(0f, s.nitro, 0f)
        assertTrue(p.takenAtS[0].isNaN())
        assertFalse(s.summary().stars > 0)
    }
}

class DriveFxTest {
    private class Awards : FeelSink {
        val seen = mutableListOf<ScoreEvent>()
        var launches = 0
        override fun frame(s: CarState) = Unit
        override fun hold() = Unit
        override fun award(event: ScoreEvent) {
            seen += event
        }
        override fun launch() {
            launches++
        }
    }

    private fun frame(fx: DriveFx) = CarFrame().also { fx.write(it) }

    @Test
    fun a_canister_chimes_without_a_pop_and_a_jump_pops() {
        val p = PickupField(floatArrayOf(100f), floatArrayOf(8f))
        val score = DriveScore(p, floatArrayOf(200f)).also { it.start(car(0f, y = 8f)) }
        val fx = DriveFx().also { it.start(car(0f, y = 8f)) }
        val feel = Awards()
        score.observe(car(100f, y = 8f), DT, 0f)
        fx.observe(car(100f, y = 8f), score, feel)
        assertTrue(frame(fx).popAtS.isNaN())
        fx.tick(0.1f)
        score.observe(car(230f, y = 8f), DT, 0f)
        fx.observe(car(230f, y = 8f), score, feel)
        assertEquals(JUMP_POINTS, frame(fx).popPoints)
        assertEquals(listOf(ScoreEvent.Nitro, ScoreEvent.Jump), feel.seen)
    }

    @Test
    fun a_pad_launch_is_felt() {
        val fx = DriveFx().also { it.start(car(0f)) }
        val feel = Awards()
        fx.observe(car(0f).copy(launched = true), null, feel)
        assertEquals(1, feel.launches)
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
        assertEquals(2, golfPar(230f, 180f))
        assertEquals(3, golfPar(260f, 180f))
        assertEquals(19, golfPar(4320f, 180f))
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
            GolfHud(strokes, 0, com.polyphemus.core.model.GolfRun.Holed, null, par)
        assertEquals(3, hud(3, 4).stars)
        assertEquals(2, hud(4, 4).stars)
        assertEquals(1, hud(6, 4).stars)
        assertEquals(0, hud(7, 4).stars)
        assertEquals(0, hud(1, 0).stars)
    }
}
