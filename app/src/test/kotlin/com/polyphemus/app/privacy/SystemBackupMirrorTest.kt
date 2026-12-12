package com.polyphemus.app.privacy

import android.app.backup.BackupAgent.FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED
import android.app.backup.BackupAgent.FLAG_DEVICE_TO_DEVICE_TRANSFER
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemBackupMirrorTest {

    private val dir: File = Files.createTempDirectory("mirror").toFile().apply { deleteOnExit() }

    @Test
    fun `a missing mirror reads as off and encrypted-only`() {
        assertEquals(SystemBackupPolicy.CLOSED, SystemBackupMirror.read(dir))
    }

    @Test
    fun `every pair round-trips`() {
        for (backup in listOf(true, false)) for (e2e in listOf(true, false)) {
            val p = SystemBackupPolicy(backup, e2e)
            SystemBackupMirror.write(dir, p)
            assertEquals(p, SystemBackupMirror.read(dir))
        }
    }

    @Test
    fun `a failed write leaves the switch off, not at its last value`() {
        SystemBackupMirror.write(dir, SystemBackupPolicy(systemBackup = true, e2eOnly = false))
        File(dir, "system_backup.tmp").mkdir()
        SystemBackupMirror.write(dir, SystemBackupPolicy(systemBackup = true, e2eOnly = false))
        assertEquals(SystemBackupPolicy.CLOSED, SystemBackupMirror.read(dir))
    }

    @Test
    fun `anything but the exact markers reads closed`() {
        File(dir, "system_backup").writeText("true;false")
        assertEquals(SystemBackupPolicy.CLOSED, SystemBackupMirror.read(dir))
    }

    @Test
    fun `a mirror written before the encrypted-only switch keeps backup and reads encrypted-only`() {
        File(dir, "system_backup").writeText("1")
        assertEquals(SystemBackupPolicy(systemBackup = true, e2eOnly = true), SystemBackupMirror.read(dir))
    }

    @Test
    fun `an unreadable directory reads closed`() {
        assertEquals(SystemBackupPolicy.CLOSED, SystemBackupMirror.read(File(dir, "absent")))
    }

    @Test
    fun `system backup off backs up nothing, whatever the transport`() {
        for (e2e in listOf(true, false)) for (flags in ALL_FLAGS) assertFalse(allowsFullBackup(false, e2e, flags))
    }

    @Test
    fun `a device-to-device transfer ignores the encrypted-only switch`() {
        assertTrue(allowsFullBackup(true, true, D2D))
        assertTrue(allowsFullBackup(true, true, D2D or CSE))
        assertTrue(allowsFullBackup(true, false, D2D))
    }

    @Test
    fun `encrypted-only refuses a cloud backup without client-side encryption`() {
        assertFalse(allowsFullBackup(true, true, 0))
        assertTrue(allowsFullBackup(true, true, CSE))
    }

    @Test
    fun `with encrypted-only off any cloud backup proceeds`() {
        assertTrue(allowsFullBackup(true, false, 0))
        assertTrue(allowsFullBackup(true, false, CSE))
    }

    @Test
    fun `unknown flag bits change nothing`() {
        assertFalse(allowsFullBackup(true, true, 1 shl 8))
        assertTrue(allowsFullBackup(true, true, CSE or (1 shl 8)))
    }

    private companion object {
        const val CSE = FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED
        const val D2D = FLAG_DEVICE_TO_DEVICE_TRANSFER
        val ALL_FLAGS = listOf(0, CSE, D2D, CSE or D2D)
    }
}
