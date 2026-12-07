package com.t1dm.app.privacy

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemBackupMirrorTest {

    private val dir: File = Files.createTempDirectory("mirror").toFile().apply { deleteOnExit() }

    @Test
    fun `a missing mirror reads as off`() {
        assertFalse(SystemBackupMirror.read(dir))
    }

    @Test
    fun `on and off round-trip`() {
        SystemBackupMirror.write(dir, true)
        assertTrue(SystemBackupMirror.read(dir))
        SystemBackupMirror.write(dir, false)
        assertFalse(SystemBackupMirror.read(dir))
    }

    @Test
    fun `a failed write leaves the switch off, not at its last value`() {
        SystemBackupMirror.write(dir, true)
        File(dir, "system_backup.tmp").mkdir()
        SystemBackupMirror.write(dir, true)
        assertFalse(SystemBackupMirror.read(dir))
    }

    @Test
    fun `anything but the on marker reads as off`() {
        File(dir, "system_backup").writeText("true")
        assertFalse(SystemBackupMirror.read(dir))
    }

    @Test
    fun `an unreadable directory reads as off`() {
        assertFalse(SystemBackupMirror.read(File(dir, "absent")))
    }
}
