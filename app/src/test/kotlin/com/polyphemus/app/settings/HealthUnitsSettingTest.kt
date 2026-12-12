package com.polyphemus.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthUnitsSettingTest {

    @Test
    fun `units round-trip`() {
        val units = mapOf("weight" to "lb", "temperature" to "F", "hba1c" to "mmol_mol")
        assertEquals(units, SettingsStore.decodeHealthUnits(SettingsStore.encodeHealthUnits(units)))
    }

    @Test
    fun `absent or malformed text decodes to defaults`() {
        assertTrue(SettingsStore.decodeHealthUnits(null).isEmpty())
        assertTrue(SettingsStore.decodeHealthUnits("").isEmpty())
        assertEquals(mapOf("weight" to "lb"), SettingsStore.decodeHealthUnits("weight=lb;junk;=x;y=;a=b=c"))
    }

    @Test
    fun `the choice travels with a settings export`() {
        assertTrue(SettingsStore.isConfigKey("ui.health_units"))
    }
}
