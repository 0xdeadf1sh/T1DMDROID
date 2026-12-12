package com.polyphemus.feature.twin

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Fixed-capacity ring of timestamped samples with up to three lanes; the oldest drops first. */
internal class SampleRing(private val capacity: Int, private val lanes: Int) {
    private val t = LongArray(capacity)
    private val v = FloatArray(capacity * lanes)
    private var head = 0
    var size = 0
        private set

    fun clear() {
        head = 0
        size = 0
    }

    fun add(tNs: Long, a: Float, b: Float = 0f, c: Float = 0f) {
        val i = if (size < capacity) (head + size++) % capacity else head.also { head = (head + 1) % capacity }
        t[i] = tNs
        val o = i * lanes
        v[o] = a
        if (lanes > 1) v[o + 1] = b
        if (lanes > 2) v[o + 2] = c
    }

    fun time(i: Int): Long = t[(head + i) % capacity]
    fun at(i: Int, lane: Int): Float = v[((head + i) % capacity) * lanes + lane]
    val firstNs: Long get() = time(0)
    val lastNs: Long get() = time(size - 1)
    val spanS: Double get() = if (size < 2) 0.0 else (lastNs - firstNs) / 1e9

    /** [lane] linearly interpolated at [n] points [fs] apart, ending at [endNs]. */
    fun resample(lane: Int, fs: Double, n: Int, endNs: Long = lastNs): DoubleArray {
        val out = DoubleArray(n)
        var j = 0
        for (k in 0 until n) {
            val tk = endNs - ((n - 1 - k) * 1e9 / fs).toLong()
            while (j < size - 2 && time(j + 1) < tk) j++
            val t0 = time(j)
            val t1 = time(j + 1)
            val a = if (t1 == t0) 0.0 else ((tk - t0).toDouble() / (t1 - t0)).coerceIn(0.0, 1.0)
            out[k] = at(j, lane) + (at(j + 1, lane) - at(j, lane)) * a
        }
        return out
    }

    /** On the [resample] grid: true where it interpolates across more than [maxNs]. */
    fun gaps(fs: Double, n: Int, maxNs: Long, endNs: Long = lastNs): BooleanArray {
        val out = BooleanArray(n)
        var j = 0
        for (k in 0 until n) {
            val tk = endNs - ((n - 1 - k) * 1e9 / fs).toLong()
            while (j < size - 2 && time(j + 1) < tk) j++
            out[k] = time(j + 1) - time(j) > maxNs
        }
        return out
    }
}

/** RBJ second-order section, Butterworth Q. */
private class Biquad(f: Double, fs: Double, high: Boolean) {
    private val b0: Double
    private val b1: Double
    private val b2: Double
    private val a1: Double
    private val a2: Double

    init {
        val w = 2 * PI * f / fs
        val c = cos(w)
        val alpha = sin(w) / (2 * Q)
        val a0 = 1 + alpha
        val k = if (high) (1 + c) / 2 else (1 - c) / 2
        b0 = k / a0
        b1 = (if (high) -(1 + c) else 1 - c) / a0
        b2 = k / a0
        a1 = -2 * c / a0
        a2 = (1 - alpha) / a0
    }

    fun run(x: DoubleArray, reverse: Boolean) {
        var z1 = 0.0
        var z2 = 0.0
        val n = x.size
        for (k in 0 until n) {
            val i = if (reverse) n - 1 - k else k
            val y = b0 * x[i] + z1
            z1 = b1 * x[i] - a1 * y + z2
            z2 = b2 * x[i] - a2 * y
            x[i] = y
        }
    }

    private companion object {
        val Q = 1 / sqrt(2.0)
    }
}

/** Zero-phase [lo]..[hi] Hz band-pass; odd reflection at both ends keeps the edges from ringing. */
internal fun bandpass(x: DoubleArray, fs: Double, lo: Double, hi: Double): DoubleArray {
    val n = x.size
    if (n < 4) return x.copyOf()
    val pad = minOf(n - 1, (3 * fs / lo).toInt())
    val y = DoubleArray(n + 2 * pad)
    for (i in 0 until pad) {
        y[i] = 2 * x[0] - x[pad - i]
        y[n + pad + i] = 2 * x[n - 1] - x[n - 2 - i]
    }
    x.copyInto(y, pad)
    for (s in listOf(Biquad(lo, fs, high = true), Biquad(hi, fs, high = false))) {
        s.run(y, reverse = false)
        s.run(y, reverse = true)
    }
    return y.copyOfRange(pad, pad + n)
}

/** Hann-windowed periodogram of [x], zero-padded to at least [minFft] points. */
internal class Spectrum(x: DoubleArray, val fs: Double, minFft: Int = 4096) {
    private val nfft: Int
    private var windowEnergy = 0.0
    val power: DoubleArray

    init {
        var m = 1
        while (m < maxOf(minFft, x.size)) m = m shl 1
        nfft = m
        val re = DoubleArray(m)
        val im = DoubleArray(m)
        val mean = x.average()
        val n = x.size
        for (i in 0 until n) {
            val w = 0.5 - 0.5 * cos(2 * PI * i / (n - 1))
            re[i] = (x[i] - mean) * w
            windowEnergy += w * w
        }
        fft(re, im)
        power = DoubleArray(m / 2 + 1) { re[it] * re[it] + im[it] * im[it] }
    }

