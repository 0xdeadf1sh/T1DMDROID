package com.t1dm.feature.twin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

class RunGameTest {

    private val frame = 1f / 60f

    /** Past the fly-in and the countdown. */
    private fun started(seed: Long = 1) = RunGame(seed).apply {
        while (phase != RunPhase.Running) advance(frame)
        events.clear()
    }

    private fun RunGame.run(seconds: Float) {
        repeat((seconds / frame).toInt()) { advance(frame) }
    }

    /** Runs to [lead] metres short of [z]. */
    private fun RunGame.runTo(z: Float, lead: Float) {
        while (dist < z - lead && phase == RunPhase.Running) advance(frame)
    }

    private fun asset(name: String): ByteArray {
        val f = File("src/main/assets/$name").takeIf { it.exists() } ?: File("feature/twin/src/main/assets/$name")
        return f.readBytes()
    }

    @Test fun `the fly-in counts down into the run without a touch`() {
        val g = RunGame(1)
        g.input(RunInput.Tap)
        g.run(RunGame.INTRO_S * 0.5f)
        assertEquals(RunPhase.Intro, g.phase)
        assertEquals(0.5f, g.intro, 0.05f)
        g.run(RunGame.INTRO_S * 0.5f + 0.1f)
        assertEquals(RunPhase.Countdown, g.phase)
        assertEquals(RunGame.COUNTS, g.count)
        assertEquals(0f, g.dist, 0f)
        g.run(RunGame.COUNT_S * RunGame.COUNTS + 0.1f)
        assertEquals(RunPhase.Running, g.phase)
        assertEquals(RunGame.COUNTS, g.events.count { it == RunEvent.Count })
        assertEquals(1, g.events.count { it == RunEvent.Go })
        assertTrue(g.dist > 0f)
    }

    @Test fun `a pause holds it still, and a tap counts back in`() {
        val g = started()
        g.run(0.5f)
        val at = g.dist
        g.input(RunInput.Pause)
        g.run(0.5f)
        assertEquals(RunPhase.Paused, g.phase)
        assertEquals(at, g.dist, 0f)
        g.input(RunInput.Tap)
        assertEquals(RunPhase.Countdown, g.phase)
        g.run(RunGame.RETRY_COUNT_S * RunGame.COUNTS + 0.2f)
        assertEquals(RunPhase.Running, g.phase)
        assertTrue(g.dist > at)
    }

    @Test fun `the lanes stop at the outer two`() {
        val g = started()
        repeat(3) { g.input(RunInput.Left) }
        assertEquals(-1, g.lane)
        assertEquals(listOf(RunEvent.Lane, RunEvent.Bump, RunEvent.Bump), g.events)
        repeat(5) { g.input(RunInput.Right) }
        assertEquals(1, g.lane)
        g.run(0.5f)
        assertEquals(RunGame.LANE_W, g.x, 1e-3f)
    }

    @Test fun `a low barrier is jumped, and crashes a runner who does not`() {
        val hit = started().apply { obstacles += RunObstacle(dist + 12f, 0, Barrier.Low) }
        hit.run(1.5f)
        assertEquals(RunPhase.Crashed, hit.phase)
        assertEquals(RunEvent.Crash, hit.events.last())

        val clear = started().apply { obstacles += RunObstacle(dist + 12f, 0, Barrier.Low) }
        clear.runTo(clear.obstacles[0].z, lead = clear.speed * 0.25f)
        clear.input(RunInput.Jump)
        clear.run(1f)
        assertEquals(RunPhase.Running, clear.phase)
        assertEquals(listOf(RunEvent.Jump, RunEvent.Land), clear.events)
    }

    @Test fun `a high barrier is slid under, and a jump does not clear it`() {
        val jumped = started().apply { obstacles += RunObstacle(dist + 12f, 0, Barrier.High) }
        jumped.runTo(jumped.obstacles[0].z, lead = jumped.speed * 0.25f)
        jumped.input(RunInput.Jump)
        jumped.run(1f)
        assertEquals(RunPhase.Crashed, jumped.phase)

        val slid = started().apply { obstacles += RunObstacle(dist + 12f, 0, Barrier.High) }
        slid.runTo(slid.obstacles[0].z, lead = slid.speed * 0.3f)
        slid.input(RunInput.Slide)
        slid.run(1f)
        assertEquals(RunPhase.Running, slid.phase)
    }

