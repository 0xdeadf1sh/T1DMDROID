package com.polyphemus.feature.twin

import com.polyphemus.core.model.TwinVital
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/** [value] null and not [withheld]: too little data yet. [confidence] and [coverage] 0..1. */
internal class Reading(val value: Double?, val confidence: Float, val withheld: Boolean = false, val coverage: Float = 0f) {
    /** The vital's whole window lies behind it. */
    val full: Boolean get() = coverage >= 1f
}

internal fun formatVital(v: TwinVital, value: Double): String = "%.${v.digits}f %s".format(Locale.ROOT, value, v.unit)

/** 0 at [at0], 1 at [at1], clamped; either direction. */
internal fun ramp(x: Double, at0: Double, at1: Double): Double = ((x - at0) / (at1 - at0)).coerceIn(0.0, 1.0)

/** An estimate and its signal quality, 0..1, before coverage is applied. */
internal class Estimate(val value: Double, val quality: Double)

private fun coverage(haveS: Double, needS: Double) = (haveS / needS).coerceIn(0.0, 1.0)

/** Confidence = coverage of [needS] x quality; a full window whose quality is 0 is withheld. */
private fun reading(e: Estimate?, haveS: Double, needS: Double): Reading {
    val c = coverage(haveS, needS)
    if (e == null) return Reading(null, 0f, withheld = c >= 1.0, coverage = c.toFloat())
    val q = e.quality.coerceIn(0.0, 1.0)
    if (c >= 1.0 && q <= 0.0) return Reading(null, 0f, withheld = true, coverage = 1f)
    return Reading(e.value, (c * q).toFloat(), coverage = c.toFloat())
}

/** Withheld now, at any coverage: the input cannot support the vital. */
private fun withheld(haveS: Double, needS: Double) = Reading(null, 0f, withheld = true, coverage = coverage(haveS, needS).toFloat())

private val EMPTY = Reading(null, 0f)

/** rPPG: POS pulse (Wang 2017); HR, RMSSD, and respiration by smart fusion (Karlen 2013). */
internal class PulseTrack(private val log: ((String) -> Unit)? = null) {
    private val ring = SampleRing((MAX_S * MAX_FPS).toInt(), 3)
    private var lastUsableNs = 0L
    private var settleUntilNs = 0L
    private var lastEstimateNs = 0L
    private var estimates = 0
    private val out = AtomicReference(empty())

    fun readings(): Map<TwinVital, Reading> = out.get()

    /** Analyzer thread only: drops the record, as a long gap does. */
    fun reset() {
        ring.clear()
        lastUsableNs = 0L
        settleUntilNs = 0L
        out.set(empty())
    }

    /** Analyzer thread only. [usable]: checks pass, exposure locked, head still; else skipped. */
    fun add(tNs: Long, r: Float, g: Float, b: Float, usable: Boolean) {
        if (lastUsableNs != 0L && tNs - lastUsableNs > MAX_GAP_NS) reset()
        if (!usable) return
        lastUsableNs = tNs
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
        if (span < MIN_S) return empty()
        val fps = (ring.size - 1) / span
        val n = (span * FS).toInt()
        val g = ring.resample(1, FS, n)
        val h = pos(ring.resample(0, FS, n), g, ring.resample(2, FS, n))
        val gaps = ring.gaps(FS, n, GAP_MARK_NS)
        val p = pulse(tail(h, HR_S))
        val hr = p?.let { Estimate(it.first * 60, ramp(it.second, SNR_MIN, SNR_FULL)) }
        val rates = respRates(tail(h, RESP_S), tail(g, RESP_S), tail(gaps, RESP_S))
        val resp = agree(rates)
        val rmssd = rmssd(tail(h, HRV_S), tail(gaps, HRV_S))
        if (estimates++ % 2 == 0) {
            log?.invoke(
                "pulse span=%.1fs fps=%.1f f0=%.2fHz snr=%.1f resp=%s/%s rates=%s rmssd=%s/%s".format(
                    Locale.ROOT, span, fps, p?.first ?: Double.NaN, p?.second ?: Double.NaN,
                    resp?.value, resp?.quality, rates.joinToString(",") { "%.1f".format(Locale.ROOT, it) },
                    rmssd?.value, rmssd?.quality,
                ),
            )
        }
        return mapOf(
            TwinVital.HEART_RATE to if (fps < MIN_FPS) withheld(span, HR_S) else reading(hr, span, HR_S),
            TwinVital.RMSSD to if (fps < MIN_HRV_FPS) withheld(span, HRV_S) else reading(rmssd, span, HRV_S),
            TwinVital.RESP_RATE to if (fps < MIN_FPS) withheld(span, RESP_S) else reading(resp, span, RESP_S),
        )
    }

