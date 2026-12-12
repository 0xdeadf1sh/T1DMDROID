package com.polyphemus.inference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoraWindowPlanTest {

    private val min = 60_000L

    @Test
    fun onsets_within_15_min_chain_into_one_event_and_16_min_splits_them() {
        val on = longArrayOf(0, 10 * min, 25 * min, 41 * min)
        assertEquals(listOf(0L..25 * min, 41 * min..41 * min), eventClusters(on, 15 * min))
    }

    @Test
    fun no_onsets_no_events() {
        assertEquals(emptyList<LongRange>(), eventClusters(LongArray(0), 15 * min))
    }

    @Test
    fun a_forecast_opens_on_the_step_after_the_last_onset() {
        val shape = loraSpanShape(8, 6, 24)!!
        val w = eventWindowStart(shape, lastStep = 103)
        assertEquals(104, w + shape.spanOff)
        assertEquals(103, boundaryStep(shape, w))
        assertEquals(48 + 24, shape.winLen)
    }

    @Test
    fun a_model_that_forecasts_nothing_poses_no_window() {
        assertNull(loraSpanShape(8, 6, 0))
    }
}
