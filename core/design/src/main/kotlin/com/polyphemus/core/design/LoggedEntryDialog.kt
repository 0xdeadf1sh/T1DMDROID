package com.polyphemus.core.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.annotation.StringRes
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.polyphemus.core.model.CurveKind
import com.polyphemus.core.model.UiText
import com.polyphemus.core.model.InsulinChoice
import com.polyphemus.core.model.InsulinKind
import com.polyphemus.core.model.ExerciseKind
import com.polyphemus.core.model.LoggedEntry
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Missing value reads [NOT_RECORDED], never default; `detail` is labelled a note, not insulin. */

private val NOT_RECORDED = UiText.res(R.string.design_not_recorded)

private val TS_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d | HH:mm")

fun logAmountLabel(entry: LoggedEntry): UiText {
    val n = fmtNum(entry.amount)
    return when (entry.kind) {
        CurveKind.CARB -> UiText.res(R.string.design_log_carbs, n)
        CurveKind.INSULIN -> when (entry.insulin) {
            InsulinKind.BOLUS -> UiText.res(R.string.design_log_insulin_bolus, n)
            InsulinKind.BASAL -> UiText.res(R.string.design_log_insulin_basal, n)
            null -> UiText.raw("$n U")
        }
        // Minutes, not grams via §5's disposal scale; kind rides here for replay.
        CurveKind.EXERCISE -> {
            val detail = entry.detail ?: return UiText.res(R.string.design_log_exercise, n)
            when (ExerciseKind.entries.firstOrNull { exerciseKindLabel(it) == detail }) {
                ExerciseKind.WALK -> UiText.res(R.string.design_log_exercise_walk, n)
                ExerciseKind.RUN -> UiText.res(R.string.design_log_exercise_run, n)
                ExerciseKind.OTHER -> UiText.res(R.string.design_log_exercise_other, n)
                null -> UiText.res(R.string.design_log_exercise_detail, n, detail.lowercase())
            }
        }
    }
}

/** Stable English, carried in [LoggedEntry.detail]; display goes through [exerciseKindRes]. */
fun exerciseKindLabel(kind: ExerciseKind): String = when (kind) {
    ExerciseKind.WALK -> "Walk"
    ExerciseKind.RUN -> "Run"
    ExerciseKind.OTHER -> "Other"
}

@StringRes
fun exerciseKindRes(kind: ExerciseKind): Int = when (kind) {
    ExerciseKind.WALK -> R.string.design_exercise_walk
    ExerciseKind.RUN -> R.string.design_exercise_run
    ExerciseKind.OTHER -> R.string.design_exercise_other
}

/** Unknown names read [ExerciseKind.OTHER]; `kind` is raw TEXT, a later bout still labels. */
fun exerciseKindLabel(kind: String): String =
    exerciseKindLabel(runCatching { ExerciseKind.valueOf(kind) }.getOrNull() ?: ExerciseKind.OTHER)

@StringRes
fun exerciseKindRes(kind: String): Int =
    exerciseKindRes(runCatching { ExerciseKind.valueOf(kind) }.getOrNull() ?: ExerciseKind.OTHER)

/** In the offset the row was WRITTEN at, not the reader's current one. */
fun logTimeLabel(tsMs: Long, tzOffsetMin: Int): String =
    Instant.ofEpochMilli(tsMs).atOffset(ZoneOffset.ofTotalSeconds(tzOffsetMin * 60)).format(TS_FMT)

/** Whole: an index is entered as an integer, and a stored fraction is a slider artefact. */
internal fun fmtGi(gi: Double): String = Math.round(gi).toString()

fun logDetailLabel(entry: LoggedEntry): UiText? = when (entry.kind) {
    CurveKind.CARB ->
        listOfNotNull(entry.gi?.let { UiText.res(R.string.design_log_gi, fmtGi(it)) }, logNote(entry)?.let(UiText::raw))
            .takeIf { it.isNotEmpty() }?.let { UiText.Join(it, " | ") }
    CurveKind.INSULIN -> logNote(entry)?.let(UiText::raw)
    // Already in the headline; repeating it under would read as a second fact.
    CurveKind.EXERCISE -> null
}

