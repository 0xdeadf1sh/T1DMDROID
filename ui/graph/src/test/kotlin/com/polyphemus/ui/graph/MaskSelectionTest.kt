package com.polyphemus.ui.graph

import org.junit.Assert.assertEquals
import org.junit.Test

class MaskSelectionTest {

    private val patchMs = 6 * 300_000L // 30 min
    private val t0 = 1_700_000_000_000L / patchMs * patchMs

    private fun controls(maxSpanPatches: Int = 4) = MaskControls(patchMs = patchMs, maxSpanPatches = maxSpanPatches)

    @Test
    fun a_drag_snaps_to_absolute_patch_boundaries() {
        val c = controls()
        val from = t0 + 10 * patchMs + 7 * 60_000L
        val to = t0 + 11 * patchMs + 2 * 60_000L
        val out = selectionOf(from, to, c)!!

        assertEquals(t0 + 10 * patchMs, out.startMs)
        assertEquals(t0 + 12 * patchMs, out.endMs)
        assertEquals(2, out.patches(patchMs))
    }

    @Test
    fun a_drag_inside_one_patch_selects_it_whole() {
        val c = controls()
        val out = selectionOf(t0 + 5 * patchMs + 60_000L, t0 + 5 * patchMs + 120_000L, c)!!
        assertEquals(1, out.patches(patchMs))
        assertEquals(t0 + 5 * patchMs, out.startMs)
    }

    @Test
    fun direction_does_not_change_the_stretch() {
        val c = controls()
        assertEquals(
            selectionOf(t0 + 2 * patchMs, t0 + 4 * patchMs, c),
            selectionOf(t0 + 4 * patchMs, t0 + 2 * patchMs, c),
        )
    }

    @Test
    fun a_too_long_drag_is_clamped_to_the_cap() {
        val c = controls(maxSpanPatches = 4)
        val out = selectionOf(t0 + 2 * patchMs, t0 + 20 * patchMs, c)!!
        assertEquals(4, out.patches(patchMs))
        assertEquals(t0 + 2 * patchMs, out.startMs)
    }

    @Test
    fun a_backwards_drag_is_clamped_towards_its_own_anchor() {
        val c = controls(maxSpanPatches = 4)
        val out = selectionOf(t0 + 20 * patchMs, t0 + 2 * patchMs, c)!!
        assertEquals(4, out.patches(patchMs))
        assertEquals("the end the finger settled on survives", t0 + 21 * patchMs, out.endMs)
    }

    @Test
    fun a_degenerate_patch_size_selects_nothing() {
        val c = controls().copy(patchMs = 0L)
        assertEquals(null, selectionOf(t0, t0 + 10 * patchMs, c))
    }

    /** endMs exclusive: anchor a left-handle drag on endMs-patchMs, or the right edge grows. */
    @Test
    fun a_left_handle_resize_holds_the_right_edge() {
        val c = controls(maxSpanPatches = 8)
        val sel = MaskSelection(t0 + 4 * patchMs, t0 + 8 * patchMs)

        val resized = selectionOf(sel.endMs - c.patchMs, t0 + 2 * patchMs, c)!!
        assertEquals("the right edge did not move", sel.endMs, resized.endMs)
        assertEquals(t0 + 2 * patchMs, resized.startMs)

        val other = selectionOf(sel.startMs, t0 + 10 * patchMs, c)!!
        assertEquals("the left edge did not move", sel.startMs, other.startMs)
        assertEquals(t0 + 11 * patchMs, other.endMs)
    }
}
