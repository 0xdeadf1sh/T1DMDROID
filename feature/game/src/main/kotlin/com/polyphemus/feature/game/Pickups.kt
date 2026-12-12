package com.polyphemus.feature.game

/** Chassis-centre height over the ground at rest; a canister here is taken by driving through. */
internal const val RIDE_M = 8f

/** Nitro canisters, ascending world x. [takenAtS] is loop-written and draw-read: plain memory. */
internal class PickupField(val xs: FloatArray, val ys: FloatArray) {
    val takenAtS = FloatArray(xs.size) { Float.NaN }

    val size: Int get() = xs.size

    /** Binary search on the ascending [xs]; [size] when past the end. */
    fun firstFrom(x: Float): Int = firstAtOrAfter(xs, x)

    fun reset() = takenAtS.fill(Float.NaN)

    companion object {
        val EMPTY = PickupField(FloatArray(0), FloatArray(0))
    }
}

/** [0, 1) from an index; the same trace lays the same course every run. */
internal fun hash01(i: Int): Float {
    var h = i * -0x61c88647
    h = h xor (h ushr 15)
    h *= -0x7a143595
    h = h xor (h ushr 13)
    return (h ushr 8) / 16_777_216f
}