    private fun empty() = mapOf(TwinVital.HEART_RATE to EMPTY, TwinVital.RMSSD to EMPTY, TwinVital.RESP_RATE to EMPTY)

    private fun tail(x: DoubleArray, s: Double) = x.copyOfRange(maxOf(0, x.size - (s * FS).toInt()), x.size)
    private fun tail(x: BooleanArray, s: Double) = x.copyOfRange(maxOf(0, x.size - (s * FS).toInt()), x.size)

    internal companion object {
        const val FS = 30.0
        const val HR_S = 20.0
        const val RESP_S = 32.0
        const val HRV_S = 60.0
        private const val MIN_S = 2.0
        private const val MAX_S = 64.0
        private const val MAX_FPS = 60.0
        private const val MAX_GAP_NS = 500_000_000L
        private const val GAP_MARK_NS = 150_000_000L
        private const val GAP_GUARD_S = 0.3
        private const val SETTLE_NS = 1_000_000_000L
        private const val ESTIMATE_EVERY_NS = 500_000_000L
        private const val POS_WIN_S = 1.6
        private const val HR_LO = 0.7
        private const val HR_HI = 3.0
        private const val PEAK_HALF = 0.12
        private const val FLANK_IN = 0.2
        private const val FLANK_OUT = 0.6
        private const val FLANK_MIN = 0.3
        private const val RESP_LO = 0.1
        private const val RESP_HI = 0.5
        private const val RESP_HALF = 0.04
        private const val BEAT_FS = 4.0
        private const val IBI_TOL = 0.2
        private const val IBI_BAND = 0.5
        private const val EDGE_S = 1.0
        private const val NOISE_LO = 4.5
        private const val NOISE_HI = 7.0

        /** Untuned; logged once a second so they can be set from real scans. */
        const val SNR_MIN = 6.0
        private const val SNR_FULL = 10.0
        private const val MIN_FPS = 10.0
        private const val MIN_HRV_FPS = 20.0
        private const val RESP_SHARE = 0.65
        private const val RESP_AGREE = 2.0
        private const val MIN_ACCEPTED = 0.8
        private const val MAX_FLOOR_MS = 15.0
        private const val GOOD_FLOOR_MS = 3.0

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

        /** Inner 0.7-3 Hz peak, Hz, and its power over the flanks'; null at a band edge. */
        fun pulse(x: DoubleArray): Pair<Double, Double>? {
            val s = Spectrum(x, FS)
            val f0 = s.innerPeak(HR_LO, HR_HI) ?: return null
            // 1/f noise has no lone peak: its flanks, the lower one most, carry as much as the top.
            val below = s.meanPower(maxOf(FLANK_MIN, f0 - FLANK_OUT), f0 - FLANK_IN)
            val above = s.meanPower(f0 + FLANK_IN, f0 + FLANK_OUT)
            val floor = (below + above) / 2
            val peak = s.meanPower(f0 - PEAK_HALF, f0 + PEAK_HALF)
            return f0 to if (floor > 0) peak / floor else Double.POSITIVE_INFINITY
        }

        /** ms; quality falls as the timing-noise floor rises, 0 past 20 % outlier intervals. */
        fun rmssd(h: DoubleArray, gaps: BooleanArray? = null): Estimate? {
            val f0 = pulse(h)?.first ?: return null
            // f0 +- 0.5 Hz keeps RSA sidebands; upward crossings jitter less than peaks.
            val y = bandpass(h, FS, maxOf(0.5, f0 - IBI_BAND), f0 + IBI_BAND)
            val end = h.size / FS - EDGE_S
            val bs = upCrossings(y, FS, 0.6 / f0).filter { it > EDGE_S && it < end }
            if (bs.size < 3) return null
            val ibi = DoubleArray(bs.size - 1) { (bs[it + 1] - bs[it]) * 1000 }
            val seen = BooleanArray(ibi.size) { clear(gaps, bs[it], bs[it + 1]) }
            val kept = ibi.filterIndexed { i, _ -> seen[i] }.sorted()
            if (kept.size < 2) return null
            val med = kept[kept.size / 2]
            val ok = BooleanArray(ibi.size) { seen[it] && abs(ibi[it] - med) <= IBI_TOL * med }
            var sq = 0.0
            var pairs = 0
            for (k in 0 until ibi.size - 1) {
                if (!ok[k] || !ok[k + 1]) continue
                val d = ibi[k + 1] - ibi[k]
                sq += d * d
                pairs++
            }
            if (pairs == 0) return null
            val clean = ok.count { it } >= MIN_ACCEPTED * kept.size
            val quality = if (clean) ramp(timingFloorMs(h, y, f0), MAX_FLOOR_MS, GOOD_FLOOR_MS) else 0.0
            return Estimate(sqrt(sq / pairs), quality)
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

        /** Breaths/min of the agreeing estimators. */
        fun respiration(h: DoubleArray, g: DoubleArray, gaps: BooleanArray? = null): Estimate? = agree(respRates(h, g, gaps))

        /** Breaths/min from intensity, beat amplitude, beat interval; NaN without a clear peak. */
        fun respRates(h: DoubleArray, g: DoubleArray, gaps: BooleanArray? = null): DoubleArray {
            val out = doubleArrayOf(Double.NaN, Double.NaN, Double.NaN)
            val f0 = pulse(h)?.first ?: return out
            val gm = g.average()
            if (gm > 0) out[0] = breath(bandpass(DoubleArray(g.size) { g[it] / gm }, FS, RESP_LO, RESP_HI), FS)
            val all = beats(bandpass(h, FS, HR_LO, HR_HI), FS, 0.6 / f0)
            val t = ArrayList<Double>(all.size)
            val amp = ArrayList<Double>(all.size)
            val ibi = ArrayList<Double>(all.size)
            for (i in 1 until all.size) {
                if (!clear(gaps, all[i - 1].tS, all[i].tS)) continue
                t.add(all[i].tS)
                amp.add(all[i].amp)
                ibi.add(all[i].tS - all[i - 1].tS)
            }
            if (t.size < 3) return out
            val span = h.size / FS
            val tt = t.toDoubleArray()
            fun rate(v: List<Double>) =
                breath(bandpass(uniform(tt, v.toDoubleArray(), BEAT_FS, span), BEAT_FS, RESP_LO, RESP_HI), BEAT_FS)
            out[1] = rate(amp)
            out[2] = rate(ibi)
            return out
        }

        /** Breaths/min at an inner peak holding [RESP_SHARE] of the band's power, else NaN. */
        private fun breath(x: DoubleArray, fs: Double): Double {
            val s = Spectrum(x, fs)
            val f = s.innerPeak(RESP_LO, RESP_HI) ?: return Double.NaN
            val total = s.bandPower(RESP_LO, RESP_HI)
            return if (total > 0 && s.bandPower(f - RESP_HALF, f + RESP_HALF) >= RESP_SHARE * total) f * 60 else Double.NaN
        }

        /** Mean of the largest set of 2+ [rates] within [RESP_AGREE]; quality from its spread. */
        fun agree(rates: DoubleArray): Estimate? {
            val r = rates.filter { !it.isNaN() }.sorted()
            if (r.size < 2) return null
            val set = if (r.last() - r.first() <= RESP_AGREE) {
                r
            } else {
                (0 until r.size - 1).map { r.subList(it, it + 2) }.minBy { it[1] - it[0] }
            }
            val spread = set.last() - set.first()
            if (spread > RESP_AGREE) return null
            return Estimate(set.average(), ramp(spread, RESP_AGREE, 0.0))
        }

        /** No bridged gap within [GAP_GUARD_S] of [t0]..[t1], seconds into the window. */
        private fun clear(gaps: BooleanArray?, t0: Double, t1: Double): Boolean {
            if (gaps == null || gaps.isEmpty()) return true
            val a = ((t0 - GAP_GUARD_S) * FS).toInt().coerceIn(0, gaps.size - 1)
            val b = ((t1 + GAP_GUARD_S) * FS).toInt().coerceIn(0, gaps.size - 1)
            for (k in a..b) if (gaps[k]) return false
            return true
        }

        private fun sd(x: DoubleArray): Double {
            val m = x.average()
            return sqrt(x.sumOf { (it - m) * (it - m) } / x.size)
        }
    }
}

/** Blink rate and PERCLOS from the mean eyeBlink blendshape, read above the open-eye baseline. */
internal class BlinkTrack(private val log: ((String) -> Unit)? = null) {
    private val ring = SampleRing(CAPACITY, 1)
    private val sorted = FloatArray(CAPACITY)
    private var lastUsableNs = 0L
    private var lastEstimateNs = 0L
    private var estimates = 0

