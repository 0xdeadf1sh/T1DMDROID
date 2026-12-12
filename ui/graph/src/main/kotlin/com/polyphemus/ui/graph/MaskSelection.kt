package com.polyphemus.ui.graph

/** The edit bar's selection grid: [patchMs] wide steps, at most [maxSpanPatches] of them. */
data class MaskControls(
    val patchMs: Long,
    val maxSpanPatches: Int,
)

/** Half-open `[startMs, endMs)`, both ends on absolute patch boundaries. */
data class MaskSelection(val startMs: Long, val endMs: Long) {
    fun patches(patchMs: Long): Int = ((endMs - startMs) / patchMs).toInt()
}

/** Absolute boundaries, not window-relative: a window-derived one would move under a pan. */
internal fun snapDown(ms: Long, patchMs: Long): Long = Math.floorDiv(ms, patchMs) * patchMs

/** One stretch, snapped to patches; clamps past the longest span, shrinking toward the anchor. */
fun selectionOf(dragFromMs: Long, dragToMs: Long, c: MaskControls): MaskSelection? {
    if (c.patchMs <= 0L) return null
    val lo = snapDown(minOf(dragFromMs, dragToMs), c.patchMs)
    // Exclusive end, so a drag inside one patch still selects that patch.
    val hi = snapDown(maxOf(dragFromMs, dragToMs), c.patchMs) + c.patchMs
    val cap = c.maxSpanPatches.coerceAtLeast(1)
    val patches = ((hi - lo) / c.patchMs).toInt().coerceAtLeast(1)
    val forward = dragToMs >= dragFromMs
    val capped = cap.toLong() * c.patchMs
    // Which end the finger settled on is which end survives the clamp.
    return when {
        patches <= cap -> MaskSelection(lo, hi)
        forward -> MaskSelection(lo, lo + capped)
        else -> MaskSelection(hi - capped, hi)
    }
}

/** The pointer handler is keyed on this; a re-key cancels a gesture in flight. */
internal enum class GraphGesture { NAVIGATE, PAINT, EDIT }

/** A second finger switches SELECT to TRANSFORM, one-way. */
internal enum class EditGesture { SELECT, TRANSFORM }

/** Drawn stretch so snapping travels, not teleports; Double not Float: ~130ms gap by 2026. */
internal fun lerpSelection(from: MaskSelection?, to: MaskSelection?, t: Float): MaskSelection? {
    if (to == null) return null
    if (from == null || t >= 1f) return to
    val p = t.toDouble().coerceIn(0.0, 1.0)
    fun mix(a: Long, b: Long): Long = (a + (b - a) * p).toLong()
    return MaskSelection(mix(from.startMs, to.startMs), mix(from.endMs, to.endMs))
}

internal data class SelectionTween(val from: MaskSelection?, val to: MaskSelection?)
