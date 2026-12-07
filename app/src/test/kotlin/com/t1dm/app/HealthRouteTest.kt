package com.t1dm.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HealthRouteTest {

    @Test
    fun `health sits on the ring beside stats, so both modes reach it`() {
        val routes = destinations.map { it.route }
        assertEquals(routes.indexOf("stats") + 1, routes.indexOf("health"))
    }

    @Test
    fun `a tracker climbs back to Health`() {
        assertEquals(listOf("Health" to null), crumbsFor("health", null).map { EnglishStrings.resolve(it.label) to it.route })
        val trail = crumbsFor("health/{type}", null, healthType = "weight")
        assertEquals(2, trail.size)
        assertEquals("Health" to "health", EnglishStrings.resolve(trail[0].label) to trail[0].route)
        assertNull(trail[1].route)
    }

    @Test
    fun `an unknown tracker key still yields a trail rather than a crash`() {
        val trail = crumbsFor("health/{type}", null, healthType = "vo2max")
        assertEquals("vo2max", EnglishStrings.resolve(trail[1].label))
    }
}
