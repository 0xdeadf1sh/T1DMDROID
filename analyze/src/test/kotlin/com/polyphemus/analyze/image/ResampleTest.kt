package com.polyphemus.analyze.image

import com.polyphemus.analyze.face.FaceCrop
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class ResampleTest {
    private fun noise(w: Int, h: Int, seed: Int = 1): Img {
        val r = Random(seed)
        return Img(w, h, IntArray(w * h) { Img.pack(r.nextInt(256).toDouble(), r.nextInt(256).toDouble(), r.nextInt(256).toDouble()) })
    }

    private fun flat(w: Int, h: Int, v: Int) = Img(w, h, IntArray(w * h) { Img.pack(v.toDouble(), v.toDouble(), v.toDouble()) })

    @Test
    fun `keys cubic at the integer taps`() {
        for (a in listOf(-0.75, -0.5)) {
            assertEquals(1.0, Resample.cubic(0.0, a), 0.0)
            assertEquals(0.0, Resample.cubic(1.0, a), 1e-15)
            assertEquals(0.0, Resample.cubic(2.0, a), 0.0)
        }
        assertEquals(-0.09375, Resample.cubic(1.5, -0.75), 1e-15)
        assertEquals(-0.0625, Resample.cubic(1.5, -0.5), 1e-15)
    }

    @Test
    fun `area taps for an integer and a fractional shrink`() {
        val t = Resample.areaTaps(4, 2)
        assertEquals(listOf(0, 2), t.start.toList())
        t.weights.forEach { assertArrayEquals(doubleArrayOf(0.5, 0.5), it, 1e-12) }
        val f = Resample.areaTaps(5, 2)
        assertArrayEquals(doubleArrayOf(0.4, 0.4, 0.2), f.weights[0], 1e-12)
        assertEquals(2, f.start[1])
        assertArrayEquals(doubleArrayOf(0.2, 0.4, 0.4), f.weights[1], 1e-12)
    }

    @Test
    fun `pillow taps widen on a shrink and sum to one`() {
        val t = Resample.pilBicubicTaps(448, 384)
        t.weights.forEach { assertEquals(1.0, it.sum(), 1e-12) }
        assertEquals(5, t.weights[100].size)
        Resample.pilBicubicTaps(100, 384).weights.forEach { assertEquals(1.0, it.sum(), 1e-12) }
    }

    @Test
    fun `same-size cubic resize and identity warp change nothing`() {
        val src = noise(20, 14)
        assertArrayEquals(src.px, Resample.resizeCvCubic(src, 20, 14).px)
        val sq = noise(16, 16, 2)
        assertArrayEquals(sq.px, Resample.warpCubic(sq, doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0), 16).px)
    }

    @Test
    fun `flat images stay flat through every resampler`() {
        val f = flat(300, 300, 77)
        listOf(
            Resample.resizeArea(f, 224, 224),
            Resample.resizeCvCubic(flat(150, 150, 77), 224, 224),
            Resample.resizePilBicubic(f, 384, 384),
            Resample.warpLinear(f, doubleArrayOf(1.2, 0.0, 10.0, 0.0, 1.2, 10.0, 0.0, 0.0, 1.0), 200),
        ).forEach { out -> out.px.forEach { assertEquals(77, it and 0xFF) } }
    }

    @Test
    fun `linear warp samples bilinearly at the mapped point, as INTER_LINEAR does`() {
        val v = intArrayOf(0, 100, 200, 40)
        val src = Img(2, 2, IntArray(4) { Img.pack(v[it].toDouble(), v[it].toDouble(), v[it].toDouble()) })
        val out = Resample.warpLinear(src, doubleArrayOf(0.5, 0.0, 0.0, 0.0, 0.5, 0.0, 0.0, 0.0, 1.0), 3)
        // (u, v) -> (u / 2, v / 2): corners exact, midpoints the weighted means of their taps.
        val want = intArrayOf(0, 50, 100, 100, 85, 70, 200, 120, 40)
        assertArrayEquals(want, IntArray(9) { out.px[it] and 0xFF })
        val shifted = Resample.warpLinear(flat(2, 2, 200), doubleArrayOf(1.0, 0.0, -0.5, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0), 2)
        assertEquals(100, shifted.px[0] and 0xFF)
        assertEquals(200, shifted.px[1] and 0xFF)
    }

    @Test
    fun `face warp is bilinear exactly when side exceeds S`() {
        val quad = listOf(com.polyphemus.analyze.face.P2(0.0, 0.0))
        assertEquals(true, com.polyphemus.analyze.face.Alignment(quad, 600.0, 512).shrinks)
        assertEquals(true, com.polyphemus.analyze.face.Alignment(quad, 300.4, 300).shrinks)
        assertEquals(false, com.polyphemus.analyze.face.Alignment(quad, 299.6, 300).shrinks)
    }

    @Test
    fun `warp writes black outside the source frame`() {
        val f = flat(10, 10, 200)
        val out = Resample.warpCubic(f, doubleArrayOf(1.0, 0.0, 100.0, 0.0, 1.0, 100.0, 0.0, 0.0, 1.0), 4)
        out.px.forEach { assertEquals(0, it and 0xFFFFFF) }
    }

    @Test
    fun `face tensor is NCHW and maps 0 and 255 to -1 and 1`() {
        val img = Img(224, 224, IntArray(224 * 224) { if (it == 0) Img.pack(255.0, 0.0, 255.0) else Img.pack(0.0, 0.0, 0.0) })
        val t = FaceCrop.tensor(img)
        val n = 224 * 224
        assertEquals(3 * n, t.size)
        assertEquals(1f, t[0], 0f)
        assertEquals(-1f, t[n], 0f)
        assertEquals(1f, t[2 * n], 0f)
        assertEquals(-1f, t[1], 0f)
    }

    @Test
    fun `flips`() {
        val img = Img(3, 2, IntArray(6) { it })
        assertEquals(listOf(2, 1, 0, 5, 4, 3), img.flipH().px.toList())
        assertEquals(listOf(3, 4, 5, 0, 1, 2), img.flipV().px.toList())
    }
}
