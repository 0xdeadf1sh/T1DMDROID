package com.polyphemus.feature.backup

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.fadingEdges
import com.polyphemus.core.design.panelCardColors
import com.polyphemus.core.design.rememberPolyphemusHaptics

class BackupEntry(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val modifiedAtMs: Long,
)

/** Assembled in `:app`; this module sees no repository, no SAF, no WorkManager. */
class BackupPanelState(
    val folderLabel: String? = null,
    val cadenceHours: Int = 0,
    val cadenceStops: List<Int> = emptyList(),
    val keep: Int = 7,
    val keepStops: List<Int> = emptyList(),
    val lastOkAtMs: Long? = null,
    val lastOkBytes: Long = 0,
    val lastOkRows: Int = 0,
    val lastErrorAtMs: Long? = null,
    val lastError: String? = null,
    val backups: List<BackupEntry> = emptyList(),
    /** A passphrase is set: every backup written, manual or automatic, is sealed. */
    val encrypted: Boolean = false,
    val askRestorePassphrase: Boolean = false,
    /** Non-null while an operation runs; disables every action. */
    val busy: String? = null,
    /** The outcome of the last thing the user asked for. */
    val status: String? = null,
    val nowMs: Long = 0L,
)

/** A restore merges and never overwrites, so only deleting an archive is behind a dialog. */
@Composable
fun BackupScreen(
    state: BackupPanelState,
    onPickFolder: () -> Unit = {},
    onSetCadence: (Int) -> Unit = {},
    onSetKeep: (Int) -> Unit = {},
    onBackupNow: () -> Unit = {},
    onExport: () -> Unit = {},
    onImport: () -> Unit = {},
    onRestore: (BackupEntry) -> Unit = {},
    onDelete: (BackupEntry) -> Unit = {},
    onSetPassphrase: (String) -> Unit = {},
    onRemovePassphrase: () -> Unit = {},
    onRestorePassphrase: (String) -> Unit = {},
    onCancelRestorePassphrase: () -> Unit = {},
) {
    val haptics = rememberPolyphemusHaptics()
    var pendingDelete by remember { mutableStateOf<BackupEntry?>(null) }
    var editingPassphrase by remember { mutableStateOf(false) }
    val enabled = state.busy == null
    val res = LocalContext.current.resources
    val sectionAutomatic = stringResource(R.string.backup_section_automatic)
    val sectionManual = stringResource(R.string.backup_section_manual)
    val restoreNote = stringResource(R.string.backup_restore_note)
    val inFolder = stringResource(R.string.backup_in_folder, state.folderLabel ?: stringResource(R.string.backup_folder))

    val listState = rememberLazyListState()
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp).fadingEdges(listState),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 16.dp),
    ) {
        item { SectionHeader(sectionAutomatic) }

        item {
            Card(colors = panelCardColors(), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            state.folderLabel ?: stringResource(R.string.backup_no_folder),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        OutlinedButton(
                            onClick = { haptics.perform(HapticEvent.Tap); onPickFolder() },
                            enabled = enabled,
                        ) {
                            Text(
                                stringResource(
                                    if (state.folderLabel == null) R.string.backup_choose else R.string.backup_change,
                                ),
                            )
                        }
                    }
                    Note(stringResource(R.string.backup_folder_note))

                    ChipRow(
                        label = stringResource(R.string.backup_every),
                        options = state.cadenceStops,
                        selected = state.cadenceHours,
                        enabled = enabled && state.folderLabel != null,
                        render = { cadenceLabel(res, it) },
                        onSelect = { haptics.perform(HapticEvent.Tap); onSetCadence(it) },
                    )
                    ChipRow(
                        label = stringResource(R.string.backup_keep),
                        options = state.keepStops,
                        selected = state.keep,
                        enabled = enabled && state.folderLabel != null,
                        render = { it.toString() },
                        onSelect = { haptics.perform(HapticEvent.Tap); onSetKeep(it) },
                    )

                    Button(
                        onClick = { haptics.perform(HapticEvent.Commit); onBackupNow() },
                        enabled = enabled && state.folderLabel != null,
                    ) { Text(stringResource(R.string.backup_now)) }

                    if (state.lastOkAtMs != null) {
                        Note(
                            stringResource(
                                R.string.backup_last_ok,
                                relativeAge(res, state.nowMs, state.lastOkAtMs),
                                formatBytes(state.lastOkBytes),
                                formatRows(state.lastOkRows),
                            ),
                        )
                    }
                    // Alongside the last success, not instead of it.
                    if (state.lastError != null && state.lastErrorAtMs != null) {
                        Text(
                            stringResource(
                                R.string.backup_failed,
                                relativeAge(res, state.nowMs, state.lastErrorAtMs),
                                state.lastError,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }

        item { SectionHeader(stringResource(R.string.backup_section_encryption)) }

        item {
            Card(colors = panelCardColors(), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        stringResource(if (state.encrypted) R.string.backup_encryption_on else R.string.backup_encryption_off),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(
                            onClick = { haptics.perform(HapticEvent.Tap); editingPassphrase = true },
                            enabled = enabled,
                        ) {
                            Text(
                                stringResource(
                                    if (state.encrypted) R.string.backup_change_passphrase else R.string.backup_set_passphrase,
                                ),
                            )
                        }
                        if (state.encrypted) {
                            OutlinedButton(
                                onClick = { haptics.perform(HapticEvent.Tap); onRemovePassphrase() },
                                enabled = enabled,
                            ) { Text(stringResource(R.string.backup_remove_passphrase)) }
                        }
                    }
                    Note(stringResource(R.string.backup_encryption_note))
                }
            }
        }

        item { SectionHeader(sectionManual) }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { haptics.perform(HapticEvent.Tap); onExport() },
                    enabled = enabled,
                ) { Text(stringResource(R.string.backup_export)) }
                OutlinedButton(
                    onClick = { haptics.perform(HapticEvent.Tap); onImport() },
                    enabled = enabled,
                ) { Text(stringResource(R.string.backup_import)) }
            }
        }

        item { Note(restoreNote) }

        if (state.busy != null) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.padding(2.dp))
                    Text(state.busy, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        if (state.status != null) {
            item {
                Text(
                    state.status,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        if (state.backups.isNotEmpty()) {
            item { SectionHeader(inFolder) }
            items(state.backups, key = { it.id }) { entry ->
                BackupRow(
                    entry = entry,
                    nowMs = state.nowMs,
                    enabled = enabled,
                    onRestore = { haptics.perform(HapticEvent.Commit); onRestore(entry) },
                    onDelete = { haptics.perform(HapticEvent.Warn); pendingDelete = entry },
                )
            }
        }
    }

    pendingDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.backup_delete_title)) },
            text = { Text(entry.name) },
            confirmButton = {
                TextButton(onClick = {
                    haptics.perform(HapticEvent.Commit)
                    onDelete(entry)
                    pendingDelete = null
                }) { Text(stringResource(R.string.backup_delete)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    haptics.perform(HapticEvent.Reject)
                    pendingDelete = null
                }) { Text(stringResource(R.string.backup_cancel)) }
            },
        )
    }

    if (editingPassphrase) {
        PassphraseDialog(
            title = stringResource(
                if (state.encrypted) R.string.backup_change_passphrase else R.string.backup_set_passphrase,
            ),
            confirm = stringResource(R.string.backup_save),
            repeat = true,
            onConfirm = { haptics.perform(HapticEvent.Commit); editingPassphrase = false; onSetPassphrase(it) },
            onDismiss = { haptics.perform(HapticEvent.Reject); editingPassphrase = false },
        )
    }

    if (state.askRestorePassphrase) {
        PassphraseDialog(
            title = stringResource(R.string.backup_passphrase),
            confirm = stringResource(R.string.backup_restore),
            repeat = false,
            onConfirm = { haptics.perform(HapticEvent.Commit); onRestorePassphrase(it) },
            onDismiss = { haptics.perform(HapticEvent.Reject); onCancelRestorePassphrase() },
        )
    }
}