    @Volatile private var baseline = 0f
    private val out = AtomicReference(empty())

    fun readings(): Map<TwinVital, Reading> = out.get()

    /** [raw] eyeBlink score above this session's open-eye baseline: 0 open .. 1 shut. */
    fun closure(raw: Float): Float {
        val b = minOf(baseline, MAX_BASELINE)
        return ((raw - b) / (1 - b)).coerceIn(0f, 1f)
    }

    /** Analyzer thread only. [closed] raw score, 0 open .. 1 shut; unusable frames are skipped. */
    fun add(tNs: Long, closed: Float, usable: Boolean) {
        if (lastUsableNs != 0L && tNs - lastUsableNs > MAX_GAP_NS) {
            ring.clear()
            lastUsableNs = 0L
            out.set(empty())
        }
        if (!usable) return
        lastUsableNs = tNs
        ring.add(tNs, closed)
        if (tNs - lastEstimateNs >= 500_000_000L) {
            lastEstimateNs = tNs
            out.set(estimate())
        }
    }

    private fun estimate(): Map<TwinVital, Reading> {
        val span = ring.spanS
        if (span < MIN_S) return empty()
        val window = minOf(span, WINDOW_S)
        val startNs = ring.lastNs - (window * 1e9).toLong()
        var i0 = 0
        while (ring.time(i0) < startNs) i0++
        val m = ring.size - i0
        for (i in 0 until m) sorted[i] = ring.at(i0 + i, 0)
        java.util.Arrays.sort(sorted, 0, m)
        val b = sorted[((m - 1) * BASE_RANK).toInt()]
        baseline = b
        val log = if (estimates++ % 2 == 0) log else null
        if (b > MAX_BASELINE) {
            log?.invoke("blink baseline=%.2f withheld".format(Locale.ROOT, b))
            return mapOf(TwinVital.BLINK_RATE to withheld(span, WINDOW_S), TwinVital.PERCLOS to withheld(span, WINDOW_S))
        }
        fun c(i: Int) = (ring.at(i, 0) - b) / (1 - b)
        var shut = c(i0) > CLOSE
        var shutAt = if (shut) Long.MIN_VALUE else 0L
        var count = 0
        var p80Ns = 0L
        var seenNs = 0L
        for (i in i0 until ring.size) {
            val s = c(i)
            if (i + 1 < ring.size) {
                val dt = ring.time(i + 1) - ring.time(i)
                // A bridged gap is time unseen: it counts toward neither rate nor PERCLOS.
                if (dt <= MAX_STEP_NS) {
                    seenNs += dt
                    if (s >= P80) p80Ns += dt
                }
            }
            if (!shut && s > CLOSE) {
                shut = true
                shutAt = ring.time(i)
            } else if (shut && s < OPEN) {
                shut = false
                if (shutAt != Long.MIN_VALUE && ring.time(i) - shutAt <= MAX_BLINK_NS) count++
            }
        }
        if (seenNs <= 0L) return empty()
        val seenS = seenNs / 1e9
        log?.invoke("blink baseline=%.2f seen=%.1fs count=%d".format(Locale.ROOT, b, seenS, count))
        return mapOf(
            TwinVital.BLINK_RATE to reading(Estimate(count * 60 / seenS, 1.0), span, WINDOW_S),
            TwinVital.PERCLOS to reading(Estimate(p80Ns / 1e9 / seenS * 100, 1.0), span, WINDOW_S),
        )
    }

