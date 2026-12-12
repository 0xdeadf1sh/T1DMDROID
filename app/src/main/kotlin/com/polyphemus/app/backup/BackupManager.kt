package com.polyphemus.app.backup

import android.content.Context
import android.net.Uri
import com.polyphemus.app.R
import com.polyphemus.app.detail
import com.polyphemus.app.settings.SettingsStore
import com.polyphemus.core.i18n.localized
import com.polyphemus.core.common.PolyphemusDispatchers
import com.polyphemus.data.PolyphemusRepository
import com.polyphemus.data.backup.ArchiveCounts
import com.polyphemus.data.backup.BackupKey
import com.polyphemus.data.backup.EncryptedArchive
import com.polyphemus.data.backup.TamperedBackupException
import com.polyphemus.data.backup.UnsupportedBackupException
import com.polyphemus.data.backup.WrongPassphraseException
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class BackupRun(val file: StoredBackup, val counts: ArchiveCounts, val pruned: Int)

/** Not the restore path: AppContainer owns the alarm/actuator policies a restore re-hydrates. */
class BackupManager(
    private val appContext: Context,
    private val repository: PolyphemusRepository,
    private val settings: SettingsStore,
    private val dispatchers: PolyphemusDispatchers,
    private val appVersion: String,
    val keys: BackupKeyStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /** Null when no folder granted; rebuilt per call, a grant can be revoked between runs. */
    suspend fun destination(): BackupDestination? {
        val uri = settings.currentBackupFolder() ?: return null
        // The URI-derived label is the fallback for a grant made before the label was stored.
        val label = settings.currentBackupFolderLabel()
            ?: uri.toDisplayLabel(appContext.localized().getString(R.string.app_backup_chosen_folder))
        return SafFolderDestination(appContext, Uri.parse(uri), label)
    }

    suspend fun runBackup(): BackupRun = withContext(dispatchers.io) {
        val dest = destination() ?: throw BackupDestinationException(R.string.app_backup_no_folder)
        val now = clock()
        try {
            val key = sealingKey()
            val configJson = settings.exportJson()
            var written = ArchiveCounts()
            val file = dest.write(SafFolderDestination.fileName(stampFor(now))) { out ->
                written = sealed(out, key) { repository.writeArchive(it, configJson, appVersion, now) }
            }
            val counts = written
            // Only after a successful write: pruning first spends the oldest backup for nothing.
            val pruned = prune(dest)
            settings.recordBackupOk(now, file.sizeBytes, counts.total)
            settings.clearBackupError()
            BackupRun(file, counts, pruned)
        } catch (t: Throwable) {
            // Stored resolved: the panel shows it later, outside any coroutine holding the cause.
            settings.recordBackupError(now, t.detail(appContext))
            throw t
        }
    }

    /** Failure is logged, swallowed: backup succeeded, failing the run retries and duplicates. */
    private suspend fun prune(dest: BackupDestination): Int {
        val keep = settings.currentBackupKeep()
        return runCatching {
            val stale = dest.list().drop(keep)
            var removed = 0
            for (f in stale) {
                if (runCatching { dest.delete(f.id) }.isSuccess) removed++
            }
            removed
        }.getOrElse {
            Timber.tag(TAG).w(it, "retention sweep failed")
            0
        }
    }

    suspend fun list(): List<StoredBackup> = withContext(dispatchers.io) {
        destination()?.list() ?: emptyList()
    }

    suspend fun delete(id: String) = withContext(dispatchers.io) {
        (destination() ?: throw BackupDestinationException(R.string.app_backup_no_folder)).delete(id)
    }

    suspend fun open(id: String): InputStream = withContext(dispatchers.io) {
        (destination() ?: throw BackupDestinationException(R.string.app_backup_no_folder)).open(id)
    }

    /** [out] is closed by the caller. */
    suspend fun exportTo(out: OutputStream): ArchiveCounts = withContext(dispatchers.io) {
        val key = sealingKey()
        sealed(out, key) { repository.writeArchive(it, settings.exportJson(), appVersion, clock()) }
    }

    /** Null = plaintext. A passphrase whose key no longer unwraps fails the backup instead. */
    private suspend fun sealingKey(): BackupKey? {
        if (!settings.currentBackupEncrypted()) return null
        return keys.current() ?: throw BackupDestinationException(R.string.app_backup_key_lost)
    }

    private suspend fun <T> sealed(out: OutputStream, key: BackupKey?, body: suspend (OutputStream) -> T): T {
        if (key == null) return body(out)
        val enc = EncryptedArchive.encrypting(out, key)
        return body(enc).also { enc.finish() }
    }

    suspend fun isEncrypted(open: suspend () -> InputStream): Boolean = withContext(dispatchers.io) {
        open().use { input ->
            val head = ByteArray(EncryptedArchive.MAGIC_LEN)
            var n = 0
            while (n < head.size) {
                val r = input.read(head, n, head.size - n)
                if (r < 0) break
                n += r
            }
            EncryptedArchive.isEncrypted(head)
        }
    }

    /** Authenticates the whole file into cacheDir before any is applied; the caller deletes it. */
    suspend fun decryptToTemp(open: suspend () -> InputStream, passphrase: String): File =
        withContext(dispatchers.io) {
            val tmp = File.createTempFile("restore-", ".tmp", appContext.cacheDir)
            try {
                open().use { input ->
                    tmp.outputStream().buffered().use { out ->
                        EncryptedArchive.decrypt(input, out) { h -> keys.keyFor(passphrase, h) }
                    }
                }
                tmp
            } catch (t: Throwable) {
                tmp.delete()
                throw when (t) {
                    is WrongPassphraseException -> BackupDestinationException(R.string.app_backup_wrong_passphrase)
                    is TamperedBackupException -> BackupDestinationException(R.string.app_backup_tampered)
                    is UnsupportedBackupException -> BackupDestinationException(R.string.app_backup_unsupported)
                    else -> t
                }
            }
        }

    /** Derives on io: 64 MiB of Argon2id is far too slow for main. */
    suspend fun setPassphrase(passphrase: String) = withContext(dispatchers.io) {
        keys.set(passphrase)
        settings.setBackupEncrypted(true)
    }

    suspend fun removePassphrase() = withContext(dispatchers.io) {
        settings.setBackupEncrypted(false)
        keys.clear()
    }

    companion object {
        private const val TAG = "Backup"

        /** Local time, not UTC, and lexically sortable so the file list orders itself. */
        private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")

        fun stampFor(ms: Long): String =
            STAMP.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    }
}

/** Panel label only; nothing keys on it. */
private fun String.toDisplayLabel(fallback: String): String {
    val decoded = Uri.decode(this)
    return decoded.substringAfterLast('/').substringAfterLast(':').ifBlank { fallback }
}
