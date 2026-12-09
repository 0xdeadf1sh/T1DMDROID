package com.t1dm.feature.twin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RunGameTest {

    private val frame = 1f / 60f

    private fun started(seed: Long = 1) = RunGame(seed).apply { input(RunInput.Tap) }

    private fun RunGame.run(seconds: Float) {
        repeat((seconds / frame).toInt()) { advance(frame) }
    }

    /** Runs to [lead] metres short of [z]. */
    private fun RunGame.runTo(z: Float, lead: Float) {
        while (dist < z - lead && phase == RunPhase.Running) advance(frame)
    }

    @Test fun `it waits for a first input, and a pause holds it still`() {
        val g = RunGame(1)
        g.advance(1f)
        assertEquals(RunPhase.Ready, g.phase)
        assertEquals(0f, g.dist, 0f)
        g.input(RunInput.Tap)
        g.run(0.5f)
        assertEquals(RunPhase.Running, g.phase)
        val at = g.dist
        assertTrue(at > 0f)
        g.input(RunInput.Pause)
        g.run(0.5f)
        assertEquals(at, g.dist, 0f)
        g.input(RunInput.Tap)
        g.run(0.1f)
        assertTrue(g.dist > at)
    }

    @Test fun `the lanes stop at the outer two`() {
        val g = started()
        repeat(3) { g.input(RunInput.Left) }
        assertEquals(-1, g.lane)
        repeat(5) { g.input(RunInput.Right) }
        assertEquals(1, g.lane)
        g.run(0.5f)
        assertEquals(RunGame.LANE_W, g.x, 1e-3f)
    }

    @Test fun `a low barrier is jumped, and crashes a runner who does not`() {
        val hit = started().apply { obstacles += RunObstacle(8f, 0, Barrier.Low) }
        hit.run(1.5f)
        assertEquals(RunPhase.Crashed, hit.phase)

        val clear = started().apply { obstacles += RunObstacle(8f, 0, Barrier.Low) }
        clear.runTo(8f, lead = clear.speed * 0.25f)
        clear.input(RunInput.Jump)
        clear.run(1f)
        assertEquals(RunPhase.Running, clear.phase)
    }

    @Test fun `a high barrier is slid under, and a jump does not clear it`() {
        val jumped = started().apply { obstacles += RunObstacle(8f, 0, Barrier.High) }
        jumped.runTo(8f, lead = jumped.speed * 0.25f)
        jumped.input(RunInput.Jump)
        jumped.run(1f)
        assertEquals(RunPhase.Crashed, jumped.phase)

        val slid = started().apply { obstacles += RunObstacle(8f, 0, Barrier.High) }
        slid.runTo(8f, lead = slid.speed * 0.3f)
        slid.input(RunInput.Slide)
        slid.run(1f)
        assertEquals(RunPhase.Running, slid.phase)
    }

    @Test fun `a wall is dodged by changing lane`() {
        val g = started().apply { obstacles += RunObstacle(12f, 0, Barrier.Wall) }
        g.input(RunInput.Right)
        g.run(2f)
        assertEquals(RunPhase.Running, g.phase)
        val straight = started().apply { obstacles += RunObstacle(12f, 0, Barrier.Wall) }
        straight.run(2f)
        assertEquals(RunPhase.Crashed, straight.phase)
    }

    @Test fun `a slide asked for in the air dives and starts on landing`() {
        val g = started()
        g.input(RunInput.Jump)
        g.run(0.2f)
        assertTrue(g.airborne)
        g.input(RunInput.Slide)
        g.run(0.2f)
        assertTrue(!g.airborne)
        assertTrue(g.slideS > 0f)
    }

    @Test fun `a pickup in the lane scores, and a retry starts from nothing`() {
        val g = started().apply {
            items += RunPickup(5f, 0, RunGame.PICKUP_Y)
            items += RunPickup(6f, 1, RunGame.PICKUP_Y)
            obstacles += RunObstacle(10f, 0, Barrier.Wall)
        }
        g.runTo(20f, lead = 0f)
        assertEquals(RunPhase.Crashed, g.phase)
        assertEquals(1, g.pickups)
        assertEquals(g.dist.toInt() + RunGame.PICKUP_SCORE, g.score)
        g.input(RunInput.Tap)
        assertEquals("a tap right after the crash is ignored", RunPhase.Crashed, g.phase)
        g.advance(RunGame.RETRY_LOCK_S)
        g.input(RunInput.Tap)
        assertEquals(RunPhase.Running, g.phase)
        assertEquals(0, g.score)
        assertTrue(g.obstacles.isEmpty())
    }

    /** Reads the next row and takes its nearest lane that is not a wall. */
    private fun bot(g: RunGame) {
        val z = g.obstacles.firstOrNull { it.z > g.dist - 1.5f }?.z ?: return
        val row = g.obstacles.filter { it.z == z }.associate { it.lane to it.kind }
        val target = (-1..1).filter { row[it] != Barrier.Wall }.minByOrNull { kotlin.math.abs(it - g.lane) }!!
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
        }
    }

    @Test fun `the pose names only bones the asset carries`() {
        val f = File("src/main/assets/twin_body.bin").takeIf { it.exists() }
            ?: File("feature/twin/src/main/assets/twin_body.bin")
        val body = TwinBody.parse(f.readBytes())
        val pose = RunPose(body)
        val g = started()
        g.input(RunInput.Jump)
        repeat(30) {
            g.advance(frame)
            pose.step(frame, g)
        }
        assertTrue(pose.rot.all { it.isFinite() })
        assertTrue(pose.rot.any { it != 0f })
    }
}
