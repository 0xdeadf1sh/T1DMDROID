package com.t1dm.feature.twin

import com.t1dm.core.model.TwinVital
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class VitalsTest {
    /** Beat times from [ibiMs] at each beat, out to [seconds]. */
    private fun beatTimes(seconds: Double, ibiMs: (Double) -> Double): DoubleArray {
        val t = ArrayList<Double>()
        var x = 0.0
        while (x < seconds + 2) {
            t.add(x)
            x += ibiMs(x) / 1000
        }
        return t.toDoubleArray()
    }

    /** Skin RGB at a jittered ~30 fps: pulse along the blood tint, breathing in depth and level. */
    private fun feed(track: PulseTrack, seconds: Double, beats: DoubleArray, rng: Random, noise: Float = 0.3f) {
        var t = 0.0
        var k = 0
        while (t < seconds) {
            while (k < beats.size - 2 && beats[k + 1] <= t) k++
            val phase = (t - beats[k]) / (beats[k + 1] - beats[k])
            val breath = sin(2 * PI * 0.25 * t)
            val p = (sin(2 * PI * phase) + 0.3 * sin(4 * PI * phase)) * 0.004 * (1 + 0.2 * breath)
            val base = 1 + 0.002 * breath
            fun ch(level: Double, tint: Double) = (level * (base + tint * p) + rng.gauss() * noise).toFloat()
            track.add((t * 1e9).toLong(), ch(180.0, 0.33), ch(120.0, 0.77), ch(100.0, 0.53), usable = true)
            t += (1.0 / 30) * (1 + 0.1 * (rng.nextDouble() - 0.5))
        }
    }

    private fun Random.gauss(): Double = sqrt(-2 * ln(nextDouble().coerceAtLeast(1e-12))) * cos(2 * PI * nextDouble())

    @Test
    fun heartRateRmssdAndRespirationFromSyntheticPulse() {
        val rng = Random(7)
        val beats = beatTimes(70.0) { 833 + 40 * sin(2 * PI * 0.25 * it) + rng.gauss() * 15 }
        val track = PulseTrack()
        feed(track, 66.0, beats, rng, noise = ROI_NOISE)
        val r = track.readings()
        val hr = r.getValue(TwinVital.HEART_RATE)
        assertEquals(72.0, hr.value!!, 2.0)
        assertTrue("hr conf ${hr.confidence}", hr.confidence > 0.9f)
        val resp = r.getValue(TwinVital.RESP_RATE)
        assertEquals(15.0, resp.value!!, 2.0)
        assertTrue("resp conf ${resp.confidence}", resp.confidence > 0.3f)
        val rmssd = r.getValue(TwinVital.RMSSD)
        assertTrue("rmssd ${rmssd.value}", rmssd.value!! in 20.0..70.0)
        assertTrue("rmssd conf ${rmssd.confidence}", rmssd.confidence > 0.2f)
    }

    @Test
    fun noisyPulseKeepsHeartRateButWithholdsRmssd() {
        val track = PulseTrack()
        feed(track, 66.0, beatTimes(70.0) { 833.0 }, Random(9), noise = 0.1f)
        val r = track.readings()
        assertEquals(72.0, r.getValue(TwinVital.HEART_RATE).value!!, 2.0)
        assertTrue(r.getValue(TwinVital.RMSSD).withheld)
        assertNull(r.getValue(TwinVital.RMSSD).value)
    }

    @Test
    fun steadyRhythmReadsLowRmssd() {
        val track = PulseTrack()
        feed(track, 66.0, beatTimes(70.0) { 800.0 }, Random(3), noise = ROI_NOISE)
        val rmssd = track.readings().getValue(TwinVital.RMSSD).value!!
        assertTrue("rmssd $rmssd", rmssd < 10.0)
    }

    @Test
    fun heartRateShowsEarlyWithLowConfidence() {
        val track = PulseTrack()
        feed(track, 4.0, beatTimes(6.0) { 833.0 }, Random(1))
        val hr = track.readings().getValue(TwinVital.HEART_RATE)
        assertNotNull(hr.value)
        assertFalse(hr.withheld)
        assertTrue("hr conf ${hr.confidence}", hr.confidence < 0.2f)
    }

    @Test
    fun noiseAloneIsWithheld() {
        val track = PulseTrack()
        val rng = Random(11)
        var t = 0.0
        while (t < 25.0) {
            val n = { (150 + rng.gauss() * 2).toFloat() }
            track.add((t * 1e9).toLong(), n(), n(), n(), usable = true)
            t += 1.0 / 30
        }
        val hr = track.readings().getValue(TwinVital.HEART_RATE)
        assertTrue(hr.withheld)
        assertNull(hr.value)
    }

    @Test
    fun unusableFrameStartsOver() {
        val track = PulseTrack()
        feed(track, 25.0, beatTimes(27.0) { 833.0 }, Random(5))
        assertNotNull(track.readings().getValue(TwinVital.HEART_RATE).value)
        track.add(25_100_000_000L, 0f, 0f, 0f, usable = false)
        val hr = track.readings().getValue(TwinVital.HEART_RATE)
        assertNull(hr.value)
        assertFalse(hr.withheld)
        assertEquals(0f, hr.confidence)
    }

    @Test
    fun blinksShowEarlyWithLowConfidence() {
        val track = BlinkTrack()
        var t = 0.0
        while (t < 3.0) {
            track.add((t * 1e9).toLong(), 0.05f, usable = true)
            t += 1.0 / 30
        }
        val r = track.readings().getValue(TwinVital.BLINK_RATE)
        assertEquals(0.0, r.value!!, 0.0)
        assertTrue("conf ${r.confidence}", r.confidence in 0.05f..0.15f)
    }

    @Test
    fun blinksAndPerclos() {
        val track = BlinkTrack()
        var t = 0.0
        while (t < 35.0) {
            val shut = (t % 2.5) < 0.2
            track.add((t * 1e9).toLong(), if (shut) 0.9f else 0.05f, usable = true)
            t += 1.0 / 30
        }
        val r = track.readings()
        assertEquals(24.0, r.getValue(TwinVital.BLINK_RATE).value!!, 2.5)
        assertEquals(8.0, r.getValue(TwinVital.PERCLOS).value!!, 1.5)
    }

    @Test
    fun tremorKeepsTheBandAndDropsVoluntaryMotion() {
        val track = TremorTrack()
        val a = 0.02
        var t = 0.0
        while (t < 11.0) {
            track.add((t * 1e9).toLong(), (a * sin(2 * PI * 9 * t)).toFloat(), (0.2 * sin(2 * PI * t)).toFloat(), 0f)
            t += 0.01
        }
        val want = a / sqrt(2.0) * 180 / PI
        assertEquals(want, track.readings().getValue(TwinVital.TREMOR).value!!, want * 0.15)
    }

    @Test
    fun tremorWithheldWhenGyroIsTooSlow() {
        val track = TremorTrack()
        var t = 0.0
        while (t < 11.0) {
            track.add((t * 1e9).toLong(), 0f, 0f, 0f)
            t += 0.05
        }
        val r = track.readings().getValue(TwinVital.TREMOR)
        assertTrue(r.withheld)
        assertNull(r.value)
    }

    private companion object {
        /** Counts of noise on a skin mean in bright light; 0.02 already floors RMSSD near 17 ms. */
        const val ROI_NOISE = 0.01f
    }
}
