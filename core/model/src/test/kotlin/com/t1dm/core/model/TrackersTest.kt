package com.t1dm.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackersTest {

    @Test
    fun `a new install gets weight, sleep, blood pressure and medications`() {
        assertEquals(setOf("weight", "sleep", "blood_pressure", "medications"), Trackers.initial(emptySet(), false))
    }

    @Test
    fun `an install with data gets exactly what holds data`() {
        assertEquals(setOf("caffeine", "medications"), Trackers.initial(setOf("caffeine", "no_such_type"), true))
        assertEquals(setOf("ldl"), Trackers.initial(setOf("ldl"), false))
    }

    @Test
    fun `encoding round-trips and an empty choice stays empty`() {
        val on = setOf("weight", "medications", "spo2")
        assertEquals(on, Trackers.decode(Trackers.encode(on)))
        assertTrue(Trackers.decode("").isEmpty())
        assertEquals(setOf("weight"), Trackers.decode("weight,bogus"))
    }
}