    private fun bin(f: Double) = (f * nfft / fs).toInt().coerceIn(0, power.size - 1)

    /** Largest bin in [lo]..[hi] Hz, refined by a parabola through its neighbours; Hz. */
    fun peak(lo: Double, hi: Double): Double {
        val a = bin(lo).coerceAtLeast(1)
        val b = bin(hi).coerceAtMost(power.size - 2)
        var k = a
        for (i in a..b) if (power[i] > power[k]) k = i
        val l = power[k - 1]
        val c = power[k]
        val r = power[k + 1]
        val d = l - 2 * c + r
        val delta = if (d == 0.0) 0.0 else (0.5 * (l - r) / d).coerceIn(-0.5, 0.5)
        return (k + delta) * fs / nfft
    }

    /** [peak], or null when the largest bin is at either end of the band: no maximum inside it. */
    fun innerPeak(lo: Double, hi: Double): Double? {
        val a = bin(lo).coerceAtLeast(1)
        val b = bin(hi).coerceAtMost(power.size - 2)
        var k = a
        for (i in a..b) if (power[i] > power[k]) k = i
        return if (k == a || k == b) null else peak(lo, hi)
    }

    fun bandPower(lo: Double, hi: Double): Double {
        var s = 0.0
        for (i in bin(lo)..bin(hi)) s += power[i]
        return s
    }

    /** Mean bin power in [lo]..[hi] Hz. */
    fun meanPower(lo: Double, hi: Double): Double = bandPower(lo, hi) / (bin(hi) - bin(lo) + 1)

    /** Variance of [x] in [lo]..[hi] Hz, by Parseval over the windowed one-sided spectrum. */
    fun bandVariance(lo: Double, hi: Double): Double =
        if (windowEnergy > 0) 2 * bandPower(lo, hi) / (nfft * windowEnergy) else 0.0

    private companion object {
        fun fft(re: DoubleArray, im: DoubleArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) {
                    j = j xor bit
                    bit = bit shr 1
                }
                j = j xor bit
                if (i < j) {
                    re[i] = re[j].also { re[j] = re[i] }
                    im[i] = im[j].also { im[j] = im[i] }
                }
            }
            var len = 2
            while (len <= n) {
                val ang = -2 * PI / len
                val wr = cos(ang)
                val wi = sin(ang)
                var i = 0
                while (i < n) {
                    var cr = 1.0
                    var ci = 0.0
                    for (k in 0 until len / 2) {
                        val a = i + k
                        val b = a + len / 2
                        val tr = re[b] * cr - im[b] * ci
                        val ti = re[b] * ci + im[b] * cr
                        re[b] = re[a] - tr
                        im[b] = im[a] - ti
                        re[a] += tr
                        im[a] += ti
                        val nr = cr * wr - ci * wi
                        ci = cr * wi + ci * wr
                        cr = nr
                    }
                    i += len
                }
                len = len shl 1
            }
        }
    }
}

/** [tS] seconds into the window, sub-sample; [amp] above the trough since the previous beat. */
internal class Beat(val tS: Double, val amp: Double)

/** Positive local maxima of [x], at least [minDistS] apart, tallest first on conflict. */
internal fun beats(x: DoubleArray, fs: Double, minDistS: Double): List<Beat> {
    val cand = (1 until x.size - 1).filter { x[it] > 0 && x[it] > x[it - 1] && x[it] >= x[it + 1] }
    val minDist = (minDistS * fs).toInt()
    val kept = ArrayList<Int>()
    for (i in cand.sortedByDescending { x[it] }) if (kept.none { abs(it - i) < minDist }) kept.add(i)
    kept.sort()
    var prev = 0
    return kept.map { i ->
        val l = x[i - 1]
        val c = x[i]
        val r = x[i + 1]
        val d = l - 2 * c + r
        val delta = if (d == 0.0) 0.0 else (0.5 * (l - r) / d).coerceIn(-0.5, 0.5)
        var trough = c
        for (k in prev until i) if (x[k] < trough) trough = x[k]
        prev = i
        Beat((i + delta) / fs, c - trough)
    }
}

/** Upward zero crossings of [x] in seconds, linearly placed, at least [minDistS] apart. */
internal fun upCrossings(x: DoubleArray, fs: Double, minDistS: Double): List<Double> {
    val out = ArrayList<Double>()
    for (i in 1 until x.size) {
        if (x[i - 1] >= 0 || x[i] < 0) continue
        val t = (i - 1 + x[i - 1] / (x[i - 1] - x[i])) / fs
        if (out.isEmpty() || t - out.last() >= minDistS) out.add(t)
    }
    return out
}

/** Irregular ([t], [v]) resampled at [fs] over 0..[spanS]; flat past either end. */
internal fun uniform(t: DoubleArray, v: DoubleArray, fs: Double, spanS: Double): DoubleArray {
    val n = (spanS * fs).toInt()
    val out = DoubleArray(n)
    var j = 0
    for (k in 0 until n) {
        val tk = k / fs
        while (j < t.size - 2 && t[j + 1] < tk) j++
        val a = if (t[j + 1] == t[j]) 0.0 else ((tk - t[j]) / (t[j + 1] - t[j])).coerceIn(0.0, 1.0)
        out[k] = v[j] + (v[j + 1] - v[j]) * a
    }
    return out
}
