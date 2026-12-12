package com.polyphemus.app.service

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CgmScanServiceTest {

    @Test
    fun `either Bluetooth grant missing refuses the start`() {
        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_CONNECT),
            missingCgmGrants { it == Manifest.permission.BLUETOOTH_SCAN },
        )
        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_SCAN),
            missingCgmGrants { it == Manifest.permission.BLUETOOTH_CONNECT },
        )
        assertEquals(2, missingCgmGrants { false }.size)
    }

    @Test
    fun `both Bluetooth grants start it`() {
        assertTrue(missingCgmGrants { true }.isEmpty())
    }
}
