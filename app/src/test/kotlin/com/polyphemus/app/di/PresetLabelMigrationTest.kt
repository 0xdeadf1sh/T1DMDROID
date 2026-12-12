package com.polyphemus.app.di

import com.polyphemus.core.nativecore.StubNativeCore
import com.polyphemus.data.db.MigrationRunner
import org.junit.Assert.assertEquals
import org.junit.Test

class PresetLabelMigrationTest {
    @Test
    fun `the v36 migration renames to exactly the catalogue's labels`() {
        assertEquals(
            StubNativeCore().insulinPresetCatalog().map { it.label },
            MigrationRunner.PRESET_LABELS_36,
        )
    }
}
