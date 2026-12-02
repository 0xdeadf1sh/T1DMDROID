package com.t1dm.feature.twin

import com.t1dm.core.model.TwinVital
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/** [value] null: still filling ([haveS] < [needS]), or withheld because its signal check failed. */
internal class Reading(val value: Double?, val haveS: Float, val needS: Float) {
    val full: Boolean get() = haveS >= needS
}

internal fun formatVital(v: TwinVital, value: Double): String = "%.${v.digits}f %s".format(Locale.ROOT, value, v.unit)

private fun readings(haveS: Double, vararg vitals: Triple<TwinVital, Double?, Double>): Map<TwinVital, Reading> =
    vitals.associate { (v, value, need) -> v to Reading(value.takeIf { haveS >= need }, haveS.toFloat(), need.toFloat()) }

/** rPPG: POS pulse (Wang 2017); HR, RMSSD, and respiration by smart fusion (Karlen 2013). */
internal class PulseTrack(private val log: ((String) -> Unit)? = null) {
    private val ring = SampleRing((MAX_S * MAX_FPS).toInt(), 3)
    private var lastNs = 0L
    private var settleUntilNs = 0L
    private var lastEstimateNs = 0L
    private var estimates = 0
    private val out = AtomicReference(estimateEmpty())

    fun readings(): Map<TwinVital, Reading> = out.get()

    /** Analyzer thread only. [usable]: face checks pass, exposure locked, head still. */
    fun add(tNs: Long, r: Float, g: Float, b: Float, usable: Boolean) {
        val gap = lastNs != 0L && tNs - lastNs > MAX_GAP_NS
        lastNs = tNs
        if (!usable || gap) {
            if (ring.size > 0 || settleUntilNs != 0L) {
                ring.clear()
                settleUntilNs = 0L
                out.set(estimateEmpty())
            }
            if (!usable) return
        }
        if (settleUntilNs == 0L) settleUntilNs = tNs + SETTLE_NS
        if (tNs < settleUntilNs) return
        ring.add(tNs, r, g, b)
        if (tNs - lastEstimateNs >= ESTIMATE_EVERY_NS) {
            lastEstimateNs = tNs
            out.set(estimate())
        }
    }

    private fun estimate(): Map<TwinVital, Reading> {
        val span = ring.spanS
        val n = (span * FS).toInt()
        var hr: Double? = null
        var rmssd: Double? = null
        var resp: Double? = null
        if (span >= HR_S) {
            val g = ring.resample(1, FS, n)
            val h = pos(ring.resample(0, FS, n), g, ring.resample(2, FS, n))
            val (f0, q) = pulse(tail(h, HR_S))
            if (q >= Q_MIN) hr = f0 * 60
            if (span >= RESP_S) resp = respiration(tail(h, RESP_S), tail(g, RESP_S))
            if (span >= HRV_S) rmssd = rmssd(tail(h, HRV_S))
            if (estimates++ % 2 == 0) {
                log?.invoke(
                    "pulse span=%.1fs fps=%.1f f0=%.2fHz q=%.2f hr=%s rmssd=%s resp=%s".format(
                        Locale.ROOT, span, (ring.size - 1) / span, f0, q, hr, rmssd, resp,
                    ),
                )
            }
        }
        return readings(
            span,
            Triple(TwinVital.HEART_RATE, hr, HR_S),
            Triple(TwinVital.RMSSD, rmssd, HRV_S),
            Triple(TwinVital.RESP_RATE, resp, RESP_S),
        )
    }

    private fun estimateEmpty() = readings(
        0.0,
        Triple(TwinVital.HEART_RATE, null, HR_S),
        Triple(TwinVital.RMSSD, null, HRV_S),
        Triple(TwinVital.RESP_RATE, null, RESP_S),
    )

    private fun tail(x: DoubleArray, s: Double) = x.copyOfRange(maxOf(0, x.size - (s * FS).toInt()), x.size)