/** With [repeat], confirm stays disabled until both fields match. */
@Composable
private fun PassphraseDialog(
    title: String,
    confirm: String,
    repeat: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val mismatch = repeat && second.isNotEmpty() && second != first
    val ok = first.isNotEmpty() && (!repeat || second == first)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = first,
                    onValueChange = { first = it },
                    label = { Text(stringResource(R.string.backup_passphrase)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                )
                if (repeat) {
                    OutlinedTextField(
                        value = second,
                        onValueChange = { second = it },
                        label = { Text(stringResource(R.string.backup_passphrase_repeat)) },
                        singleLine = true,
                        isError = mismatch,
                        supportingText = if (mismatch) {
                            { Text(stringResource(R.string.backup_passphrase_mismatch)) }
                        } else {
                            null
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(first) }, enabled = ok) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.backup_cancel)) } },
    )
}

@Composable
private fun BackupRow(
    entry: BackupEntry,
    nowMs: Long,
    enabled: Boolean,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(colors = panelCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                entry.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${relativeAge(LocalContext.current.resources, nowMs, entry.modifiedAtMs)} | ${formatBytes(entry.sizeBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onRestore, enabled = enabled) { Text(stringResource(R.string.backup_restore)) }
                OutlinedButton(
                    onClick = onDelete,
                    enabled = enabled,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) { Text(stringResource(R.string.backup_delete)) }
            }
        }
    }
}

@Composable
private fun ChipRow(
    label: String,
    options: List<Int>,
    selected: Int,
    enabled: Boolean,
    render: (Int) -> String,
    onSelect: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in options) {
                FilterChip(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    enabled = enabled,
                    label = { Text(render(option)) },
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

internal fun cadenceLabel(res: Resources, hours: Int): String = when (hours) {
    0 -> res.getString(R.string.backup_cadence_off)
    24 -> res.getString(R.string.backup_cadence_day)
    24 * 7 -> res.getString(R.string.backup_cadence_week)
    else -> res.getString(R.string.backup_cadence_hours, hours)
}

internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1_048_576L -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1024L -> "${bytes / 1024} kB"
    else -> "$bytes B"
}

internal fun formatRows(rows: Int): String =
    if (rows >= 10_000) "${rows / 1000}k" else rows.toString()

/** A future timestamp — a skewed provider clock — reads as "just now", not a negative age. */
internal fun relativeAge(res: Resources, nowMs: Long, thenMs: Long): String {
    val delta = (nowMs - thenMs).coerceAtLeast(0L)
    val minutes = delta / 60_000L
    return when {
        minutes < 1 -> res.getString(R.string.backup_age_just_now)
        minutes < 60 -> res.getString(R.string.backup_age_minutes, minutes)
        minutes < 60 * 24 -> res.getString(R.string.backup_age_hours, minutes / 60)
        minutes < 60 * 24 * 14 -> res.getString(R.string.backup_age_days, minutes / (60 * 24))
        else -> res.getString(R.string.backup_age_weeks, minutes / (60 * 24 * 7))
    }
}
