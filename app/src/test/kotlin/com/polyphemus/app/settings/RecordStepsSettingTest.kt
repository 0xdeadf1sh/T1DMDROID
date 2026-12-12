package com.polyphemus.app.settings

import org.junit.Assert.assertFalse
import org.junit.Test

class RecordStepsSettingTest {

    /** The switch mirrors this phone's grant; an imported "on" would claim one it lacks. */
    @Test
    fun `the switch does not travel in a config export`() {
        assertFalse(SettingsStore.isConfigKey(SettingsStore.K_RECORD_STEPS))
    }
}