    internal companion object {
        const val FS = 30.0
        const val HR_S = 20.0
        const val RESP_S = 32.0
        const val HRV_S = 60.0
        private const val MAX_S = 64.0
        private const val MAX_FPS = 60.0
        private const val MAX_GAP_NS = 300_000_000L
        private const val SETTLE_NS = 1_000_000_000L
        private const val ESTIMATE_EVERY_NS = 500_000_000L
        private const val POS_WIN_S = 1.6
        private const val HR_LO = 0.7
        private const val HR_HI = 3.0
        private const val Q_HI = 4.0
        private const val RESP_LO = 0.1
        private const val RESP_HI = 0.5
        private const val BEAT_FS = 4.0

        /** Untuned; logged once a second so they can be set from real scans. */
        const val Q_MIN = 0.35
        const val Q_MIN_HRV = 0.7
        private const val IBI_TOL = 0.2
        private const val IBI_BAND = 0.5
        private const val EDGE_S = 1.0
        private const val NOISE_LO = 4.5
        private const val NOISE_HI = 7.0
        private const val MAX_FLOOR_MS = 15.0
        private const val MIN_ACCEPTED = 0.8
        private const val MIN_PAIRS = 30
        private const val RESP_SPREAD = 4.0

        /** POS: per 1.6 s window, normalise RGB, project on G-B and G+B-2R, tune, overlap-add. */
        fun pos(r: DoubleArray, g: DoubleArray, b: DoubleArray): DoubleArray {
            val n = r.size
            val l = (POS_WIN_S * FS).toInt()
            val h = DoubleArray(n)
            val s1 = DoubleArray(l)
            val s2 = DoubleArray(l)
            for (start in 0..n - l) {
                var mr = 0.0
                var mg = 0.0
                var mb = 0.0
                for (i in start until start + l) {
                    mr += r[i]
                    mg += g[i]
                    mb += b[i]
                }
                if (mr <= 0 || mg <= 0 || mb <= 0) continue
                mr /= l
                mg /= l
                mb /= l
                for (i in 0 until l) {
                    val cr = r[start + i] / mr
                    val cg = g[start + i] / mg
                    val cb = b[start + i] / mb
                    s1[i] = cg - cb
                    s2[i] = cg + cb - 2 * cr
                }
                val sd2 = sd(s2)
                val alpha = if (sd2 > 0) sd(s1) / sd2 else 0.0
                var mean = 0.0
                for (i in 0 until l) mean += s1[i] + alpha * s2[i]
                mean /= l
                for (i in 0 until l) h[start + i] += s1[i] + alpha * s2[i] - mean
            }
            return h
        }

        /** Spectral peak in Hz, and the share of 0.7-4 Hz power at it and its first harmonic. */
        fun pulse(x: DoubleArray): Pair<Double, Double> {
            val s = Spectrum(x, FS)
            val f0 = s.peak(HR_LO, HR_HI)
            var main = s.bandPower(f0 - 0.1, f0 + 0.1)
            if (2 * f0 + 0.2 <= Q_HI) main += s.bandPower(2 * f0 - 0.2, 2 * f0 + 0.2)
            val total = s.bandPower(HR_LO, Q_HI)
            return f0 to if (total > 0) main / total else 0.0
        }

        /** ms; null unless the pulse is pure and 80 % of intervals lie near the median. */
        fun rmssd(h: DoubleArray): Double? {
            val (f0, q) = pulse(h)
            if (q < Q_MIN_HRV) return null
            // f0 +- 0.5 Hz keeps RSA sidebands; upward crossings jitter less than peaks.
            val y = bandpass(h, FS, maxOf(0.5, f0 - IBI_BAND), f0 + IBI_BAND)
            val end = h.size / FS - EDGE_S
            val bs = upCrossings(y, FS, 0.6 / f0).filter { it > EDGE_S && it < end }
            if (bs.size < 3) return null
            if (timingFloorMs(h, y, f0) > MAX_FLOOR_MS) return null
            val ibi = DoubleArray(bs.size - 1) { (bs[it + 1] - bs[it]) * 1000 }
            val med = ibi.sorted()[ibi.size / 2]
            val ok = BooleanArray(ibi.size) { abs(ibi[it] - med) <= IBI_TOL * med }
            if (ok.count { it } < MIN_ACCEPTED * ibi.size) return null
            var sq = 0.0
            var pairs = 0
            for (k in 0 until ibi.size - 1) {
                if (!ok[k] || !ok[k + 1]) continue
                val d = ibi[k + 1] - ibi[k]
                sq += d * d
                pairs++
            }
            return if (pairs >= MIN_PAIRS) sqrt(sq / pairs) else null
        }

        /** RMSSD timing noise alone would read, ms: sqrt 6 x crossing jitter (noise / slope). */
        fun timingFloorMs(h: DoubleArray, y: DoubleArray, f0: Double): Double {
            val density = Spectrum(h, FS).bandVariance(NOISE_LO, NOISE_HI) / (NOISE_HI - NOISE_LO)
            val noise = density * 2 * IBI_BAND
            val signal = y.sumOf { it * it } / y.size - noise
            if (signal <= 0) return Double.POSITIVE_INFINITY
            val slope = sqrt(2 * signal) * 2 * PI * f0
            return sqrt(6 * noise) / slope * 1000
        }

        /** Breaths/min: intensity, amplitude and interval estimates, withheld unless they agree. */
        fun respiration(h: DoubleArray, g: DoubleArray): Double? {
            val (f0, q) = pulse(h)
            if (q < Q_MIN) return null
            val gm = g.average()
            if (gm <= 0) return null
            val riiv = Spectrum(bandpass(DoubleArray(g.size) { g[it] / gm }, FS, RESP_LO, RESP_HI), FS).peak(RESP_LO, RESP_HI)
            val bs = beats(bandpass(h, FS, HR_LO, HR_HI), FS, 0.6 / f0)
            if (bs.size < 8) return null
            val span = h.size / FS
            val t = DoubleArray(bs.size) { bs[it].tS }
            val amp = DoubleArray(bs.size) { bs[it].amp }
            val ti = DoubleArray(bs.size - 1) { t[it + 1] }
            val ibi = DoubleArray(bs.size - 1) { t[it + 1] - t[it] }
            fun rate(tt: DoubleArray, v: DoubleArray) =
                Spectrum(bandpass(uniform(tt, v, BEAT_FS, span), BEAT_FS, RESP_LO, RESP_HI), BEAT_FS).peak(RESP_LO, RESP_HI)
            val est = doubleArrayOf(riiv, rate(t, amp), rate(ti, ibi)).map { it * 60 }
            val mean = est.average()
            val spread = sqrt(est.sumOf { (it - mean) * (it - mean) } / est.size)
            return mean.takeIf { spread < RESP_SPREAD }
        }

        private fun sd(x: DoubleArray): Double {
            val m = x.average()
            return sqrt(x.sumOf { (it - m) * (it - m) } / x.size)
        }
    }
}

