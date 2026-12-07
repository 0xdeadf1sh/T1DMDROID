package com.t1dm.app

import com.t1dm.app.backup.exportKindsFor
import com.t1dm.core.model.ExportKind
import com.t1dm.core.model.MeasurementType
import com.t1dm.core.model.Trackers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthRouteTest {

    @Test
    fun `health sits on the ring beside stats, so both modes reach it`() {
        val routes = destinations.map { it.route }
        assertEquals(routes.indexOf("stats") + 1, routes.indexOf("health"))
    }

    @Test
    fun `health leaves the ring while it would list nothing, and returns with a tracker or medications`() {
        fun routes(on: Set<String>?) = ringFor(healthShown(on)).map { it.route }
        assertFalse("health" in routes(null))
        assertFalse("health" in routes(emptySet()))
        assertFalse("health" in routes(Trackers.resolve(mapOf(Trackers.MEDICATIONS to false))))
        assertTrue("health" in routes(Trackers.resolve(emptyMap())))
        assertTrue("health" in routes(Trackers.resolve(mapOf(Trackers.MEDICATIONS to false, "weight" to true))))
        assertEquals(destinations.map { it.route }.filter { it != "health" }, routes(emptySet()))
    }

    @Test
    fun `a switched-off tracker leaves the export list, other tables stay`() {
        val keys = exportKindsFor(emptySet()).map { it.key }
        assertTrue(MeasurementType.entries.none { it.key in keys })
        assertFalse(ExportKind.MEDICATIONS.key in keys)
        assertTrue(listOf("glucose", "meals", "insulin", "exercise", "logged_exercise", "steps").all { it in keys })
        val on = exportKindsFor(setOf("weight", Trackers.MEDICATIONS)).map { it.key }
        assertTrue("weight" in on && ExportKind.MEDICATIONS.key in on && "sleep" !in on)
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
