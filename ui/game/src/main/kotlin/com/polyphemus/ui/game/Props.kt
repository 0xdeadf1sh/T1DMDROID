package com.polyphemus.ui.game

import com.polyphemus.core.model.AlertThresholds
import com.polyphemus.core.model.CgmReading
import com.polyphemus.core.model.GamePropDensity
import com.polyphemus.core.model.Obstacle
import com.polyphemus.core.model.ReadingFlag

/** Metres of trace between props, per layer; the jitter around it is ±40 %. */
class PropSpacing(
    val groundM: Float,
    val cloudM: Float,
    val birdM: Float,
) {
    companion object {
        fun of(density: GamePropDensity): PropSpacing = when (density) {
            GamePropDensity.Sparse -> PropSpacing(110f, 220f, 420f)
            GamePropDensity.Busy -> PropSpacing(45f, 100f, 190f)
        }
    }
}

enum class PropKind {
    Pine, Tree, Rock, Cabin, Windmill,
    Cloud, Bird,
    SignLow, SignHigh,
}

/** Parallel primitive arrays in ascending world x; every field is read-only after the build. */
class PropField internal constructor(
    /** [PropKind.ordinal] per entry. */
    val kinds: IntArray,
    val xs: FloatArray,
    /** World y: the anchor the glyph hangs from — its feet, its centre, or its face. */
    val ys: FloatArray,
    /** [0, 1): size, phase and variant; the draw derives every per-prop difference from it. */
    val seeds: FloatArray,
    /** A sign's mg/dL at the extreme; 0 otherwise. */
    val amounts: FloatArray,
) {
    val size: Int get() = kinds.size

    fun kindAt(i: Int): PropKind = PropKind.entries[kinds[i]]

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

    companion object {
        val EMPTY = PropField(IntArray(0), FloatArray(0), FloatArray(0), FloatArray(0), FloatArray(0))
    }
}

/** One field per draw pass, so each culls with one binary search and parallax shifts per field. */
class PropSet(
    val ground: PropField,
    /** Parallax [CLOUD_PARALLAX] and wind [CLOUD_DRIFT_MS]. */
    val clouds: PropField,
    /** Fly at [BIRD_SPEED_MS] toward −x. */
    val birds: PropField,
    val signs: PropField,
    /** One per sign, "LO" or "HI"; a string per entry so the draw lays out once. */
    val signLabels: Array<String>,
) {
    companion object {
        val EMPTY = PropSet(PropField.EMPTY, PropField.EMPTY, PropField.EMPTY, PropField.EMPTY, emptyArray())
    }
}

/** Half width (m) of a ground prop: its box, shared by glyph and collider. */
fun propHalfW(kind: PropKind, seed: Float): Float = propScale(seed) * when (kind) {
    PropKind.Pine -> 8f
    PropKind.Tree -> 10f
    PropKind.Rock -> 7f
    PropKind.Cabin -> 14f
    PropKind.Windmill -> 3f
    else -> 0f
}

/** Height (m) of a ground prop up from the ground line. */
fun propH(kind: PropKind, seed: Float): Float = propScale(seed) * when (kind) {
    PropKind.Pine -> 40f
    PropKind.Tree -> 34f
    PropKind.Rock -> 7f
    PropKind.Cabin -> 22f
    PropKind.Windmill -> 26f
    else -> 0f
}

private fun propScale(seed: Float): Float = 0.8f + 0.4f * seed

/** Thinnest a box may go once inset; a tree's trunk still stands. */
private const val MIN_BOX_M = 0.5f

