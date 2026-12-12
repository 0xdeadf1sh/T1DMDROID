package com.polyphemus.ui.graph

import org.junit.Assert.assertEquals
import org.junit.Test

class PanelTweenTest {

    private val patchMs = 6 * 300_000L
    private val t0 = 1_700_000_000_000L / patchMs * patchMs

    @Test
    fun a_selection_interpolates_both_edges_and_lands_exactly() {
        val from = MaskSelection(t0, t0 + 2 * patchMs)
        val to = MaskSelection(t0 + 4 * patchMs, t0 + 8 * patchMs)

        assertEquals(from, lerpSelection(from, to, 0f))
        assertEquals(to, lerpSelection(from, to, 1f))

        val mid = lerpSelection(from, to, 0.5f)!!
        assertEquals(t0 + 2 * patchMs, mid.startMs)
        assertEquals(t0 + 5 * patchMs, mid.endMs)
    }

    /** Epoch ms do not survive a Float — neighbours ~130 ms apart — so the mix is in Double. */
    @Test
    fun the_interpolation_keeps_millisecond_resolution() {
        val from = MaskSelection(t0, t0 + patchMs)
        val to = MaskSelection(t0 + 1000L, t0 + patchMs + 1000L)
        val mid = lerpSelection(from, to, 0.5f)!!
        assertEquals(t0 + 500L, mid.startMs)
    }

    @Test
    fun a_missing_end_snaps_rather_than_interpolating() {
        val sel = MaskSelection(t0, t0 + patchMs)
        assertEquals(null, lerpSelection(sel, null, 0.5f))
        assertEquals(sel, lerpSelection(null, sel, 0.5f))
    }

}
