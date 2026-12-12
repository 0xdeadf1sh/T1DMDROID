package com.polyphemus.app.backup

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.polyphemus.app.R
import com.polyphemus.app.detailText
import com.polyphemus.app.di.AppContainer
import com.polyphemus.app.refuse
import com.polyphemus.app.settings.SettingsStore
import com.polyphemus.core.design.text
import com.polyphemus.core.i18n.localized
import com.polyphemus.core.i18n.resolve
import com.polyphemus.core.model.UiText
import com.polyphemus.data.backup.ArchiveCounts
import com.polyphemus.feature.backup.BackupEntry
import com.polyphemus.feature.backup.BackupPanelState
import com.polyphemus.feature.backup.BackupScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A status line; [restored] raises it app-wide, since a restore lands rows behind every panel. */
private class StatusLine(val text: UiText, val restored: Boolean = false)

private fun line(id: Int, vararg args: Any) = StatusLine(UiText.res(id, *args))

/** Runs on [AppContainer.appScope]: the route's scope dies on navigate-away, mid-archive. */
@Composable
fun BackupRoute(container: AppContainer, onNotice: (String) -> Unit) {
    val ctx = LocalContext.current
    val ui = rememberCoroutineScope()
    val settings = container.settingsStore

    val folderUri by settings.backupFolderUri.collectAsState(null)
    val folderLabel by settings.backupFolderLabel.collectAsState(null)
    val cadence by settings.backupCadenceHours.collectAsState(SettingsStore.DEFAULT_BACKUP_CADENCE_H)
    val keep by settings.backupKeep.collectAsState(SettingsStore.DEFAULT_BACKUP_KEEP)
    val lastOk by settings.backupLastOk.collectAsState(null)
    val lastError by settings.backupLastError.collectAsState(null)
    val encrypted by settings.backupEncrypted.collectAsState(false)

    var busy by remember { mutableStateOf<UiText?>(null) }
    var status by remember { mutableStateOf<StatusLine?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    // An encrypted file found on restore, held while its passphrase is asked for.
    var sealedFile by remember { mutableStateOf<(suspend () -> java.io.InputStream)?>(null) }

    fun startRestore(busyText: UiText, open: suspend () -> java.io.InputStream) {
        busy = busyText
        container.appScope.launch {
            val sealed = runCatching { container.backupManager.isEncrypted(open) }
            status = when {
                sealed.isFailure -> line(R.string.app_backup_restore_failed, sealed.exceptionOrNull()!!.detailText())
                sealed.getOrThrow() -> { sealedFile = open; null }
                else -> restore(container, open)
            }
            busy = null
        }
    }

    val backups by produceState(initialValue = emptyList<BackupEntry>(), folderUri, refresh) {
        value = if (folderUri == null) {
            emptyList()
        } else {
            runCatching { container.backupManager.list() }.getOrDefault(emptyList())
                .map { BackupEntry(it.id, it.name, it.sizeBytes, it.modifiedAtMs) }
        }
    }

    // Ages here are read in minutes and hours, so a one-minute tick is as fine as the display gets.
    val nowMs by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(60_000L)
        }
    }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        ui.launch {
            status = withContext(container.dispatchers.io) {
                runCatching {
                    // Without this the grant dies with the process.
                    ctx.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                    val label = SafFolderDestination.displayName(ctx, uri)
                        ?: ctx.localized().getString(R.string.app_backup_chosen_folder)
                    settings.setBackupFolder(uri.toString(), label)
                    line(R.string.app_backup_folder_set, label)
                }.getOrElse { line(R.string.app_backup_folder_failed, it.detailText()) }
            }
            refresh++
        }
    }

    val exportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(SafFolderDestination.MIME),
    ) { uri ->
        if (uri == null) { status = line(R.string.app_export_cancelled); return@rememberLauncherForActivityResult }
        busy = UiText.res(R.string.app_backup_writing)
        container.appScope.launch {
            val result = runCatching {
                var counts = ArchiveCounts()
                ctx.contentResolver.openOutputStream(uri)?.use { counts = container.backupManager.exportTo(it) }
                    ?: refuse(R.string.app_backup_could_not_open)
                StatusLine(UiText.plural(R.plurals.app_backup_exported_rows, counts.total))
            }.getOrElse { line(R.string.app_export_failed, it.detailText()) }
            status = result
            busy = null
        }
    }

    val importPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) { status = line(R.string.app_backup_import_cancelled); return@rememberLauncherForActivityResult }
        startRestore(UiText.res(R.string.app_backup_restoring)) {
            ctx.contentResolver.openInputStream(uri) ?: refuse(R.string.app_backup_could_not_open)
        }
    }

    BackupScreen(
        state = BackupPanelState(
            folderLabel = folderLabel.takeIf { folderUri != null },
            cadenceHours = cadence,
            cadenceStops = SettingsStore.BACKUP_CADENCE_STOPS,
            keep = keep,
            keepStops = SettingsStore.BACKUP_KEEP_STOPS,
            lastOkAtMs = lastOk?.atMs,
            lastOkBytes = lastOk?.bytes ?: 0L,
            lastOkRows = lastOk?.rows ?: 0,
            lastErrorAtMs = lastError?.atMs,
            lastError = lastError?.message,
            backups = backups,
            encrypted = encrypted,
            askRestorePassphrase = sealedFile != null,
            busy = busy?.text(),
            status = status?.text?.text(),
            nowMs = nowMs,
        ),
        onPickFolder = { status = null; folderPicker.launch(null) },
        onSetCadence = { hours ->
            ui.launch {
                settings.setBackupCadenceHours(hours)
                // Re-read rather than trusting `hours`: the setter snaps to a declared stop.
                AutoBackupWorker.sync(ctx, settings.currentBackupCadenceHours())
            }
        },
        onSetKeep = { n -> ui.launch { settings.setBackupKeep(n) } },
        onBackupNow = {
            busy = UiText.res(R.string.app_backup_backing_up)
            container.appScope.launch {
                status = runCatching {
                    val run = container.backupManager.runBackup()
                    val parts = mutableListOf(UiText.plural(R.plurals.app_backup_backed_up_rows, run.counts.total))
                    if (run.pruned > 0) parts += UiText.res(R.string.app_backup_older_removed, run.pruned)
                    StatusLine(UiText.Join(parts, " | "))
                }.getOrElse { line(R.string.app_backup_failed, it.detailText()) }
                busy = null
                refresh++
            }
        },
        onExport = {
            status = null
            exportPicker.launch(SafFolderDestination.fileName(BackupManager.stampFor(System.currentTimeMillis())))
        },
        onImport = { status = null; importPicker.launch(arrayOf("*/*")) },
        onRestore = { entry ->
            status = null
            startRestore(UiText.res(R.string.app_backup_restoring_named, entry.name)) {
                container.backupManager.open(entry.id)
            }
        },
        onRestorePassphrase = { passphrase ->
            val open = sealedFile
            sealedFile = null
            if (open != null) {
                busy = UiText.res(R.string.app_backup_restoring)
                container.appScope.launch {
                    status = restoreSealed(container, open, passphrase)
                    busy = null
                }
            }
        },
        onCancelRestorePassphrase = {
            sealedFile = null
            status = line(R.string.app_backup_import_cancelled)
        },
        onSetPassphrase = { passphrase ->
            status = null
            busy = UiText.res(R.string.app_backup_deriving)
            container.appScope.launch {
                status = runCatching {
                    container.backupManager.setPassphrase(passphrase)
                    line(R.string.app_backup_passphrase_set)
                }.getOrElse { line(R.string.app_backup_passphrase_failed, it.detailText()) }
                busy = null
            }
        },
        onRemovePassphrase = {
            container.appScope.launch {
                status = runCatching {
                    container.backupManager.removePassphrase()
                    line(R.string.app_backup_passphrase_removed)
                }.getOrElse { line(R.string.app_backup_passphrase_failed, it.detailText()) }
            }
        },
        onDelete = { entry ->
            container.appScope.launch {
                status = runCatching {
                    container.backupManager.delete(entry.id)
                    line(R.string.app_backup_deleted, entry.name)
                }.getOrElse { line(R.string.app_backup_delete_failed, it.detailText()) }
                refresh++
            }
        },
    )

    LaunchedEffect(status) {
        val s = status
        if (s != null && s.restored) onNotice(s.text.resolve(ctx))
    }
}