    @Test fun `a wall is dodged by changing lane`() {
        val g = started().apply { obstacles += RunObstacle(dist + 16f, 0, Barrier.Wall) }
        g.input(RunInput.Right)
        g.run(2f)
        assertEquals(RunPhase.Running, g.phase)
        val straight = started().apply { obstacles += RunObstacle(dist + 16f, 0, Barrier.Wall) }
        straight.run(2f)
        assertEquals(RunPhase.Crashed, straight.phase)
    }

    @Test fun `a slide asked for in the air dives and starts on landing`() {
        val g = started()
        g.input(RunInput.Jump)
        g.run(0.15f)
        assertTrue(g.airborne)
        g.input(RunInput.Slide)
        g.run(0.2f)
        assertTrue(!g.airborne)
        assertTrue(g.slideS > 0f)
        assertEquals(listOf(RunEvent.Jump, RunEvent.Land, RunEvent.Slide), g.events)
    }

    @Test fun `a pickup in the lane scores, and a retry starts from nothing`() {
        val g = started()
        val at = g.dist
        g.items += RunPickup(at + 5f, 0, RunGame.PICKUP_Y)
        g.items += RunPickup(at + 6f, 1, RunGame.PICKUP_Y)
        g.obstacles += RunObstacle(at + 10f, 0, Barrier.Wall)
        g.runTo(at + 20f, lead = 0f)
        assertEquals(RunPhase.Crashed, g.phase)
        assertEquals(1, g.pickups)
        assertEquals(g.dist.toInt() + RunGame.PICKUP_SCORE, g.score)
        g.input(RunInput.Tap)
        assertEquals("a tap right after the crash is ignored", RunPhase.Crashed, g.phase)
        g.advance(RunGame.RETRY_LOCK_S)
        g.input(RunInput.Tap)
        assertEquals(RunPhase.Countdown, g.phase)
        assertEquals(0, g.score)
        assertTrue(g.obstacles.isEmpty())
    }

    /** Reads the next row and takes its nearest lane that is not a wall. */
    private fun bot(g: RunGame) {
        val z = g.obstacles.firstOrNull { it.z > g.dist - 1.5f }?.z ?: return
        val row = g.obstacles.filter { it.z == z }.associate { it.lane to it.kind }
        val target = (-1..1).filter { row[it] != Barrier.Wall }.minByOrNull { abs(it - g.lane) }!!
        if (target < g.lane) g.input(RunInput.Left)
        if (target > g.lane) g.input(RunInput.Right)
        val ahead = z - g.dist
        when (row[target]) {
            Barrier.Low -> if (!g.airborne && ahead < g.speed * 0.25f) g.input(RunInput.Jump)
            Barrier.High -> if (g.slideS <= 0f && ahead < g.speed * 0.3f) g.input(RunInput.Slide)
            else -> Unit
        }
    }

    @Test fun `every row can be passed, up to top speed`() {
        for (seed in 1L..4L) {
            val g = started(seed)
            var rows = 0
            var lastZ = -1f
            while (g.speed < RunGame.MAX_SPEED && g.phase == RunPhase.Running) {
                bot(g)
                g.advance(frame)
                g.obstacles.lastOrNull()?.let {
                    if (it.z != lastZ) {
                        lastZ = it.z
                        rows++
                        assertTrue(g.obstacles.count { o -> o.z == lastZ && o.kind == Barrier.Wall } < 3)
                    }
                }
            }
            assertEquals("seed $seed at ${g.dist} m", RunPhase.Running, g.phase)
            assertTrue(rows > 50)
            assertTrue(g.events.count { it == RunEvent.Milestone } >= 2)
        }
    }

    @Test fun `the clips fit the body and pose it through a jump, a slide and a crash`() {
        val body = TwinBody.parse(asset("twin_body.bin"))
        val anim = TwinAnim.parse(asset("twin_anim.bin"))
        assertEquals(body.boneNames, anim.boneNames)
        val pose = RunPose(body, anim)
        val g = RunGame(1)
        pose.step(frame, g)
        val rest = TwinAnim.pose(body.boneCount)
        assertTrue("the fly-in opens on the rest pose", pose.out.indices.all { abs(pose.out[it] - rest[it]) < 1e-3f })
        while (g.phase != RunPhase.Running) {
            g.advance(frame)
            pose.step(frame, g)
        }
        g.obstacles.clear()
        g.obstacles += RunObstacle(g.dist + 40f, 0, Barrier.Wall)
        g.input(RunInput.Jump)
        var slid = false
        repeat(400) {
            g.advance(frame)
            if (!slid && !g.airborne) {
                slid = true
                g.input(RunInput.Slide)
            }
            pose.step(frame, g)
            assertTrue(pose.out.all { it.isFinite() })
            for (q in 3 until pose.out.size step 4) {
                val n = sqrt((0 until 4).sumOf { (pose.out[q + it] * pose.out[q + it]).toDouble() })
                assertEquals(1.0, n, 1e-3)
            }
        }
        assertEquals(RunPhase.Crashed, g.phase)
        assertTrue("the fall ends on the ground", pose.out[1] < -0.5f)
    }

