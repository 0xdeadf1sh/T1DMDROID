package com.polyphemus.feature.twin

import com.polyphemus.core.model.TwinVital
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
    private fun feed(
        track: PulseTrack,
        seconds: Double,
        beats: DoubleArray,
        rng: Random,
        noise: Float = 0.3f,
        usable: (Double) -> Boolean = { true },
    ) {
        var t = 0.0
        var k = 0
        while (t < seconds) {
            while (k < beats.size - 2 && beats[k + 1] <= t) k++
            val phase = (t - beats[k]) / (beats[k + 1] - beats[k])
            val breath = sin(2 * PI * 0.25 * t)
            val p = (sin(2 * PI * phase) + 0.3 * sin(4 * PI * phase)) * 0.004 * (1 + 0.2 * breath)
            val base = 1 + 0.002 * breath
            fun ch(level: Double, tint: Double) = (level * (base + tint * p) + rng.gauss() * noise).toFloat()
            track.add((t * 1e9).toLong(), ch(180.0, 0.33), ch(120.0, 0.77), ch(100.0, 0.53), usable(t))
            t += (1.0 / 30) * (1 + 0.1 * (rng.nextDouble() - 0.5))
        }
    }

    private fun Random.gauss(): Double = sqrt(-2 * ln(nextDouble().coerceAtLeast(1e-12))) * cos(2 * PI * nextDouble())

    /** Brownian noise with its 1.6 s moving average removed, as POS's window leaves it. */
    private fun detrendedBrown(n: Int, rng: Random): DoubleArray {
        val x = DoubleArray(n)
        for (i in 1 until n) x[i] = x[i - 1] + rng.gauss()
        val half = 24
        return DoubleArray(n) { i ->
            val a = maxOf(0, i - half)
            val b = minOf(n, i + half)
            x[i] - (a until b).sumOf { x[it] } / (b - a)
        }
    }

    private fun brown(n: Int, rng: Random): DoubleArray {
        val x = DoubleArray(n)
        for (i in 1 until n) x[i] = x[i - 1] + rng.gauss()
        val m = x.average()
        return DoubleArray(n) { x[it] - m }
    }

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
        assertTrue(hr.full)
        val resp = r.getValue(TwinVital.RESP_RATE)
        assertEquals(15.0, resp.value!!, 2.0)
        assertTrue("resp conf ${resp.confidence}", resp.confidence > 0.3f)
        val rmssd = r.getValue(TwinVital.RMSSD)
        assertTrue("rmssd ${rmssd.value}", rmssd.value!! in 20.0..70.0)
        assertTrue("rmssd conf ${rmssd.confidence}", rmssd.confidence > 0.2f)
        assertTrue(rmssd.full)
    }

    @Test
    fun cleanPulseWithStrongSinusArrhythmiaKeepsFullConfidence() {
        val rng = Random(21)
        val track = PulseTrack()
        feed(track, 25.0, beatTimes(27.0) { 833 * (1 + 0.1 * sin(2 * PI * 0.25 * it)) }, rng, noise = ROI_NOISE)
        val hr = track.readings().getValue(TwinVital.HEART_RATE)
        assertEquals(72.0, hr.value!!, 3.0)
        assertTrue("hr conf ${hr.confidence}", hr.confidence >= 0.9f)
    }

    @Test
    fun colouredNoiseGetsNoHeartRate() {
        val rng = Random(13)
        val trials = 300
        var zero = 0
        repeat(trials) {
            val p = PulseTrack.pulse(detrendedBrown((PulseTrack.HR_S * PulseTrack.FS).toInt(), rng))
            if (p == null || p.second <= PulseTrack.SNR_MIN) zero++
        }
        assertTrue("zero confidence in $zero of $trials", zero >= 0.95 * trials)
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
    fun shortDropoutsAreBridgedWithoutBiasingTheEstimates() {
        val track = PulseTrack()
        // 0.3 s of unusable frames every 7 s.
        feed(track, 66.0, beatTimes(70.0) { 800.0 }, Random(3), noise = ROI_NOISE) { t -> t % 7.0 !in 3.0..3.3 }
        val r = track.readings()
        assertEquals(75.0, r.getValue(TwinVital.HEART_RATE).value!!, 2.0)
        assertTrue(r.getValue(TwinVital.HEART_RATE).full)
        val rmssd = r.getValue(TwinVital.RMSSD)
        assertTrue("rmssd ${rmssd.value}", rmssd.value!! < 10.0)
        assertTrue(rmssd.full)
    }

    @Test
    fun aLongDropoutStartsOver() {
        val track = PulseTrack()
        feed(track, 25.0, beatTimes(27.0) { 833.0 }, Random(5))
        assertNotNull(track.readings().getValue(TwinVital.HEART_RATE).value)
        track.add(25_100_000_000L, 0f, 0f, 0f, usable = false)
        assertNotNull(track.readings().getValue(TwinVital.HEART_RATE).value)
        track.add(25_400_000_000L, 0f, 0f, 0f, usable = false)
        assertNotNull(track.readings().getValue(TwinVital.HEART_RATE).value)
        track.add(25_600_000_000L, 0f, 0f, 0f, usable = false)
        val hr = track.readings().getValue(TwinVital.HEART_RATE)
        assertNull(hr.value)
        assertFalse(hr.withheld)
        assertEquals(0f, hr.confidence)
    }

    @Test
    fun heartRateShowsEarlyWithLowConfidence() {
        val track = PulseTrack()
        feed(track, 4.0, beatTimes(6.0) { 833.0 }, Random(1))
        val hr = track.readings().getValue(TwinVital.HEART_RATE)
        assertNotNull(hr.value)
        assertFalse(hr.withheld)
        assertFalse(hr.full)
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
    fun lowFrameRateWithholdsThePulse() {
        val track = PulseTrack()
        val beats = beatTimes(27.0) { 833.0 }
        var t = 0.0
        var k = 0
        while (t < 25.0) {
            while (k < beats.size - 2 && beats[k + 1] <= t) k++
            val p = sin(2 * PI * (t - beats[k]) / (beats[k + 1] - beats[k])) * 0.004
            track.add((t * 1e9).toLong(), (180 * (1 + 0.33 * p)).toFloat(), (120 * (1 + 0.77 * p)).toFloat(), (100 * (1 + 0.53 * p)).toFloat(), true)
            t += 1.0 / 8
        }
        val r = track.readings()
        for (v in listOf(TwinVital.HEART_RATE, TwinVital.RESP_RATE, TwinVital.RMSSD)) {
            assertTrue("$v", r.getValue(v).withheld)
            assertNull(r.getValue(v).value)
        }
    }

    @Test
    fun respirationFromACleanSignalReadsFifteen() {
        val rng = Random(17)
        val n = (PulseTrack.RESP_S * PulseTrack.FS).toInt()
        val beats = beatTimes(PulseTrack.RESP_S) { 857 * (1 + 0.05 * sin(2 * PI * 0.25 * it)) }
        var k = 0
        val h = DoubleArray(n) { i ->
            val t = i / PulseTrack.FS
            while (k < beats.size - 2 && beats[k + 1] <= t) k++
            val phase = (t - beats[k]) / (beats[k + 1] - beats[k])
            (sin(2 * PI * phase) + 0.3 * sin(4 * PI * phase + 1)) * (1 + 0.2 * sin(2 * PI * 0.25 * t))
        }
        val g = DoubleArray(n) { 120 * (1 + 0.004 * sin(2 * PI * 0.25 * it / PulseTrack.FS)) + 0.02 * rng.gauss() }
        val e = PulseTrack.respiration(h, g)!!
        assertEquals(15.0, e.value, 0.7)
        assertTrue("quality ${e.quality}", e.quality >= 0.7)
    }

    @Test
    fun noiseYieldsNoRespiration() {
        val rng = Random(19)
        val n = (PulseTrack.RESP_S * PulseTrack.FS).toInt()
        val trials = 200
        var hits = 0
        repeat(trials) {
            val h = DoubleArray(n) { rng.gauss() }
            val b = brown(n, rng)
            val g = DoubleArray(n) { 120 + 0.05 * b[it] }
            val e = PulseTrack.respiration(h, g)
            if (e != null && e.quality > 0) hits++
        }
        assertTrue("quality > 0 in $hits of $trials", hits < 0.05 * trials)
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
        assertTrue(r.getValue(TwinVital.BLINK_RATE).full)
    }

    @Test
    fun lookingDownRaisesTheBaselineNotTheBlinkCount() {
        val track = BlinkTrack()
        var t = 0.0
        while (t < 35.0) {
            val shut = (t % 2.5) < 0.2
            val open = 0.45f + 0.08f * sin(2 * PI * 3 * t).toFloat()
            track.add((t * 1e9).toLong(), if (shut) 0.97f else open, usable = true)
            t += 1.0 / 30
        }
        assertEquals(24.0, track.readings().getValue(TwinVital.BLINK_RATE).value!!, 2.5)
        assertTrue(track.closure(0.5f) < 0.3f)
        assertTrue(track.closure(0.97f) > 0.9f)
    }

    @Test
    fun blinksBridgeShortDropoutsAndClearOnLongOnes() {
        val track = BlinkTrack()
        var t = 0.0
        while (t < 35.0) {
            val shut = (t % 2.5) < 0.2
            track.add((t * 1e9).toLong(), if (shut) 0.9f else 0.05f, usable = t % 10.0 !in 6.0..6.6)
            t += 1.0 / 30
        }
        val r = track.readings()
        assertEquals(24.0, r.getValue(TwinVital.BLINK_RATE).value!!, 3.0)
        assertTrue(r.getValue(TwinVital.BLINK_RATE).full)
        track.add(35_500_000_000L, 0f, usable = false)
        assertNotNull(track.readings().getValue(TwinVital.BLINK_RATE).value)
        track.add(36_100_000_000L, 0f, usable = false)
        assertNull(track.readings().getValue(TwinVital.BLINK_RATE).value)
    }

    /** 100 Hz gyro: [x] rad/s on one axis, a 1 Hz sway on another, armed from 0 s. */
    private fun gyro(track: TremorTrack, seconds: Double, armed: (Double) -> Boolean = { true }, x: (Double) -> Double) {
        var t = 0.0
        while (t < seconds) {
            track.add((t * 1e9).toLong(), x(t).toFloat(), (0.2 * sin(2 * PI * t)).toFloat(), 0f, armed(t))
            t += 0.01
        }
    }

    @Test
    fun tremorKeepsTheBandAndDropsVoluntaryMotion() {
        val track = TremorTrack()
        val a = 0.02
        gyro(track, 11.5) { a * sin(2 * PI * 9 * it) }
        val want = a / sqrt(2.0) * 180 / PI
        val r = track.readings().getValue(TwinVital.TREMOR)
        assertEquals(want, r.value!!, want * 0.15)
        assertTrue(r.full)
    }

    @Test
    fun tremorExcludesTheArmingHapticAndTheCaptureTouch() {
        val track = TremorTrack()
        val a = 0.02
        gyro(track, 11.6) { t -> a * sin(2 * PI * 9 * t) + if (t < 0.25 || t > 11.3) 2.0 * sin(2 * PI * 10 * t) else 0.0 }
        val want = a / sqrt(2.0) * 180 / PI
        assertEquals(want, track.readings().getValue(TwinVital.TREMOR).value!!, want * 0.15)
    }

    @Test
    fun tremorIgnoresUnarmedTimeAndRestartsOnDisarm() {
        val track = TremorTrack()
        gyro(track, 11.0, armed = { false }) { 0.02 * sin(2 * PI * 9 * it) }
        assertNull(track.readings().getValue(TwinVital.TREMOR).value)
        val r = TremorTrack()
        gyro(r, 12.0, armed = { it < 6.0 || it > 7.0 }) { 0.02 * sin(2 * PI * 9 * it) }
        assertFalse(r.readings().getValue(TwinVital.TREMOR).full)
    }

    @Test
    fun tremorWithheldWhenThePhoneIsNotHeld() {
        val track = TremorTrack()
        val rng = Random(4)
        var t = 0.0
        while (t < 3.0) {
            val n = { (rng.gauss() * 0.0002).toFloat() }
            track.add((t * 1e9).toLong(), n(), n(), n(), true)
            t += 0.01
        }
        val r = track.readings().getValue(TwinVital.TREMOR)
        assertTrue(r.withheld)
        assertNull(r.value)
    }

    @Test
    fun tremorWithheldWhenGyroIsTooSlow() {
        val track = TremorTrack()
        var t = 0.0
        while (t < 11.0) {
            track.add((t * 1e9).toLong(), 0f, 0f, 0f, true)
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
