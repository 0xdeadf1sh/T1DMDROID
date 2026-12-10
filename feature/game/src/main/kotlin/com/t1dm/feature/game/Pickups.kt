package com.t1dm.feature.game

import com.t1dm.ui.game.GameTrack
import kotlin.math.sqrt

/** Chassis-centre height over the ground line at rest; a gem here is taken by driving through. */
internal const val RIDE_M = 8f

/** Metres between gems of one cluster: half a car, so a line reads as a line at full zoom. */
private const val GEM_GAP_M = 14f

/** Metres of trace between clusters, jittered ±30 %, and the clear run kept behind the drop. */
private const val CLUSTER_M = 150f
private const val CLUSTER_JITTER = 0.3f

/** Gems per line on the ground, and per arc off a lip or across a chasm. */
private const val LINE_GEMS = 4
private const val ARC_GEMS = 4

/** Metres either side a slope is read over; under it a lip is one sample's noise. */
private const val SLOPE_M = 15f

/** Rise per metre a lip must climb at, and lose past it, before it throws the car. */
private const val LIP_CLIMB = 0.10f
private const val LIP_BREAK = 0.22f

/** Speed a car leaves a lip at for the arc's gems to sit under it; `airtime_probe` peaks at 58. */
private const val ARC_SPEED_MS = 50f
private const val LIP_STEP_S = 0.3f

/** Gems closer than this in x are one gem. */
private const val MERGE_M = 6f

/** Ascending world x. [takenAtS] is loop-written and draw-read: plain memory, NaN until taken. */
internal class PickupField(val xs: FloatArray, val ys: FloatArray) {
    val takenAtS = FloatArray(xs.size) { Float.NaN }

    val size: Int get() = xs.size

    /** Binary search on the ascending [xs]; [size] when past the end. */
    fun firstFrom(x: Float): Int {
        var lo = 0
        var hi = size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (xs[mid] < x) lo = mid + 1 else hi = mid
        }
        return lo
    }

    fun reset() = takenAtS.fill(Float.NaN)

    companion object {
        val EMPTY = PickupField(FloatArray(0), FloatArray(0))
    }
}

/** Placed by the trace's shape alone; a BG value never decides where a gem goes. */
internal fun buildPickups(track: GameTrack, gravity: Float): PickupField {
    val length = track.length
    if (!track.isPlayable || length < CLUSTER_M || !(gravity > 0f)) return PickupField.EMPTY
    val xs = FloatList()
    val ys = FloatList()

    // Lines: evenly along the trace, wherever a whole line has ground under it.
    var k = 0
    var x = CLUSTER_M * 0.5f
    while (x < length - GEM_GAP_M * LINE_GEMS) {
        var solid = true
        for (i in 0 until LINE_GEMS) if (track.groundAt(x + i * GEM_GAP_M).isNaN()) solid = false
        if (solid) {
            for (i in 0 until LINE_GEMS) {
                val gx = x + i * GEM_GAP_M
                xs.add(gx)
                ys.add(track.groundAt(gx) + RIDE_M)
            }
        }
        k++
        x += CLUSTER_M * (1f + CLUSTER_JITTER * (2f * hash01(k) - 1f))
    }

    // Arcs: off every lip that throws the car, along the flight it throws it on.
    var lip = SLOPE_M
    while (lip < length - SLOPE_M) {
        val here = track.groundAt(lip)
        val back = track.groundAt(lip - SLOPE_M)
        val ahead = track.groundAt(lip + SLOPE_M)
        if (here.isNaN() || back.isNaN() || ahead.isNaN()) {
            lip += 1f
            continue
        }
        val climb = (here - back) / SLOPE_M
        if (climb < LIP_CLIMB || climb - (ahead - here) / SLOPE_M < LIP_BREAK) {
            lip += 1f
            continue
        }
        val norm = sqrt(1f + climb * climb)
        val vx = ARC_SPEED_MS / norm
        val vy = ARC_SPEED_MS * climb.coerceAtLeast(0f) / norm
        for (i in 1..ARC_GEMS) {
            val t = i * LIP_STEP_S
            val gx = lip + vx * t
            val gy = here + RIDE_M + vy * t - 0.5f * gravity * t * t
            if (gx >= length) break
            val floor = track.groundAt(gx)
            // Under the ground the flight has ended; over a chasm it has not.
            if (!floor.isNaN() && gy < floor + RIDE_M) break
            if (gy < 0f) break
            xs.add(gx)
            ys.add(gy)
        }
        // One arc per lip: the next is looked for past this one's reach.
        lip += vx * LIP_STEP_S * ARC_GEMS
    }

    // Bridges: across every chasm narrow enough to clear, lip to lip.
    val h = track.heights
    var i = 1
    while (i < h.size) {
        if (!h[i].isNaN() || h[i - 1].isNaN()) {
            i++
            continue
        }
        val a = i - 1
        var b = i
        while (b < h.size && h[b].isNaN()) b++
        if (b < h.size) {
            val x0 = a * track.dx
            val w = (b - a) * track.dx
            if (w <= BRIDGE_MAX_M) {
                val n = (w / GEM_GAP_M).toInt().coerceAtLeast(1)
                val arch = (w * BRIDGE_ARCH).coerceAtMost(BRIDGE_ARCH_MAX_M)
                for (j in 1..n) {
                    val u = j / (n + 1f)
                    xs.add(x0 + w * u)
                    ys.add(h[a] + (h[b] - h[a]) * u + RIDE_M + arch * 4f * u * (1f - u))
                }
            }
        }
        i = b + 1
    }

    return merged(xs, ys)
}

/** Widest chasm gems are strung across, and the arch over it as a share of its width. */
private const val BRIDGE_MAX_M = 200f
private const val BRIDGE_ARCH = 0.15f
private const val BRIDGE_ARCH_MAX_M = 12f

private fun merged(xs: FloatList, ys: FloatList): PickupField {
    val n = xs.size
    if (n == 0) return PickupField.EMPTY
    val order = (0 until n).sortedBy { xs[it] }
    val ox = FloatList()
    val oy = FloatList()
    for (i in order) {
        if (ox.size > 0 && xs[i] - ox[ox.size - 1] < MERGE_M) continue
        ox.add(xs[i])
        oy.add(ys[i])
    }
    return PickupField(ox.toArray(), oy.toArray())
}

/** Build-time only: a growable float array without boxing. */
private class FloatList {
    private var a = FloatArray(64)
    var size = 0
        private set

    fun add(v: Float) {
        if (size == a.size) a = a.copyOf(size * 2)
        a[size++] = v
    }

    operator fun get(i: Int): Float = a[i]

    fun toArray(): FloatArray = a.copyOf(size)
}

/** [0, 1) from an index; the same trace lays the same gems every run. */
internal fun hash01(i: Int): Float {
    var h = i * -0x61c88647
    h = h xor (h ushr 15)
    h *= -0x7a143595
    h = h xor (h ushr 13)
    return (h ushr 8) / 16_777_216f
}
