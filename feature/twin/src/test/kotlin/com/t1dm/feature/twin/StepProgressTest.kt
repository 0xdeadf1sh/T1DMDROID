package com.t1dm.feature.twin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StepProgressTest {

    @Test
    fun `no goal gives no progress`() {
        assertNull(stepProgress(4_000, 0))
        assertNull(stepProgress(4_000, -1))
    }

    @Test
    fun `progress is the plain share, capped at the goal`() {
        assertEquals(0.5f, stepProgress(4_000, 8_000)!!, 1e-6f)
        assertEquals(1f, stepProgress(12_000, 8_000)!!, 1e-6f)
        assertEquals(0f, stepProgress(0, 8_000)!!, 1e-6f)
    }
}
