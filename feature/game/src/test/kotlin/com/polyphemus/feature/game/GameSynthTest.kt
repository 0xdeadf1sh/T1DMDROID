package com.polyphemus.feature.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GameSynthTest {

    private val rate = 48_000
    private val block = 256

    private fun synth() = GameSynth(rate)

    /** A HAL burst at a time, exactly as the audio thread does. */
    private fun GameSynth.take(seconds: Float): FloatArray {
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

    private fun FloatArray.peak(from: Int = 0): Float {
        var m = 0f
        for (i in from until size) m = maxOf(m, abs(this[i]))
        return m
    }

    /** Hysteresis, so induction noise riding on the engine cannot manufacture a crossing. */
    private fun FloatArray.crossings(from: Int): Int {
        val gate = peak(from) * 0.3f
        if (gate <= 0f) return 0
        var n = 0
        var high = false
        for (i in from until size) {
            if (!high && this[i] > gate) {
                high = true
                n++
            } else if (high && this[i] < -gate) {
                high = false
            }
        }
        return n
    }


    @Test
    fun `a synth nobody has asked for anything of is exactly silent`() {
        val out = synth().take(0.3f)
        assertEquals(0f, out.peak(), 0f)
    }

    @Test
    fun `the master fade silences everything, engine and one-shots alike`() {
        val s = synth()
        s.rpm = 6_000f
        s.load = 1f
        s.engine = 1f
        s.master = 0f
        s.trigger(GameSfx.Crash)
        assertEquals(0f, s.take(0.5f).peak(), 0f)
    }

    @Test
    fun `the engine level silences the engine without stopping the generator`() {
        val s = synth()
        s.master = 1f
        s.rpm = 6_000f
        s.engine = 0f
        assertEquals("no engine", 0f, s.take(0.4f).peak(), 1e-6f)
        s.trigger(GameSfx.Coin)
        assertTrue("a coin must still sound", s.take(0.4f).peak() > 0.02f)
    }


    @Test
    fun `pitch tracks rpm`() {
        fun rateAt(rpm: Float): Int {
            val s = synth()
            s.master = 1f
            s.engine = 1f
            s.load = 0f
            s.rpm = rpm
            val out = s.take(1f)
            // Skip the first tenth: the master and pitch ramps are still settling there.
            return out.crossings(rate / 10)
        }
        val idle = rateAt(800f)
        val mid = rateAt(3_000f)
        val red = rateAt(9_000f)
        assertTrue("idle=$idle mid=$mid", mid > idle)
        assertTrue("mid=$mid red=$red", red > mid)
        // 800->9000 rpm is an 11x fundamental; collapsing to a constant clears no doubling.
        assertTrue("idle=$idle red=$red", red > idle * 3)
    }

    @Test
    fun `a throttle stab sweeps rather than steps`() {
        val s = synth()
        s.master = 1f
        s.engine = 1f
        s.rpm = 900f
        s.take(0.2f)
        // A jump straight to the limiter must still arrive as a glide.
        s.rpm = 9_000f
        s.load = 1f
        val out = s.take(0.5f)
        var worst = 0f
        for (i in 1 until out.size) worst = maxOf(worst, abs(out[i] - out[i - 1]))
        assertTrue("largest sample-to-sample step was $worst", worst < 0.35f)
    }

    @Test
    fun `load brightens the engine without changing its level much`() {
        fun render(load: Float): FloatArray {
            val s = synth()
            s.master = 1f
            s.engine = 1f
            s.rpm = 5_000f
            s.load = load
            return s.take(0.6f)
        }
        val quiet = render(0f)
        val hard = render(1f)
        fun energy(a: FloatArray): Double {
            var e = 0.0
            for (i in a.size / 3 until a.size) e += a[i].toDouble() * a[i]
            return e
        }
        // Brightness is a redistribution, not a boost: within a few dB, or volume is tracking load.
        val ratio = energy(hard) / energy(quiet)
        assertTrue("energy ratio $ratio", ratio in 0.4..2.5)
    }


    @Test
    fun `every one-shot sounds, then falls silent`() {
        GameSfx.entries.forEach { sfx ->
            val s = synth()
            s.master = 1f
            s.take(0.1f)
            s.trigger(sfx)
            val out = s.take(2f)
            assertTrue("$sfx never sounded", out.peak() > 0.05f)
            // Nothing may still ring 2s later, or a run accumulates voices till the pool is stolen.
            assertEquals("$sfx is still ringing", 0f, out.peak(out.size - rate / 4), 1e-4f)
        }
    }

    @Test
    fun `each canister of a run rings higher than the one before`() {
        fun rateAt(step: Int): Int {
            val s = synth()
            s.master = 1f
            s.take(0.1f)
            s.coinStep = step
            s.trigger(GameSfx.Coin, 1f)
            // A fresh synth draws the same voicing every time, so only the step differs.
            return s.take(0.05f).crossings(0)
        }
        var last = 0
        for (step in 0 until COIN_STEPS) {
            val n = rateAt(step)
            assertTrue("step $step: $n after $last", n > last)
            last = n
        }
    }

    @Test
    fun `canisters at one step never ring twice the same`() {
        val s = synth()
        s.master = 1f
        s.take(0.1f)
        var last: FloatArray? = null
        repeat(12) {
            s.trigger(GameSfx.Coin, 1f)
            val out = s.take(0.8f)
            last?.let { prev ->
                var diff = 0f
                for (i in out.indices) diff = maxOf(diff, abs(out[i] - prev[i]))
                assertTrue("canister $it matched the one before", diff > 0.01f)
            }
            last = out
        }
    }

    @Test
    fun `intensity scales a one-shot`() {
        fun peakOf(intensity: Float): Float {
            val s = synth()
            s.master = 1f
            s.take(0.1f)
            s.trigger(GameSfx.Landing, intensity)
            return s.take(0.6f).peak()
        }
        val soft = peakOf(0.25f)
        val hard = peakOf(1f)
        assertTrue("soft=$soft hard=$hard", hard > soft * 2f)
    }

    @Test
    fun `no one-shot starts with a step discontinuity`() {
        GameSfx.entries.forEach { sfx ->
            val s = synth()
            s.master = 1f
            s.take(0.2f)
            s.trigger(sfx)
            val out = s.take(0.3f)
            // A click is a first sample already most of the way to the peak.
            assertTrue("$sfx onset ${out[0]}", abs(out[0]) < 0.05f)
        }
    }

    @Test
    fun `the pool survives more triggers than it has voices`() {
        val s = synth()
        s.master = 1f
        s.engine = 1f
        s.rpm = 9_000f
        s.load = 1f
        repeat(40) {
            GameSfx.entries.forEach { sfx -> s.trigger(sfx) }
            s.take(0.02f)
        }
        // Cut the engine so the tail below is the one-shot pool and nothing else.
        s.engine = 0f
        val out = s.take(3f)
        assertEquals("everything must still decay away", 0f, out.peak(out.size - rate / 4), 1e-3f)
    }


    @Test
    fun `output never leaves full scale, however much is happening`() {
        val s = synth()
        s.master = 1f
        s.engine = 1f
        s.rpm = 9_000f
        s.load = 1f
        repeat(6) { GameSfx.entries.forEach { sfx -> s.trigger(sfx) } }
        val out = s.take(1.5f)
        assertTrue("peak ${out.peak()}", out.peak() <= 1f)
    }

    @Test
    fun `the golf one-shots sound, stay inside full scale, and stop`() {
        val golf = listOf(GameSfx.Strike, GameSfx.Bounce, GameSfx.Splash, GameSfx.Holed)
        golf.forEach { sfx ->
            val s = synth()
            s.master = 1f
            s.take(0.1f)
            s.trigger(sfx)
            val out = s.take(2f)
            assertTrue("$sfx never sounded", out.peak() > 0.05f)
            assertTrue("$sfx clipped at ${out.peak()}", out.peak() <= 1f)
            assertEquals("$sfx is still ringing", 0f, out.peak(out.size - rate / 4), 1e-4f)
        }
    }

    @Test
    fun `a whole round's worth of golf one-shots at once never clips`() {
        val s = synth()
        s.master = 1f
        // No engine: golf is one-shots over silence, and they must hold the budget alone.
        repeat(8) {
            listOf(GameSfx.Strike, GameSfx.Bounce, GameSfx.Splash, GameSfx.Holed)
                .forEach { sfx -> s.trigger(sfx) }
            s.take(0.03f)
        }
        val out = s.take(2f)
        assertTrue("peak ${out.peak()}", out.peak() <= 1f)
        assertEquals("everything must still decay away", 0f, out.peak(out.size - rate / 4), 1e-3f)
    }

    @Test
    fun `reset drops every voice`() {
        val s = synth()
        s.master = 1f
        s.engine = 1f
        s.rpm = 5_000f
        s.trigger(GameSfx.Crash)
        s.take(0.1f)
        s.reset()
        s.master = 0f
        assertEquals(0f, s.take(0.3f).peak(), 0f)
    }
}
