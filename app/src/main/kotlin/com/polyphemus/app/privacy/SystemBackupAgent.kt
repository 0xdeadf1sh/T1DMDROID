package com.polyphemus.app.privacy

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.ParcelFileDescriptor
import java.io.File

/** Cloud backup and device transfer copy app data only while the System backup switch allows it. */
class SystemBackupAgent : BackupAgent() {

    override fun onFullBackup(data: FullBackupDataOutput) {
        val policy = SystemBackupMirror.read(this)
        if (allowsFullBackup(policy.systemBackup, policy.e2eOnly, data.transportFlags)) super.onFullBackup(data)
    }

    // fullBackupOnly: the key-value pair below is never called.
    override fun onBackup(oldState: ParcelFileDescriptor?, data: BackupDataOutput?, newState: ParcelFileDescriptor?) {}

    override fun onRestore(data: BackupDataInput?, appVersionCode: Int, newState: ParcelFileDescriptor?) {}
}

/** A phone-to-phone transfer has no stored copy, so the end-to-end switch does not apply to it. */
internal fun allowsFullBackup(systemBackup: Boolean, e2eOnly: Boolean, transportFlags: Int): Boolean {
    if (!systemBackup) return false
    if (transportFlags and BackupAgent.FLAG_DEVICE_TO_DEVICE_TRANSFER != 0) return true
    return !e2eOnly || transportFlags and BackupAgent.FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED != 0
}

data class SystemBackupPolicy(val systemBackup: Boolean, val e2eOnly: Boolean) {
    companion object {
        /** What a missing or unreadable mirror means: no backup, and encrypted-only. */
        val CLOSED = SystemBackupPolicy(systemBackup = false, e2eOnly = true)
    }
}

/** The switches outside Room, in noBackupFilesDir: a backup runs without PolyphemusApplication. */
object SystemBackupMirror {

    private const val FILE = "system_backup"
    private const val ON = "1"
    private const val OFF = "0"

    fun read(context: Context): SystemBackupPolicy = read(context.noBackupFilesDir)

    fun write(context: Context, policy: SystemBackupPolicy) = write(context.noBackupFilesDir, policy)

    /** `<backup>;<e2e>`; anything but an exact "1" for backup, or "0" for e2e, reads closed. */
    internal fun read(dir: File): SystemBackupPolicy {
        val text = runCatching { File(dir, FILE).readText() }.getOrNull() ?: return SystemBackupPolicy.CLOSED
        val parts = text.split(';')
        return SystemBackupPolicy(systemBackup = parts[0] == ON, e2eOnly = parts.getOrNull(1) != OFF)
    }

    internal fun write(dir: File, policy: SystemBackupPolicy) {
        val target = File(dir, FILE)
        val body = (if (policy.systemBackup) ON else OFF) + ";" + (if (policy.e2eOnly) ON else OFF)
        val written = runCatching {
            val tmp = File(dir, "$FILE.tmp")
            tmp.writeText(body)
            tmp.renameTo(target)
        }.getOrDefault(false)
        // A stale "1" must not outlive a failed write.
        if (!written) target.delete()
    }
}
