package com.polyphemus.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DataExportTest {

    @Test
    fun `every kind has a distinct key and measurement kinds share the type key`() {
        assertEquals(ExportKind.ALL.size, ExportKind.ALL.map { it.key }.toSet().size)
        MeasurementType.entries.forEach { assertEquals(it, ExportKind.forKey(it.key)?.measurement) }
    }

    @Test
    fun `decode keeps known keys in declared order`() {
        assertEquals(listOf(ExportKind.GLUCOSE, ExportKind.MEDICATIONS), ExportKind.decode("medications, glucose,nope"))
        assertEquals("glucose,medications", ExportKind.encode(setOf(ExportKind.MEDICATIONS, ExportKind.GLUCOSE)))
        assertTrue(ExportKind.decode("").isEmpty())
        assertEquals(listOf(ExportKind.EXERCISE, ExportKind.LOGGED_EXERCISE), ExportKind.decode("logged_exercise,exercise"))
    }

    @Test
    fun `one csv table is plain, more are zipped`() {
        val one = ExportRequest(listOf(ExportKind.GLUCOSE), ExportFormat.CSV, 0, 0)
        assertFalse(one.zipped)
        assertEquals("text/csv", one.mime)
        assertTrue(one.copy(kinds = listOf(ExportKind.MEDICATIONS)).zipped)
        assertTrue(one.copy(kinds = listOf(ExportKind.EXERCISE), includeRoute = true).zipped)
        assertFalse(one.copy(kinds = listOf(ExportKind.EXERCISE)).zipped)
        assertFalse(one.copy(kinds = listOf(ExportKind.LOGGED_EXERCISE), includeRoute = true).zipped)
        assertTrue(one.copy(kinds = listOf(ExportKind.EXERCISE, ExportKind.LOGGED_EXERCISE)).zipped)
        assertEquals("zip", one.copy(kinds = listOf(ExportKind.GLUCOSE, ExportKind.MEALS)).extension)
        assertEquals("json", one.copy(kinds = listOf(ExportKind.GLUCOSE, ExportKind.MEALS), format = ExportFormat.JSON).extension)
    }
}
