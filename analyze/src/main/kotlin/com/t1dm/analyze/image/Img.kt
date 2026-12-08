package com.t1dm.analyze.image

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 8-bit RGB image as packed 0xAARRGGBB, row-major; alpha is ignored. */
class Img(val w: Int, val h: Int, val px: IntArray = IntArray(w * h)) {
    init {
        require(w > 0 && h > 0 && px.size == w * h) { "bad image size ${w}x$h" }
    }

    fun r(i: Int) = px[i] shr 16 and 0xFF
    fun g(i: Int) = px[i] shr 8 and 0xFF
    fun b(i: Int) = px[i] and 0xFF

    fun flipH(): Img = Img(w, h, IntArray(w * h) { px[(it / w) * w + (w - 1 - it % w)] })
    fun flipV(): Img = Img(w, h, IntArray(w * h) { px[(h - 1 - it / w) * w + it % w] })

    /** NCHW float32 planes, value (v / 255 - [mean]) / [std]. */
    fun toChw(mean: Float, std: Float): FloatArray {
        val n = w * h
        val out = FloatArray(3 * n)
        for (i in 0 until n) {
            out[i] = (r(i) / 255f - mean) / std
            out[n + i] = (g(i) / 255f - mean) / std
            out[2 * n + i] = (b(i) / 255f - mean) / std
        }
        return out
    }

    companion object {
        fun pack(r: Double, g: Double, b: Double): Int =
            (0xFF shl 24) or (sat(r) shl 16) or (sat(g) shl 8) or sat(b)

        fun sat(v: Double): Int = v.roundToInt().coerceIn(0, 255)
    }
}

/** Resamplers after OpenCV and Pillow, in doubles rather than their fixed-point arithmetic. */
object Resample {
    /** Keys cubic; OpenCV uses a = -0.75, Pillow a = -0.5. */
    fun cubic(x: Double, a: Double): Double {
        val t = abs(x)
        return when {
            t <= 1.0 -> ((a + 2) * t - (a + 3)) * t * t + 1
            t < 2.0 -> ((a * t - 5 * a) * t + 8 * a) * t - 4 * a
            else -> 0.0
        }
    }

    /** cv2.warpPerspective with INTER_CUBIC and a black constant border; [inv] maps dst to src. */
    fun warpCubic(src: Img, inv: DoubleArray, s: Int): Img {
        val out = Img(s, s)
        val acc = DoubleArray(3)
        for (v in 0 until s) for (u in 0 until s) {
            val wq = inv[6] * u + inv[7] * v + inv[8]
            val x = (inv[0] * u + inv[1] * v + inv[2]) / wq
            val y = (inv[3] * u + inv[4] * v + inv[5]) / wq
            val x0 = floor(x).toInt()
            val y0 = floor(y).toInt()
            val fx = x - x0
            val fy = y - y0
            acc.fill(0.0)
            for (j in -1..2) {
                val sy = y0 + j
                val wy = cubic(fy - j, -0.75)
                if (sy < 0 || sy >= src.h) continue
                for (i in -1..2) {
                    val sx = x0 + i
                    if (sx < 0 || sx >= src.w) continue
                    val wgt = wy * cubic(fx - i, -0.75)
                    val k = sy * src.w + sx
                    acc[0] += wgt * src.r(k); acc[1] += wgt * src.g(k); acc[2] += wgt * src.b(k)
                }
            }
            out.px[v * s + u] = Img.pack(acc[0], acc[1], acc[2])
        }
        return out
    }

    /** Area-averaging warp: [n] x [n] bilinear sub-samples per crop pixel, black off-frame. */
    fun warpArea(src: Img, inv: DoubleArray, s: Int, n: Int): Img {
        val out = Img(s, s)
        val acc = DoubleArray(3)
        val step = 1.0 / n
        for (v in 0 until s) for (u in 0 until s) {
            acc.fill(0.0)
            for (j in 0 until n) for (i in 0 until n) {
                val du = u - 0.5 + (i + 0.5) * step
                val dv = v - 0.5 + (j + 0.5) * step
                val wq = inv[6] * du + inv[7] * dv + inv[8]
                bilinear(src, (inv[0] * du + inv[1] * dv + inv[2]) / wq, (inv[3] * du + inv[4] * dv + inv[5]) / wq, acc)
            }
            val k = 1.0 / (n * n)
            out.px[v * s + u] = Img.pack(acc[0] * k, acc[1] * k, acc[2] * k)
        }
        return out
    }

    private fun bilinear(src: Img, x: Double, y: Double, acc: DoubleArray) {
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fx = x - x0
        val fy = y - y0
        for (j in 0..1) for (i in 0..1) {
            val sx = x0 + i
            val sy = y0 + j
            if (sx < 0 || sy < 0 || sx >= src.w || sy >= src.h) continue
            val wgt = (if (i == 0) 1 - fx else fx) * (if (j == 0) 1 - fy else fy)
            val k = sy * src.w + sx
            acc[0] += wgt * src.r(k); acc[1] += wgt * src.g(k); acc[2] += wgt * src.b(k)
        }
    }