/** Blink rate and PERCLOS from the mean eyeBlink blendshape over the last [WINDOW_S]. */
internal class BlinkTrack {
    private val ring = SampleRing((WINDOW_S * 2 * 60).toInt(), 1)
    private var lastNs = 0L
    private var lastEstimateNs = 0L
    private val out = AtomicReference(estimateEmpty())

    fun readings(): Map<TwinVital, Reading> = out.get()

    /** Analyzer thread only. [closed] 0 open .. 1 shut. */
    fun add(tNs: Long, closed: Float, usable: Boolean) {
        val gap = lastNs != 0L && tNs - lastNs > MAX_GAP_NS
        lastNs = tNs
        if (!usable || gap) {
            if (ring.size > 0) {
                ring.clear()
                out.set(estimateEmpty())
            }
            if (!usable) return
        }
        ring.add(tNs, closed)
        if (tNs - lastEstimateNs >= 500_000_000L) {
            lastEstimateNs = tNs
            out.set(estimate())
        }
    }

    private fun estimate(): Map<TwinVital, Reading> {
        val span = ring.spanS
        var blinks: Double? = null
        var perclos: Double? = null
        if (span >= WINDOW_S) {
            val startNs = ring.lastNs - (WINDOW_S * 1e9).toLong()
            var i0 = 0
            while (ring.time(i0) < startNs) i0++
            var shut = ring.at(i0, 0) > CLOSE
            var shutAt = if (shut) Long.MIN_VALUE else 0L
            var count = 0
            var p80Ns = 0L
            for (i in i0 until ring.size) {
                val s = ring.at(i, 0)
                if (i + 1 < ring.size && s >= P80) p80Ns += ring.time(i + 1) - ring.time(i)
                if (!shut && s > CLOSE) {
                    shut = true
                    shutAt = ring.time(i)
                } else if (shut && s < OPEN) {
                    shut = false
                    if (shutAt != Long.MIN_VALUE && ring.time(i) - shutAt <= MAX_BLINK_NS) count++
                }
            }
            blinks = count * 60 / WINDOW_S
            perclos = p80Ns / (WINDOW_S * 1e9) * 100
        }
        return readings(span, Triple(TwinVital.BLINK_RATE, blinks, WINDOW_S), Triple(TwinVital.PERCLOS, perclos, WINDOW_S))
    }