    private fun empty() = mapOf(TwinVital.BLINK_RATE to EMPTY, TwinVital.PERCLOS to EMPTY)

    internal companion object {
        const val WINDOW_S = 30.0
        private val CAPACITY = (WINDOW_S * 2 * 60).toInt()
        private const val MIN_S = 1.0
        private const val MAX_GAP_NS = 1_000_000_000L
        private const val MAX_STEP_NS = 150_000_000L
        private const val MAX_BLINK_NS = 500_000_000L

        /** Untuned: hysteresis on closure above baseline; P80 is PERCLOS's 80 % closure. */
        private const val CLOSE = 0.5f
        private const val OPEN = 0.35f
        private const val P80 = 0.8f

        /** Untuned: baseline = this rank of the window's scores; past MAX_BASELINE, withheld. */
        private const val BASE_RANK = 0.2
        private const val MAX_BASELINE = 0.5f
    }
}

/** Hand tremor: 6-12 Hz RMS angular velocity of the phone held for the scan, deg/s. */
internal class TremorTrack(private val log: ((String) -> Unit)? = null) {
    private val ring = SampleRing((WINDOW_S * 1.2 * 500).toInt(), 3)
    private var armedNs = 0L
    private var lastEstimateNs = 0L
    private var estimates = 0
    private val out = AtomicReference(empty())

