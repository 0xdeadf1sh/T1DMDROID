package com.t1dm.feature.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GameMusicTest {

    private val rate = 48_000
    private val block = 256

    private fun GameMusic.take(seconds: Float): FloatArray {
        val frames = (seconds * rate).toInt() / block * block
        val out = FloatArray(frames)
        val buf = FloatArray(block)
        var i = 0
        while (i < frames) {
            render(buf, block)
            buf.copyInto(out, i, 0, block)
            i += block
        }
        return out
    }

    private fun FloatArray.peak(from: Int = 0, to: Int = size): Float {
        var m = 0f
        for (i in from until to) m = maxOf(m, abs(this[i]))
        return m
    }

    @Test
    fun `no song asked for is exact silence`() {
        assertEquals(0f, GameMusic(rate).take(0.5f).peak(), 0f)
    }

    @Test
    fun `every song sounds, stays finite and keeps headroom for the one-shots`() {
        for (k in SONGS.indices) {
            val out = GameMusic(rate).apply { song = k }.take(40f)
            assertTrue("song $k has a non-finite sample", out.all { it.isFinite() })
            val peak = out.peak()
            assertTrue("song $k peaks at $peak", peak > 0.05f && peak < 0.6f)
        }
    }

    @Test
    fun `every song is sixty-four steps over eight chords, all of them parseable`() {
        for (s in SONGS) {
            assertEquals(8, s.chords.length)
            for (line in listOf(s.a, s.b)) {
                assertEquals(64, line.length)
                assertTrue(line.all { it == '.' || Character.digit(it, 36) in 0..13 })
            }
            assertTrue(s.chords.all { Character.digit(it, 36) in 0..6 })
        }
    }

    @Test
    fun `a song withdrawn fades to silence at the end of its loop`() {
        val m = GameMusic(rate).apply { song = 1 }
        m.take(2f)
        m.song = -1
        // One 8-bar loop at 0.8 s a beat is 25.6 s; then the notes and the echo ring out.
        val out = m.take(60f)
        assertTrue(out.peak(from = out.size - rate) < 1e-3f)
    }

    @Test
    fun `the hour picks dawn, day, dusk and night`() {
        assertEquals(3, songFor(2f))
        assertEquals(0, songFor(6f))
        assertEquals(1, songFor(12f))
        assertEquals(2, songFor(18f))
        assertEquals(3, songFor(22f))
        assertEquals(1, songFor(Float.NaN))
    }
}
