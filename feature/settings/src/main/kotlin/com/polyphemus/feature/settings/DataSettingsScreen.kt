package com.polyphemus.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.rememberPolyphemusHaptics

@Composable
fun DataSettingsScreen(
    resetting: Boolean,
    onOpenBackup: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenReport: () -> Unit,
    onReset: () -> Unit,
) {
    val haptics = rememberPolyphemusHaptics()
    SettingsScaffold(SettingsScreenKey.DATA) {
        SettingsSectionHeader(dataBackup.section)
        SettingsAnchor(dataBackup, modifier = Modifier) {
            Button(
                onClick = { haptics.perform(HapticEvent.Tap); onOpenBackup() },
            ) { Text(stringResource(dataBackup.label)) }
        }
        SettingsNote(R.string.settings_data_note_backup_first)
        SettingsAnchor(dataExport, modifier = Modifier) {
            OutlinedButton(
                onClick = { haptics.perform(HapticEvent.Tap); onOpenExport() },
            ) { Text(stringResource(dataExport.label)) }
        }
        SettingsAnchor(dataReport, modifier = Modifier) {
            OutlinedButton(
                onClick = { haptics.perform(HapticEvent.Tap); onOpenReport() },
            ) { Text(stringResource(dataReport.label)) }
        }

        SettingsSectionHeader(dataReset.section)
        // The confirm flow's state is local, so a search hit always lands here disarmed.
        SettingsAnchor(dataReset) {
            ResetSection(resetting = resetting, onReset = onReset)
        }
    }
}

@Composable
private fun ResetSection(resetting: Boolean, onReset: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    val haptics = rememberPolyphemusHaptics()

    SettingsNote(R.string.settings_data_note_erases)

    if (!confirming) {
        OutlinedButton(
            onClick = { haptics.perform(HapticEvent.Warn); typed = ""; confirming = true },
            enabled = !resetting,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text(stringResource(dataReset.label)) }
        return
    }

    DangerBanner(stringResource(R.string.settings_data_erase_banner))
    OutlinedTextField(
        value = typed,
        onValueChange = { typed = it },
        singleLine = true,
        enabled = !resetting,
        label = { Text(stringResource(R.string.settings_data_type_to_confirm, CONFIRM_WORD)) },
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = { haptics.perform(HapticEvent.Reject); confirming = false; typed = "" },
            enabled = !resetting,
        ) { Text(stringResource(R.string.settings_data_cancel)) }
        Button(
            onClick = { haptics.perform(HapticEvent.Commit); onReset() },
            enabled = !resetting && typed.trim() == CONFIRM_WORD,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ),
        ) { Text(stringResource(R.string.settings_data_erase_everything)) }
    }
    if (resetting) {
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(Modifier.padding(2.dp))
            Text(stringResource(R.string.settings_data_erasing), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** A typed code word, not prose: it stays ERASE in every language. */
private const val CONFIRM_WORD = "ERASE"

private val dataBackup = SettingsKnob(
    id = "data.backup",
    screen = SettingsScreenKey.DATA,
    section = R.string.settings_data_sec_backup,
    label = R.string.settings_data_backup_label,
    subtitle = R.string.settings_data_backup_sub,
    synonyms = listOf("backup", "restore", "archive", "save", "copy"),
)

private val backupExport = SettingsKnob(
    id = "backup.export",
    screen = SettingsScreenKey.BACKUP,
    section = R.string.settings_backup_sec_manual,
    label = R.string.settings_backup_export_label,
    subtitle = R.string.settings_backup_export_sub,
    synonyms = listOf(
        "export", "backup", "save", "file", "copy", "transfer", "dump", "download", "archive", "share",
    ),
)

private val backupImport = SettingsKnob(
    id = "backup.import",
    screen = SettingsScreenKey.BACKUP,
    section = R.string.settings_backup_sec_manual,
    label = R.string.settings_backup_import_label,
    subtitle = R.string.settings_backup_import_sub,
    synonyms = listOf("import", "restore", "load", "file", "recover", "migrate", "transfer", "merge"),
)

private val backupAuto = SettingsKnob(
    id = "backup.auto",
    screen = SettingsScreenKey.BACKUP,
    section = R.string.settings_backup_sec_auto,
    label = R.string.settings_backup_auto_label,
    subtitle = R.string.settings_backup_auto_sub,
    synonyms = listOf(
        "automatic", "auto", "schedule", "daily", "weekly", "periodic", "folder", "retention", "keep",
    ),
)

private val dataReset = SettingsKnob(
    id = "data.reset",
    screen = SettingsScreenKey.DATA,
    section = R.string.settings_data_sec_danger,
    label = R.string.settings_data_reset_label,
    subtitle = R.string.settings_data_reset_sub,
    synonyms = listOf(
        "reset", "erase", "wipe", "delete", "clear", "factory reset", "start over", "nuke",
        "remove everything", "danger", "destroy", "first run",
    ),
)

private val dataExport = SettingsKnob(
    id = "data.export",
    screen = SettingsScreenKey.DATA,
    section = R.string.settings_data_sec_backup,
    label = R.string.settings_data_export_label,
    subtitle = R.string.settings_data_export_sub,
    synonyms = listOf("csv", "json", "spreadsheet", "export", "download", "share", "data", "table", "excel"),
)

private val dataReport = SettingsKnob(
    id = "data.report",
    screen = SettingsScreenKey.DATA,
    section = R.string.settings_data_sec_backup,
    label = R.string.settings_data_report_label,
    subtitle = R.string.settings_data_report_sub,
    synonyms = listOf("pdf", "report", "doctor", "clinician", "summary", "print", "health report"),
)

internal val settingsDataKnobs = listOf(dataBackup, dataExport, dataReport, dataReset)

/** Declared here, not in `:feature:backup`: the index is this module's. */
private val backupPassphrase = SettingsKnob(
    id = "backup.passphrase",
    screen = SettingsScreenKey.BACKUP,
    section = R.string.settings_backup_sec_encryption,
    label = R.string.settings_backup_passphrase_label,
    subtitle = R.string.settings_backup_passphrase_sub,
    synonyms = listOf(
        "passphrase", "password", "encrypt", "encryption", "encrypted", "aes", "argon2", "secret",
        "protect", "privacy",
    ),
)

internal val settingsBackupKnobs = listOf(backupExport, backupImport, backupAuto, backupPassphrase)
