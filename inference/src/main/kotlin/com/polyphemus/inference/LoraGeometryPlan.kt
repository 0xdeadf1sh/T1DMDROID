package com.polyphemus.inference

/** Steps from a window's first context step: the horizon and the whole window. */
internal class LoraSpanShape(
    val ctxSteps: Int,
    val spanOff: Int,
    val spanLen: Int,
    val winLen: Int,
)

/** The trailing forecast; null when the model forecasts nothing. */
internal fun loraSpanShape(ctxPatches: Int, patchSize: Int, predSteps: Int): LoraSpanShape? {
    if (predSteps <= 0) return null
    val ctxSteps = ctxPatches * patchSize
    return LoraSpanShape(ctxSteps, ctxSteps, predSteps, ctxSteps + predSteps)
}

/** Onsets chained while each is ≤ [mergeMs] after the last; each cluster as first..last ms. */
internal fun eventClusters(sortedOnsets: LongArray, mergeMs: Long): List<LongRange> {
    if (sortedOnsets.isEmpty()) return emptyList()
    val out = ArrayList<LongRange>()
    var first = sortedOnsets[0]
    var last = first
    for (i in 1 until sortedOnsets.size) {
        val t = sortedOnsets[i]
        if (t - last > mergeMs) {
            out.add(first..last)
            first = t
        }
        last = t
    }
    out.add(first..last)
    return out
}

/** The horizon opens on the step after the cluster's last onset. */
internal fun eventWindowStart(shape: LoraSpanShape, lastStep: Int): Int = lastStep + 1 - shape.spanOff

/** The step an event beside the horizon sits on, per [eventWindowStart]. */
internal fun boundaryStep(shape: LoraSpanShape, w: Int): Int = w + shape.spanOff - 1
