package com.polyphemus.inference

import com.polyphemus.core.model.CgmReading
import com.polyphemus.core.model.ReadingFlag
import com.polyphemus.core.model.ReadingProvenance
import java.util.TreeMap

private const val GRID_MS = 300_000L
private const val PATCH_SIZE = 6

/** Rows read past the newest `maxSteps`; the carried value at the window's start comes from them. */
const val BG_SERIES_ROW_MARGIN = 12

/** Newest-first rows of one source; WARMUP/INVALID out (§3.1), gaps carried and named per patch. */
fun assembleBgSeries(
    newestFirst: List<CgmReading>,
    sourceId: String,
    maxSteps: Int,
    minSteps: Int,
): BgSeries? {
    val readings = newestFirst.filter { it.bgMgdl != null && it.flag == ReadingFlag.NORMAL }
    if (readings.size < minSteps) return null

    val byTs = TreeMap<Long, Double>()
    for (r in readings) byTs[r.tsMs] = r.bgMgdl!!.toDouble()
    val anchor = byTs.lastKey()
    val earliest = byTs.firstKey()

    var nSteps = ((anchor - earliest) / GRID_MS + 1L).toInt().coerceAtMost(maxSteps)
    nSteps -= nSteps % PATCH_SIZE
    if (nSteps < minSteps) return null

    val start = anchor - (nSteps - 1L) * GRID_MS
    val out = DoubleArray(nSteps)
    var last = byTs.floorEntry(start)?.value ?: byTs.firstEntry()?.value ?: out[0]
    for (i in 0 until nSteps) {
        val v = byTs[start + i * GRID_MS]
        if (v != null) last = v
        out[i] = last
    }
    // An interpolated slot is not a reading: a patch of them is a gap.
    val measured = readings.filter { it.provenance == ReadingProvenance.MEASURED }.mapTo(HashSet()) { it.tsMs }
    val gaps = gapPatchesOf(nSteps, PATCH_SIZE) { (start + it * GRID_MS) in measured }
    // Newest-first input; the last entry would age the anchor (§3.6-D).
    val lastMeasured = readings.firstOrNull { it.provenance == ReadingProvenance.MEASURED }?.tsMs ?: anchor
    return BgSeries(out, anchorTsMs = lastMeasured, gridStartMs = start, sourceId = sourceId, gapPatches = gaps)
}