    @Test fun `a looping clip wraps and a one-shot holds its end`() {
        val anim = TwinAnim.parse(asset("twin_anim.bin"))
        val n = anim.boneNames.size
        val a = TwinAnim.pose(n)
        val b = TwinAnim.pose(n)
        val sprint = anim.clip("sprint")
        sprint.sample(0.1f, a)
        sprint.sample(0.1f + sprint.seconds * 3f, b)
        assertTrue(a.indices.all { abs(a[it] - b[it]) < 1e-3f })
        val death = anim.clip("death")
        death.sample(death.seconds, a)
        death.sample(death.seconds + 5f, b)
        assertTrue(a.contentEquals(b))
    }

    @Test fun `every event has a sound that starts and ends near silence`() {
        for (e in RunEvent.entries) {
            val pcm = RunSynth.render(e)
            assertTrue("$e is too short", pcm.size > RunSynth.RATE / 25)
            assertTrue("$e is silent", pcm.maxOf { abs(it.toInt()) } > 3000)
            assertTrue("$e clicks", abs(pcm.first().toInt()) < 2000 && abs(pcm.last().toInt()) < 2000)
        }
    }

    @Test fun `particles age out, are left behind, and never exceed the pool`() {
        val p = RunParticles(cap = 32)
        val white = floatArrayOf(1f, 1f, 1f)
        p.burst(0f, 5f, 0f, 100, 50f, 10f, white, 0.5f, 0.4f, 100f, false)
        assertEquals(32, p.count)
        val out = FloatArray(p.vertexFloats)
        assertEquals(32 * 6, p.fill(out, 0f))
        assertTrue(out.all { it.isFinite() })
        repeat(60) { p.step(frame, 0f) }
        assertEquals(0, p.count)
        p.emit(0f, 5f, 100f, 0f, 0f, 0f, white, 1f, 10f, 0.4f, 0.05f, 0f, true)
        repeat(30) { p.step(frame, 400f) }
        assertEquals("the ground carried it past the camera", 0, p.count)
    }

    @Test fun `the roadside is fixed per slot and stays clear of the lanes`() {
        val a = RunBlock()
        val b = RunBlock()
        val edge = RunGame.LANE_W * 1.5f
        for (slot in -50..500) for (side in intArrayOf(-1, 1)) for (row in 0 until 2) {
            RunScenery.building(slot, side, row, a)
            RunScenery.building(slot, side, row, b)
            assertEquals(a.x, b.x, 0f)
            assertEquals(a.h, b.h, 0f)
            assertTrue(abs(a.x) - a.halfW > RunScenery.PALM_X_M)
            assertTrue(a.x * side > 0f)
        }
        assertTrue(RunScenery.PALM_X_M > edge + 1f)
        assertTrue(RunScenery.ARCH_HALF_W_M > edge)
        assertTrue(RunScenery.ARCH_H_M > RunGame.WALL_H)
        val palm = RunScenery.palmMesh()
        assertEquals(0, palm.size % (RunScenery.PALM_STRIDE * 3))
        assertTrue(palm.all { it.isFinite() })
    }

    @Test fun `the camera opens on the panel's framing and ends behind the runner`() {
        val g = RunGame(1)
        val cam = RunCamera()
        cam.step(frame, g)
        assertTrue(cam.eye[2] > 30f)
        assertEquals(0f, cam.reveal, 0f)
        assertEquals(cam.eye[1], cam.look[1], 1e-3f)
        while (g.phase == RunPhase.Intro) {
            g.advance(frame)
            cam.step(frame, g)
        }
        assertTrue(cam.eye[2] < -40f)
        assertEquals(0f, cam.eye[0], 0.5f)
        assertEquals(1f, cam.reveal, 0f)
        assertTrue(cam.look[2] > 50f)
    }
}