/** The temp file goes on every path, failure included. */
private suspend fun restoreSealed(
    container: AppContainer,
    open: suspend () -> java.io.InputStream,
    passphrase: String,
): StatusLine {
    val plain = runCatching { container.backupManager.decryptToTemp(open, passphrase) }
        .getOrElse { return line(R.string.app_backup_restore_failed, it.detailText()) }
    return try {
        restore(container) { plain.inputStream() }
    } finally {
        plain.delete()
    }
}

private suspend fun restore(container: AppContainer, open: suspend () -> java.io.InputStream): StatusLine =
    runCatching {
        val r = container.restoreArchive(open)
        val parts = mutableListOf(UiText.plural(R.plurals.app_backup_restored_rows, r.archive.applied.total))
        if (r.archive.duplicates > 0) parts += UiText.res(R.string.app_backup_already_held, r.archive.duplicates)
        if (r.archive.skipped > 0) parts += UiText.res(R.string.app_backup_unreadable, r.archive.skipped)
        if (r.settingsKeys > 0) parts += UiText.plural(R.plurals.app_backup_settings_count, r.settingsKeys)
        if (r.settingsError != null) parts += UiText.res(R.string.app_backup_settings_skipped)
        var text: UiText = UiText.Join(parts, " | ")
        if (r.archive.truncated) text = UiText.Join(listOf(text, UiText.res(R.string.app_backup_truncated)), " - ")
        StatusLine(text, restored = true)
    }.getOrElse { line(R.string.app_backup_restore_failed, it.detailText()) }