/** Solid props as boxes, skipping those between [behindM] before and [aheadM] past [teeX]. */
fun PropSet.obstacles(
    teeX: Float,
    behindM: Float,
    aheadM: Float,
    /** Off every face but a grounded base: the ball's radius, so the drawn ball meets the edge. */
    insetM: Float = 0f,
): List<Obstacle> {
    val f = ground
    val out = ArrayList<Obstacle>(f.size)
    fun box(x: Float, halfW: Float, h: Float, lift: Float) {
        val hw = (halfW - insetM).coerceAtLeast(MIN_BOX_M)
        if (lift > 0f) {
            out.add(Obstacle(x, hw, (h - 2f * insetM).coerceAtLeast(MIN_BOX_M), lift + insetM))
        } else {
            out.add(Obstacle(x, hw, (h - insetM).coerceAtLeast(MIN_BOX_M), 0f))
        }
    }
    for (i in 0 until f.size) {
        val kind = f.kindAt(i)
        val seed = f.seeds[i]
        val x = f.xs[i]
        val halfW = propHalfW(kind, seed)
        val h = propH(kind, seed)
        if (x + halfW >= teeX - behindM && x - halfW <= teeX + aheadM) continue
        // Each box traces the glyph: a trunk and a crown, a wall and a roof, never the whole frame.
        when (kind) {
            PropKind.Pine -> {
                box(x, halfW * 0.12f, h * 0.2f, 0f)
                box(x, halfW * 0.5f, h * 0.6f, h * 0.18f)
            }
            PropKind.Tree -> {
                box(x, halfW * 0.14f, h * 0.5f, 0f)
                box(x, halfW * 0.8f, h * 0.5f, h * 0.45f)
            }
            PropKind.Rock -> box(x, halfW * 0.8f, h * 0.8f, 0f)
            PropKind.Cabin -> {
                box(x, halfW, h * 0.55f, 0f)
                box(x, halfW * 0.55f, h * 0.4f, h * 0.55f)
            }
            PropKind.Windmill -> box(x, halfW * 0.6f, h * 0.9f, 0f)
            else -> Unit
        }
    }
    return out
}

/** Clouds cross the panel at half the camera's pace, and drift downwind on their own. */
const val CLOUD_PARALLAX = 0.5f
const val CLOUD_DRIFT_MS = 1.5f
const val BIRD_SPEED_MS = 6f

/** Metres either side of a sample the ground must be solid for a prop to stand there. */
private const val FOOTING_M = 2f

/** Metres above the ground line the sky starts; a cloud never sits on a hill. */
private const val SKY_FLOOR_M = 15f

/** Two dropouts this far apart cut an excursion in two: sensor silence proves nothing. */
private const val MAX_GAP_MIN = 30f

/** Weighted kinds; the weight is how many draws of the bag the kind holds. */
private val GROUND = intArrayOf(
    PropKind.Pine.ordinal, PropKind.Pine.ordinal, PropKind.Pine.ordinal, PropKind.Pine.ordinal,
    PropKind.Pine.ordinal, PropKind.Pine.ordinal, PropKind.Tree.ordinal, PropKind.Tree.ordinal,
    PropKind.Rock.ordinal, PropKind.Rock.ordinal, PropKind.Rock.ordinal, PropKind.Cabin.ordinal,
    PropKind.Windmill.ordinal,
)

/** Deterministic in the track's start: the same day always grows the same world. */
fun buildProps(
    track: GameTrack,
    readings: List<CgmReading>,
    thresholds: AlertThresholds?,
    density: GamePropDensity,
): PropSet {
    if (!track.isPlayable) return PropSet.EMPTY
    val spacing = PropSpacing.of(density)
    val rng = Xorshift(track.startMs)
    val top = track.map.worldHeight

    val ground = scatter(track, rng, spacing.groundM, GROUND, needsFooting = true) { g, _ -> g }
    val clouds = scatter(track, rng, spacing.cloudM, intArrayOf(PropKind.Cloud.ordinal), needsFooting = false) { g, r ->
        skyY(g, r, top)
    }
    val birds = scatter(track, rng, spacing.birdM, intArrayOf(PropKind.Bird.ordinal), needsFooting = false) { g, r ->
        skyY(g, r, top)
    }

    val (signs, labels) = if (thresholds == null) PropField.EMPTY to emptyArray() else signs(track, readings, thresholds)
    return PropSet(ground, clouds, birds, signs, labels)
}

/** Sky y as a share of what is left above the ground, never under [SKY_FLOOR_M] of it. */
private fun skyY(g: Float, r: Float, top: Float): Float {
    val floor = (if (g.isFinite()) g else 0f) + SKY_FLOOR_M
    return floor + r * (top + SKY_FLOOR_M - floor).coerceAtLeast(10f)
}