private fun logNote(entry: LoggedEntry): String? = entry.detail?.takeIf { it.isNotBlank() }

/** Amount excluded, it's the block's headline; meal index shows even absent, note just omitted. */
internal fun logEntryFields(entry: LoggedEntry): List<Pair<UiText, UiText>> = buildList {
    if (entry.kind == CurveKind.CARB) {
        add(UiText.res(R.string.design_field_gi) to (entry.gi?.let { UiText.raw(fmtGi(it)) } ?: NOT_RECORDED))
    }
    if (entry.kind != CurveKind.EXERCISE) {
        logNote(entry)?.let { add(UiText.res(R.string.design_field_note) to UiText.raw(it)) }
    }
    add(UiText.res(R.string.design_field_time) to UiText.raw(logTimeLabel(entry.tsMs, entry.tzOffsetMin)))
    // Only when true: an unedited row has nothing to disclose.
    if (entry.edited) {
        val at = logTimeLabel(entry.mutatedAtMs!!, entry.tzOffsetMin)
        add(UiText.res(R.string.design_field_edited) to UiText.raw(at))
    }
}

internal fun logEntriesTitle(entries: List<LoggedEntry>): UiText =
    if (entries.size == 1) logAmountLabel(entries.single())
    else UiText.plural(R.plurals.design_logs_count, entries.size)

/** Null [onEdit]/[onDelete] omits it; [entries] stale from tap; lazy as M3 `text` won't scroll. */
@Composable
fun LoggedEntryDialog(
    entries: List<LoggedEntry>,
    insulins: List<InsulinChoice> = emptyList(),
    onEdit: ((LoggedEntry, LogEdit) -> Unit)? = null,
    onDelete: ((LoggedEntry) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    if (entries.isEmpty()) return
    val haptics = LocalPolyphemusHaptics.current
    val many = entries.size > 1
    var editing by remember { mutableStateOf<LoggedEntry?>(null) }
    var deleting by remember { mutableStateOf<LoggedEntry?>(null) }

    editing?.let { entry ->
        EditLogDialog(
            entry = entry,
            insulins = insulins,
            onConfirm = { edit -> editing = null; onEdit?.invoke(entry, edit); onDismiss() },
            onDismiss = { editing = null },
        )
        return
    }
    deleting?.let { entry ->
        DeleteLogDialog(
            entry = entry,
            onConfirm = { deleting = null; onDelete?.invoke(entry); onDismiss() },
            onDismiss = { deleting = null },
        )
        return
    }

    AlertDialog(
        onDismissRequest = { haptics.perform(HapticEvent.Reject); onDismiss() },
        title = { Text(logEntriesTitle(entries).text()) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(entries.size, key = { entries[it].clientId }) { i ->
                    val entry = entries[i]
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        // With one row the headline is already the dialog's title.
                        if (many) {
                            Text(
                                logAmountLabel(entry).text(),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        logEntryFields(entry).forEach { (label, value) ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    label.text(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                )
                                Text(value.text(), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        if (onEdit != null || onDelete != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (onEdit != null) {
                                    TextButton(onClick = {
                                        haptics.perform(HapticEvent.Tap)
                                        editing = entry
                                    }) { Text(stringResource(R.string.design_edit)) }
                                }
                                if (onDelete != null) {
                                    TextButton(onClick = {
                                        haptics.perform(HapticEvent.Warn)
                                        deleting = entry
                                    }) { Text(stringResource(R.string.design_delete)) }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { haptics.perform(HapticEvent.Tap); onDismiss() }) { Text(stringResource(R.string.design_close)) }
        },
    )
}
