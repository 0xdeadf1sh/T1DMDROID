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
    fun `medications climb back through Health`() {
        fun trail(route: String, label: String?) =
            crumbsFor(route, null, label).map { EnglishStrings.resolve(it.label) to it.route }
        assertEquals(listOf("Health" to "health", "Medications" to null), trail("meds", null))
        assertEquals(
            listOf("Health" to "health", "Medications" to "meds", "Metformin" to null),
            trail("meds/{id}", "Metformin"),
        )
        assertEquals("Edit \"Metformin\"" to null, trail("meds/{id}/edit", "Metformin").last())
        assertEquals("Add medication" to null, trail("meds/{id}/edit", null).last())
    }

    @Test
    fun `an unknown tracker key still yields a trail rather than a crash`() {
        val trail = crumbsFor("health/{type}", null, healthType = "vo2max")
        assertEquals("vo2max", EnglishStrings.resolve(trail[1].label))
    }
}
