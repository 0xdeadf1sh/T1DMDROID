package com.polyphemus.analyze.face

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class P2(val x: Double, val y: Double) {
    operator fun plus(o: P2) = P2(x + o.x, y + o.y)
    operator fun minus(o: P2) = P2(x - o.x, y - o.y)
    operator fun times(s: Double) = P2(x * s, y * s)
    operator fun div(s: Double) = P2(x / s, y / s)
    val norm: Double get() = hypot(x, y)
}

/** Keypoints in contract.md §3 step 2 order, in source pixels. */
data class FivePoints(val eyeL: P2, val eyeR: P2, val nose: P2, val mouthL: P2, val mouthR: P2) {
    companion object {
        /** Sorts each pair by x: index 0 is the point with the smaller x coordinate. */
        fun of(eyeA: P2, eyeB: P2, nose: P2, mouthA: P2, mouthB: P2): FivePoints {
            val (e0, e1) = if (eyeA.x <= eyeB.x) eyeA to eyeB else eyeB to eyeA
            val (m0, m1) = if (mouthA.x <= mouthB.x) mouthA to mouthB else mouthB to mouthA
            return FivePoints(e0, e1, nose, m0, m1)
        }
    }
}

/** [quad] maps onto (0,0), (0,S), (S,S), (S,0); [side] is 2|x| before rounding. */
data class Alignment(val quad: List<P2>, val side: Double, val s: Int) {
    /** `side > S`: harmonize/align.py's INTER_AREA branch, which OpenCV executes as bilinear. */
    val shrinks: Boolean get() = side > s
}

object FaceAlign {
    const val MIN_SIDE = 24.0
    const val MAX_S = 512
    const val MIN_S = 16

    /** FFHQ alignment of contract.md §3 step 3; null when the crop side is under [MIN_SIDE]. */
    fun align(p: FivePoints): Alignment? {
        val eyeAvg = (p.eyeL + p.eyeR) / 2.0
        val mouthAvg = (p.mouthL + p.mouthR) / 2.0
        val eyeToEye = p.eyeR - p.eyeL
        val eyeToMouth = mouthAvg - eyeAvg
        var x = eyeToEye - P2(-eyeToMouth.y, eyeToMouth.x)
        val n = x.norm
        if (n == 0.0 || !n.isFinite()) return null
        x = x / n * max(2.0 * eyeToEye.norm, 1.8 * eyeToMouth.norm)
        val y = P2(-x.y, x.x)
        val c = eyeAvg + eyeToMouth * 0.1
        val quad = listOf(c - x - y, c - x + y, c + x + y, c + x - y)
        val side = 2.0 * x.norm
        if (side < MIN_SIDE) return null
        val s = min(MAX_S, max(MIN_S, side.roundToInt()))
        return Alignment(quad, side, s)
    }

    /** Homography taking [src] corners to [dst] corners, row-major 3x3 with h22 = 1. */
    fun homography(src: List<P2>, dst: List<P2>): DoubleArray {
        require(src.size == 4 && dst.size == 4)
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val (x, y) = src[i]
            val (u, v) = dst[i]
            a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
            a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
        }
        for (col in 0 until 8) {
            val piv = (col until 8).maxBy { kotlin.math.abs(a[it][col]) }
            require(kotlin.math.abs(a[piv][col]) > 1e-12) { "degenerate quad" }
            val t = a[col]; a[col] = a[piv]; a[piv] = t
            for (r in 0 until 8) {
                if (r == col) continue
                val f = a[r][col] / a[col][col]
                if (f != 0.0) for (k in col..8) a[r][k] -= f * a[col][k]
            }
        }
        return DoubleArray(9) { if (it == 8) 1.0 else a[it][8] / a[it][it] }
    }

    fun apply(h: DoubleArray, p: P2): P2 {
        val w = h[6] * p.x + h[7] * p.y + h[8]
        return P2((h[0] * p.x + h[1] * p.y + h[2]) / w, (h[3] * p.x + h[4] * p.y + h[5]) / w)
    }

    /** Destination-to-source map for the warp: crop pixel (u, v) to source pixel. */
    fun inverseMap(a: Alignment): DoubleArray {
        val s = a.s.toDouble()
        return homography(listOf(P2(0.0, 0.0), P2(0.0, s), P2(s, s), P2(s, 0.0)), a.quad)
    }
}
