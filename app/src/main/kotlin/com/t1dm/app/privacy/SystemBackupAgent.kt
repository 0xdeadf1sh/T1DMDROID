package com.t1dm.app.privacy

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.ParcelFileDescriptor
import java.io.File

/** Cloud backup and device transfer copy app data only while the System backup switch is on. */
class SystemBackupAgent : BackupAgent() {

    override fun onFullBackup(data: FullBackupDataOutput) {
        if (SystemBackupMirror.read(this)) super.onFullBackup(data)
    }

    // fullBackupOnly: the key-value pair below is never called.
    override fun onBackup(oldState: ParcelFileDescriptor?, data: BackupDataOutput?, newState: ParcelFileDescriptor?) {}

    override fun onRestore(data: BackupDataInput?, appVersionCode: Int, newState: ParcelFileDescriptor?) {}
}

/** The switch outside Room, in noBackupFilesDir: a backup runs without T1dmApplication. */
object SystemBackupMirror {

    private const val FILE = "system_backup"
    private const val ON = "1"

    fun read(context: Context): Boolean = read(context.noBackupFilesDir)

    fun write(context: Context, on: Boolean) = write(context.noBackupFilesDir, on)

    /** Missing or unreadable reads as off. */
    internal fun read(dir: File): Boolean =
        runCatching { File(dir, FILE).readText() == ON }.getOrDefault(false)

    internal fun write(dir: File, on: Boolean) {
        val target = File(dir, FILE)
        val written = runCatching {
            val tmp = File(dir, "$FILE.tmp")
            tmp.writeText(if (on) ON else "0")
            tmp.renameTo(target)
        }.getOrDefault(false)
        // A stale "1" must not outlive a failed write.
        if (!written) target.delete()
    }
}
