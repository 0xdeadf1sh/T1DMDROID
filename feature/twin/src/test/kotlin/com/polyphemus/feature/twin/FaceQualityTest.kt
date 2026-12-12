package com.polyphemus.feature.twin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class FaceQualityTest {
    private val n = 400

    /** Column-major pose: [yaw], [pitch], [roll] in degrees as R = Ry Rx Rz, 50 units down -z. */
    private fun pose(yaw: Double = 0.0, pitch: Double = 0.0, roll: Double = 0.0, colMajor: Boolean = true): FloatArray {
        val (a, b, c) = Triple(yaw * PI / 180, pitch * PI / 180, roll * PI / 180)
        val ry = arrayOf(doubleArrayOf(cos(a), 0.0, sin(a)), doubleArrayOf(0.0, 1.0, 0.0), doubleArrayOf(-sin(a), 0.0, cos(a)))
        val rx = arrayOf(doubleArrayOf(1.0, 0.0, 0.0), doubleArrayOf(0.0, cos(b), -sin(b)), doubleArrayOf(0.0, sin(b), cos(b)))
        val rz = arrayOf(doubleArrayOf(cos(c), -sin(c), 0.0), doubleArrayOf(sin(c), cos(c), 0.0), doubleArrayOf(0.0, 0.0, 1.0))
        fun mul(p: Array<DoubleArray>, q: Array<DoubleArray>) =
            Array(3) { i -> DoubleArray(3) { j -> (0 until 3).sumOf { p[i][it] * q[it][j] } } }
        val r = mul(mul(ry, rx), rz)
        val m = FloatArray(16)
        fun set(i: Int, j: Int, v: Float) = if (colMajor) m.set(j * 4 + i, v) else m.set(i * 4 + j, v)
        for (i in 0 until 3) for (j in 0 until 3) set(i, j, r[i][j].toFloat())
        set(2, 3, -50f)
        set(3, 3, 1f)
        return m
    }

    /** The fixture face, half the frame wide, moved by [dx] and scaled by [k] about its centre. */
    private fun face(size: Int = n, dx: Float = 0f, k: Float = 1f, matrix: FloatArray? = pose()) = FaceFrame(
        FloatArray(478 * 3).also { p ->
            fun put(i: Int, x: Float, y: Float) {
                p[i * 3] = 0.5f + (x - 0.5f) * k + dx
                p[i * 3 + 1] = 0.5f + (y - 0.5f) * k
            }
            put(FaceQuality.CHEEK_L, 0.25f, 0.5f)
            put(FaceQuality.CHEEK_R, 0.75f, 0.5f)
            put(FaceQuality.FOREHEAD_TOP, 0.5f, 0.25f)
            put(FaceQuality.CHIN, 0.5f, 0.8f)
            put(FaceQuality.FOREHEAD, 0.5f, 0.3f)
            put(FaceQuality.BRIDGE, 0.5f, 0.42f)
            put(FaceQuality.CHEEK_IN_R, 0.38f, 0.55f)
            put(FaceQuality.CHEEK_IN_L, 0.62f, 0.55f)
            put(FaceQuality.EYE_R_TOP, 0.42f, 0.40f)
            put(FaceQuality.EYE_OUT_R, 0.36f, 0.42f)
            put(FaceQuality.EYE_OUT_L, 0.64f, 0.42f)
            put(FaceQuality.LIP_UP, 0.5f, 0.66f)
            put(FaceQuality.LIP_LOW, 0.5f, 0.68f)
        },
        size, size, matrix = matrix,
    )

    /** Skin-toned frame with per-pixel noise; [paint] overrides (x, y fractions) → RGB. */
    private fun image(noise: Int = 10, paint: (Float, Float) -> Triple<Int, Int, Int>? = { _, _ -> null }): IntArray {
        val rnd = Random(7)
        return IntArray(n * n) { i ->
            val x = (i % n) / n.toFloat()
            val y = (i / n) / n.toFloat()
            val (r, g, b) = paint(x, y) ?: Triple(200, 150, 120)
            val d = if (noise > 0) rnd.nextInt(-noise, noise + 1) else 0
            fun c(v: Int) = (v + d).coerceIn(0, 255)
            (0xFF shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
        }
    }

    /** [size]² skin, texture fixed to the face not the pixels, at [exposure]; [glasses]: a bar. */
    private fun textured(size: Int, exposure: Float, glasses: Boolean): IntArray = IntArray(size * size) { i ->
        val x = (i % size + 0.5f) / size
        val y = (i / size + 0.5f) / size
        val tex = 1 + 0.08f * sin(2 * PI.toFloat() * x / 0.021f) * sin(2 * PI.toFloat() * y / 0.017f) +
            0.05f * sin(2 * PI.toFloat() * (x + y) / 0.033f)
        val bar = glasses && x in 0.3f..0.7f && y in 0.415f..0.425f
        val k = exposure * if (bar) 0.15f else tex
        fun c(v: Int) = (v * k).toInt().coerceIn(0, 255)
        (0xFF shl 24) or (c(200) shl 16) or (c(150) shl 8) or c(120)
    }

    private fun metrics(px: IntArray, size: Int = n, f: FaceFrame = face(size)) = FaceQuality(px, size, size, f).measure()

    private fun issue(px: IntArray, f: FaceFrame = face()) = metrics(px, f = f).issue()

    private fun scaled(k: Float) = Triple((200 * k).toInt(), (150 * k).toInt(), (120 * k).toInt())

    private fun near(a: Float, b: Float, tol: Float, what: String) =
        assertTrue("$what $a vs $b", abs(a - b) <= tol * maxOf(abs(a), abs(b)))

    @Test fun `an even, sharp, bare face passes`() = assertNull(issue(image()))

    @Test fun `a dim face is too dark`() = assertEquals(FaceIssue.DARK, issue(image { _, _ -> scaled(0.25f) }))

    @Test fun `a blown-out face is too bright`() =
        assertEquals(FaceIssue.BRIGHT, issue(image(noise = 0) { _, _ -> Triple(255, 255, 255) }))

    @Test fun `a bright background behind a dim face is backlit`() {
        val px = image { x, y -> if (x in 0.28f..0.72f && y in 0.22f..0.82f) scaled(0.42f) else Triple(250, 250, 250) }
        assertEquals(FaceIssue.BACKLIT, issue(px))
    }

    @Test fun `light from one side is uneven`() =
        assertEquals(FaceIssue.UNEVEN, issue(image { x, _ -> if (x < 0.5f) scaled(0.4f) else null }))

    @Test fun `a frame across the nose bridge reads as glasses`() {
        val px = image { x, y -> if (x in 0.3f..0.7f && y in 0.415f..0.425f) Triple(20, 20, 20) else null }
        assertEquals(FaceIssue.GLASSES, issue(px))
    }

    @Test fun `dark irises without a frame are not glasses`() {
        val px = image { x, y -> if (y in 0.40f..0.44f && (x in 0.40f..0.44f || x in 0.56f..0.60f)) Triple(25, 20, 18) else null }
        assertNull(issue(px))
    }

    @Test fun `a side-lit bare nose bridge is not glasses`() {
        val px = image { x, y -> if (x in 0.44f..0.5f && y in 0.33f..0.6f) scaled(0.55f) else null }
        val m = metrics(px)
        assertTrue("bridge ${m.bridgeEdges}", m.bridgeEdges < FaceMetrics.MAX_BRIDGE)
        assertNull(m.issue())
    }

    @Test fun `glasses and sharpness metrics do not move with exposure`() {
        for (glasses in listOf(false, true)) {
            val bright = metrics(textured(n, 1f, glasses))
            val dim = metrics(textured(n, 0.5f, glasses))
            near(bright.bridgeEdges + 1, dim.bridgeEdges + 1, 0.02f, "bridge glasses=$glasses")
            near(bright.sharpness, dim.sharpness, 0.1f, "sharpness glasses=$glasses")
        }
        assertEquals(FaceIssue.GLASSES, metrics(textured(n, 0.5f, glasses = true)).issue())
        assertNull(metrics(textured(n, 0.5f, glasses = false)).issue())
    }

    @Test fun `glasses and sharpness metrics do not move with face size`() {
        for (glasses in listOf(false, true)) {
            val small = metrics(textured(n, 1f, glasses), n)
            val big = metrics(textured(2 * n, 1f, glasses), 2 * n)
            near(small.bridgeEdges + 1, big.bridgeEdges + 1, 0.05f, "bridge glasses=$glasses")
            near(small.sharpness, big.sharpness, 0.15f, "sharpness glasses=$glasses")
        }
    }

    @Test fun `the glasses verdict holds at sizes whose tap is not a whole pixel`() {
        for (size in listOf(330, 450, 500, 580, 700)) {
            val bare = metrics(textured(size, 1f, glasses = false), size)
            val worn = metrics(textured(size, 1f, glasses = true), size)
            val at = metrics(textured(n, 1f, glasses = false), n)
            assertTrue("bare $size ${bare.bridgeEdges}", bare.bridgeEdges < FaceMetrics.MAX_BRIDGE * 0.5f)
            assertTrue("worn $size ${worn.bridgeEdges}", worn.bridgeEdges > FaceMetrics.MAX_BRIDGE * 1.5f)
            near(bare.sharpness, at.sharpness, 0.25f, "sharpness $size")
        }
    }

    @Test fun `a light-blue mask covers the lower face`() =
        assertEquals(FaceIssue.COVERED, issue(image { _, y -> if (y > 0.6f) Triple(120, 160, 230) else null }))

    @Test fun `a dark beard does not count as covered`() =
        assertNull(issue(image { _, y -> if (y > 0.6f) Triple(60, 45, 35) else null }))

    @Test fun `dark hair on the forehead passes but is not pooled as skin`() {
        val m = metrics(image { _, y -> if (y < 0.36f) Triple(40, 30, 25) else null })
        assertNull(m.issue())
        assertTrue(!m.foreheadIsSkin(was = false) && !m.foreheadIsSkin(was = true))
        assertTrue(metrics(image()).foreheadIsSkin(was = false))
    }

    @Test fun `a flat, textureless face is blurry`() = assertEquals(FaceIssue.BLUR, issue(image(noise = 0)))

    @Test fun `a face past the frame edge is off frame`() {
        assertEquals(FaceIssue.OFF_FRAME, issue(image(), face(dx = 0.4f)))
        assertTrue(metrics(image()).margin > FaceMetrics.MIN_MARGIN)
    }

    @Test fun `a face too close is near, before it is off frame`() =
        assertEquals(FaceIssue.NEAR, issue(image(), face(k = 1.6f)))

    @Test fun `a small face is far`() = assertEquals(FaceIssue.FAR, issue(image(), face(k = 0.5f)))

    @Test fun `the head angle comes from the pose matrix, all three axes, either packing`() {
        assertEquals(FaceIssue.TURNED, issue(image(), face(matrix = null)))
        assertNull(issue(image(), face(matrix = pose(yaw = 10.0, pitch = -8.0, roll = 5.0))))
        assertEquals(FaceIssue.TURNED, issue(image(), face(matrix = pose(yaw = 20.0))))
        assertEquals(FaceIssue.TURNED, issue(image(), face(matrix = pose(pitch = -20.0))))
        assertEquals(FaceIssue.TURNED, issue(image(), face(matrix = pose(roll = 20.0, colMajor = false))))
        val m = pose(yaw = 12.0, pitch = 7.0, roll = -4.0, colMajor = false)
        assertEquals(12f, yawDeg(m), 0.01f)
        assertEquals(7f, pitchDeg(m), 0.01f)
        assertEquals(-4f, rollDeg(m), 0.01f)
    }

    @Test fun `a raised issue clears only past its release limit`() {
        val good = metrics(image())
        val latch = IssueLatch()
        assertNull(latch.update(good))
        val limit = FaceMetrics.MIN_LUMA
        fun lit(l: Float) = good.copy(luma = l, frameLuma = l)
        assertEquals(FaceIssue.DARK, latch.update(lit(limit - 1)))
        val between = lit(limit * (1 + FaceMetrics.HYSTERESIS / 2))
        assertNull(between.issue())
        assertEquals(FaceIssue.DARK, latch.update(between))
        assertNull(latch.update(lit(limit * (1 + 2 * FaceMetrics.HYSTERESIS))))
        assertNull(latch.update(between))
        assertEquals(FaceIssue.TURNED, latch.update(good.copy(yaw = Float.NaN)))
        latch.reset()
        assertNull(latch.update(between))
    }
}
