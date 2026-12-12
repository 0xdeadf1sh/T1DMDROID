package com.polyphemus.app

import com.polyphemus.app.backup.exportKindsFor
import com.polyphemus.core.model.ExportKind
import com.polyphemus.core.model.MeasurementType
import com.polyphemus.core.model.Trackers
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerExportTest {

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
    fun `health is off the ring`() {
        assertFalse("health" in destinations.map { it.route })
    }
}