    private fun estimateEmpty() =
        readings(0.0, Triple(TwinVital.BLINK_RATE, null, WINDOW_S), Triple(TwinVital.PERCLOS, null, WINDOW_S))

    internal companion object {
        const val WINDOW_S = 30.0
        private const val MAX_GAP_NS = 500_000_000L
        private const val MAX_BLINK_NS = 500_000_000L

        /** Untuned hysteresis on the blendshape score; P80 is PERCLOS's 80 % closure. */
        private const val CLOSE = 0.5f
        private const val OPEN = 0.35f
        private const val P80 = 0.8f
    }
}

/** Hand tremor: 6-12 Hz RMS angular velocity of the phone held for the scan, deg/s. */
internal class TremorTrack {
    private val ring = SampleRing((WINDOW_S * 1.2 * 500).toInt(), 3)
    private var lastEstimateNs = 0L
    private val out = AtomicReference(estimateEmpty())

    fun readings(): Map<TwinVital, Reading> = out.get()

    /** Sensor thread only; rad/s. */
    fun add(tNs: Long, x: Float, y: Float, z: Float) {
        if (ring.size > 0 && tNs - ring.lastNs > MAX_GAP_NS) {
            ring.clear()
            out.set(estimateEmpty())
        }
        ring.add(tNs, x, y, z)
        if (tNs - lastEstimateNs >= 500_000_000L) {
            lastEstimateNs = tNs
            out.set(estimate())
        }
    }

    private fun estimate(): Map<TwinVital, Reading> {
        val span = ring.spanS
        var rms: Double? = null
        if (span >= WINDOW_S && (ring.size - 1) / span >= MIN_RATE) {
            val n = (WINDOW_S * FS).toInt()
            var power = 0.0
            // Spectral, not filtered: a 2nd-order filtfilt already sits 4 dB down mid-band.
            for (axis in 0 until 3) power += Spectrum(ring.resample(axis, FS, n), FS, minFft = n).bandVariance(LO, HI)
            rms = sqrt(power) * 180 / PI
        }
        return readings(span, Triple(TwinVital.TREMOR, rms, WINDOW_S))
    }

    private fun estimateEmpty() = readings(0.0, Triple(TwinVital.TREMOR, null, WINDOW_S))

    internal companion object {
        const val WINDOW_S = 10.0
        const val FS = 100.0
        private const val MIN_RATE = 40.0
        private const val MAX_GAP_NS = 100_000_000L
        private const val LO = 6.0
        private const val HI = 12.0
    }
}