/** Walks the track at [spacingM] ± 40 %, skipping every spot whose footing is a gap. */
private inline fun scatter(
    track: GameTrack,
    rng: Xorshift,
    spacingM: Float,
    bag: IntArray,
    needsFooting: Boolean,
    yOf: (ground: Float, r: Float) -> Float,
): PropField {
    val length = track.length
    val cap = (length / (spacingM * 0.6f)).toInt() + 2
    val kinds = IntArray(cap)
    val xs = FloatArray(cap)
    val ys = FloatArray(cap)
    val seeds = FloatArray(cap)
    var n = 0
    var x = spacingM * rng.next()
    while (x < length && n < cap) {
        val g = track.groundAt(x)
        val footed = g.isFinite() && track.groundAt(x - FOOTING_M).isFinite() && track.groundAt(x + FOOTING_M).isFinite()
        if (footed || !needsFooting) {
            val kind = bag[(rng.next() * bag.size).toInt().coerceIn(0, bag.size - 1)]
            val seed = rng.next()
            kinds[n] = kind
            xs[n] = x
            ys[n] = yOf(g, rng.next())
            seeds[n] = seed
            n++
        }
        x += spacingM * (0.6f + 0.8f * rng.next())
    }
    return PropField(kinds.copyOf(n), xs.copyOf(n), ys.copyOf(n), seeds.copyOf(n), FloatArray(n))
}

/** One sign per EXCURSION, at its extreme; a dropout longer than [MAX_GAP_MIN] cuts a run. */
private fun signs(
    track: GameTrack,
    readings: List<CgmReading>,
    thresholds: AlertThresholds,
): Pair<PropField, Array<String>> {
    val scored = readings.asSequence()
        .filter { it.bgMgdl != null && it.flag == ReadingFlag.NORMAL }
        .sortedBy { it.tsMs }
        .toList()
    val map = track.map
    val kinds = ArrayList<Int>()
    val xs = ArrayList<Float>()
    val ys = ArrayList<Float>()
    val amounts = ArrayList<Float>()
    val gapMs = MAX_GAP_MIN.toDouble() * 60_000.0

    fun place(kind: PropKind, r: CgmReading) {
        if (r.tsMs < track.startMs || r.tsMs > track.endMs) return
        val x = map.worldXOf(r.tsMs)
        val g = track.groundAt(x)
        if (!g.isFinite()) return
        kinds.add(kind.ordinal)
        xs.add(x)
        ys.add(g)
        amounts.add(r.bgMgdl!!.toFloat())
    }

    var i = 0
    while (i < scored.size) {
        val bg = scored[i].bgMgdl!!
        val low = bg < thresholds.lowMgdl
        // Inclusive, like AlertThresholds.bandFor: exactly high reads HIGH everywhere else.
        val high = bg >= thresholds.highMgdl
        if (!low && !high) { i++; continue }
        var j = i
        var extreme = i
        while (j + 1 < scored.size && (scored[j + 1].tsMs - scored[j].tsMs) <= gapMs) {
            val next = scored[j + 1].bgMgdl!!
            if (low && next >= thresholds.lowMgdl) break
            if (high && next < thresholds.highMgdl) break
            j++
            if (low && next < scored[extreme].bgMgdl!!) extreme = j
            if (high && next > scored[extreme].bgMgdl!!) extreme = j
        }
        place(if (low) PropKind.SignLow else PropKind.SignHigh, scored[extreme])
        i = j + 1
    }

    val n = kinds.size
    if (n == 0) return PropField.EMPTY to emptyArray()
    val order = (0 until n).sortedBy { xs[it] }
    val field = PropField(
        kinds = IntArray(n) { kinds[order[it]] },
        xs = FloatArray(n) { xs[order[it]] },
        ys = FloatArray(n) { ys[order[it]] },
        seeds = FloatArray(n),
        amounts = FloatArray(n) { amounts[order[it]] },
    )
    val labels = Array(n) { signLabel(field.kinds[it]) }
    return field to labels
}

private fun signLabel(kind: Int): String = if (kind == PropKind.SignLow.ordinal) "LO" else "HI"

/** Marsaglia xorshift64*, seeded once; `next()` is uniform in [0, 1). */
private class Xorshift(seed: Long) {
    private var s = if (seed == 0L) 0x9E3779B97F4A7C15uL.toLong() else seed

    fun next(): Float {
        s = s xor (s ushr 12)
        s = s xor (s shl 25)
        s = s xor (s ushr 27)
        val v = (s * 2685821657736338717L) ushr 40
        return v.toFloat() / (1L shl 24).toFloat()
    }
}