    fun readings(): Map<TwinVital, Reading> = out.get()

    /** Sensor thread only; rad/s. Kept only while [armed], past the arming haptic. */
    fun add(tNs: Long, x: Float, y: Float, z: Float, armed: Boolean) {
        if (!armed) {
            if (armedNs != 0L) {
                armedNs = 0L
                ring.clear()
                out.set(empty())
            }
            return
        }
        if (armedNs == 0L) armedNs = tNs
        if (tNs - armedNs < HAPTIC_NS) return
        if (ring.size > 0 && tNs - ring.lastNs > MAX_GAP_NS) {
            ring.clear()
            out.set(empty())
        }
        ring.add(tNs, x, y, z)
        if (tNs - lastEstimateNs >= 500_000_000L) {
            lastEstimateNs = tNs
            out.set(estimate())
        }
    }

    private fun estimate(): Map<TwinVital, Reading> {
        // The window ends GUARD_S early, so a reading taken on Capture excludes the touch.
        val span = ring.spanS - GUARD_S
        if (span < MIN_S) return empty()
        val window = minOf(span, WINDOW_S)
        val n = (window * FS).toInt()
        val endNs = ring.lastNs - (GUARD_S * 1e9).toLong()
        var power = 0.0
        var held = 0.0
        for (axis in 0 until 3) {
            // Spectral, not filtered: a 2nd-order filtfilt already sits 4 dB down mid-band.
            val s = Spectrum(ring.resample(axis, FS, n, endNs), FS, minFft = n)
            power += s.bandVariance(LO, HI)
            held += s.bandVariance(HELD_LO, HELD_HI)
        }
        val fps = (ring.size - 1) / ring.spanS
        val heldDeg = sqrt(held) * 180 / PI
        if (estimates++ % 2 == 0) log?.invoke("tremor fps=%.0f held=%.3f deg/s".format(Locale.ROOT, fps, heldDeg))
        if (fps < MIN_RATE || heldDeg < MIN_HELD_DEG_S) return mapOf(TwinVital.TREMOR to withheld(span, WINDOW_S))
        return mapOf(TwinVital.TREMOR to reading(Estimate(sqrt(power) * 180 / PI, 1.0), span, WINDOW_S))
    }

    private fun empty() = mapOf(TwinVital.TREMOR to EMPTY)

    internal companion object {
        const val WINDOW_S = 10.0
        const val FS = 100.0
        private const val MIN_S = 1.0
        private const val MIN_RATE = 40.0
        private const val MAX_GAP_NS = 100_000_000L
        private const val LO = 6.0
        private const val HI = 12.0
        private const val HELD_LO = 0.5
        private const val HELD_HI = 20.0

        /** Untuned: haptic settle, touch guard, and the hand-held floor over 0.5-20 Hz. */
        private const val HAPTIC_NS = 300_000_000L
        private const val GUARD_S = 0.5
        private const val MIN_HELD_DEG_S = 0.2
    }
}