    /** One output sample's source taps and weights along an axis. */
    class Taps(val start: IntArray, val weights: Array<DoubleArray>)

    /** cv2 INTER_AREA taps for a shrink from [inSize] to [outSize]. */
    fun areaTaps(inSize: Int, outSize: Int): Taps {
        val scale = inSize.toDouble() / outSize
        val starts = IntArray(outSize)
        val weights = Array(outSize) { d ->
            val f1 = d * scale
            val f2 = f1 + scale
            val cell = min(scale, inSize - f1)
            val s1 = ceil(f1).toInt()
            val s2 = min(floor(f2).toInt(), inSize)
            val idx = ArrayList<Int>()
            val wts = ArrayList<Double>()
            if (s1 - f1 > 1e-3) { idx += s1 - 1; wts += (s1 - f1) / cell }
            for (sx in s1 until s2) { idx += sx; wts += 1.0 / cell }
            if (f2 - s2 > 1e-3 && s2 < inSize) { idx += s2; wts += min(min(f2 - s2, 1.0), cell) / cell }
            starts[d] = idx.first()
            DoubleArray(idx.last() - idx.first() + 1).also { a -> idx.forEachIndexed { k, i -> a[i - idx.first()] += wts[k] } }
        }
        return Taps(starts, weights)
    }

    /** cv2 INTER_CUBIC taps (half-pixel centres, a = -0.75, edge replicated). */
    fun cvCubicTaps(inSize: Int, outSize: Int): Taps {
        val scale = inSize.toDouble() / outSize
        val starts = IntArray(outSize)
        val weights = Array(outSize) { d ->
            val f = (d + 0.5) * scale - 0.5
            val s = floor(f).toInt()
            val t = f - s
            starts[d] = s - 1
            DoubleArray(4) { cubic(t - (it - 1), -0.75) }
        }
        return Taps(starts, weights)
    }

    /** Pillow BICUBIC taps (a = -0.5, support widened by the shrink factor, so antialiased). */
    fun pilBicubicTaps(inSize: Int, outSize: Int): Taps {
        val scale = inSize.toDouble() / outSize
        val fs = max(scale, 1.0)
        val support = 2.0 * fs
        val starts = IntArray(outSize)
        val weights = Array(outSize) { d ->
            val center = (d + 0.5) * scale
            val xmin = max((center - support + 0.5).toInt(), 0)
            val xmax = min((center + support + 0.5).toInt(), inSize)
            val w = DoubleArray(xmax - xmin) { cubic((it + xmin - center + 0.5) / fs, -0.5) }
            val sum = w.sum()
            if (sum != 0.0) for (i in w.indices) w[i] /= sum
            starts[d] = xmin
            w
        }
        return Taps(starts, weights)
    }

    /** Separable resize, horizontal pass first; each pass rounds to 8 bits, as both libs do. */
    fun resize(src: Img, w: Int, h: Int, tx: Taps, ty: Taps): Img {
        val mid = Img(w, src.h)
        for (y in 0 until src.h) for (x in 0 until w) {
            var r = 0.0; var g = 0.0; var b = 0.0
            val ws = tx.weights[x]
            for (k in ws.indices) {
                val sx = (tx.start[x] + k).coerceIn(0, src.w - 1)
                val i = y * src.w + sx
                r += ws[k] * src.r(i); g += ws[k] * src.g(i); b += ws[k] * src.b(i)
            }
            mid.px[y * w + x] = Img.pack(r, g, b)
        }
        val out = Img(w, h)
        for (y in 0 until h) {
            val ws = ty.weights[y]
            for (x in 0 until w) {
                var r = 0.0; var g = 0.0; var b = 0.0
                for (k in ws.indices) {
                    val sy = (ty.start[y] + k).coerceIn(0, src.h - 1)
                    val i = sy * w + x
                    r += ws[k] * mid.r(i); g += ws[k] * mid.g(i); b += ws[k] * mid.b(i)
                }
                out.px[y * w + x] = Img.pack(r, g, b)
            }
        }
        return out
    }

    fun resizeArea(src: Img, w: Int, h: Int) = resize(src, w, h, areaTaps(src.w, w), areaTaps(src.h, h))
    fun resizeCvCubic(src: Img, w: Int, h: Int) = resize(src, w, h, cvCubicTaps(src.w, w), cvCubicTaps(src.h, h))
    fun resizePilBicubic(src: Img, w: Int, h: Int) = resize(src, w, h, pilBicubicTaps(src.w, w), pilBicubicTaps(src.h, h))
}
