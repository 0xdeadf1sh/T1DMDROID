package com.polyphemus.feature.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.hapticClickable
import com.polyphemus.core.design.logTimeLabel
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.model.IntakeStatus
import com.polyphemus.core.model.Medication
import com.polyphemus.core.model.MedicationIntake
import com.polyphemus.core.model.MedicationPlan
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")

@Composable
private fun statusText(status: String): String =
    stringResource(if (status == IntakeStatus.TAKEN) R.string.meds_taken else R.string.meds_skipped)

/** Today's doses, then the list; [today] holds every answer since local midnight. */
@Composable
fun MedicationsScreen(
    meds: List<Medication>,
    today: List<MedicationIntake>,
    onMark: (Medication, Long?, String) -> Unit,
    onOpen: (Medication) -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
    onExport: (() -> Unit)? = null,
) {
    val zone = remember { ZoneId.systemDefault() }
    val now = rememberNowMs()
    val date = MedicationPlan.localOf(now, zone).toLocalDate()
    val rows = remember(meds, today, date) { doseRows(meds, today, date, zone) }
    val asNeeded = meds.filter { it.active && it.schedule.asNeeded }
    val cs = MaterialTheme.colorScheme
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (rows.isNotEmpty() || asNeeded.isNotEmpty()) item {
            Text(stringResource(R.string.meds_today), style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
        }
        items(rows, key = { "d_${it.med.id}_${it.slot.atMs}" }) { r -> DoseRowItem(r, onMark) }
        items(asNeeded, key = { "n_${it.id}" }) { m ->
            Row(Modifier.healthCard(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.name, style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
                    Text(
                        stringResource(R.string.meds_count_today, takenOn(m, today, date, zone)),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { onMark(m, null, IntakeStatus.TAKEN) }) { Text(stringResource(R.string.meds_take_now)) }
            }
        }
        item {
            Button(onClick = onAdd, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(stringResource(R.string.meds_add))
            }
        }
        if (onExport != null && meds.isNotEmpty()) item {
            TextButton(onClick = onExport) { Text(stringResource(R.string.health_export)) }
        }
        items(meds.filter { it.active }, key = { "m_${it.id}" }) { m -> MedicationRow(m, now, zone, onOpen) }
        val archived = meds.filter { !it.active }
        if (archived.isNotEmpty()) item {
            Text(
                stringResource(R.string.meds_archived),
                Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurfaceVariant,
            )
        }
        items(archived, key = { "a_${it.id}" }) { m -> MedicationRow(m, now, zone, onOpen) }
    }
}

@Composable
private fun DoseRowItem(r: DoseRow, onMark: (Medication, Long?, String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.healthCard(), verticalAlignment = Alignment.CenterVertically) {
        Text(r.slot.local.format(HHMM), Modifier.padding(end = 12.dp), style = MaterialTheme.typography.titleMedium)
        Column(Modifier.weight(1f)) {
            Text(r.med.name, style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
            r.med.dose?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant) }
        }
        val a = r.answer
        if (a != null) {
            Text(
                "${statusText(a.status)} ${logTimeLabel(a.atMs, a.tzOffsetMin)}",
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
        } else {
            TextButton(onClick = { onMark(r.med, r.slot.atMs, IntakeStatus.SKIPPED) }) { Text(stringResource(R.string.meds_skip)) }
            TextButton(onClick = { onMark(r.med, r.slot.atMs, IntakeStatus.TAKEN) }) { Text(stringResource(R.string.meds_taken)) }
        }
    }
}

@Composable
private fun MedicationRow(m: Medication, now: Long, zone: ZoneId, onOpen: (Medication) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val next = MedicationPlan.nextDue(m, now, zone)
    val sub = when {
        !m.active -> null
        m.schedule.asNeeded -> stringResource(R.string.meds_as_needed)
        next != null -> stringResource(R.string.meds_next, next.local.format(DAY_TIME))
        else -> null
    }
    Row(
        Modifier.hapticClickable(HapticEvent.NavSwitch) { onOpen(m) }.healthCard(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(m.name, style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
            val detail = listOfNotNull(m.dose, sub).joinToString(" | ")
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
    }
}

/** [initial] null adds; otherwise edits, and offers archive or unarchive. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MedicationEditScreen(
    initial: Medication?,
    onSave: (Medication) -> Unit,
    onSetActive: (Medication, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onDelete: (Medication) -> Unit = {},
) {
    var d by remember(initial?.id) { mutableStateOf(initial?.let(MedicationDraft::of) ?: MedicationDraft()) }
    var confirmDelete by remember { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    val haptics = rememberPolyphemusHaptics()
    val ready = d.toMedication(initial)
    Column(
        modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(d.name, { d = d.copy(name = it) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.meds_name)) }, singleLine = true)
        OutlinedTextField(d.dose, { d = d.copy(dose = it) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.meds_dose)) }, singleLine = true)
        OutlinedTextField(d.note, { d = d.copy(note = it) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.health_note)) }, singleLine = true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            d.timesMin.forEach { t ->
                InputChip(
                    selected = false,
                    onClick = { haptics.perform(HapticEvent.Tap); d = d.copy(timesMin = d.timesMin - t) },
                    label = { Text(minutesText(t)) },
                    trailingIcon = { Text("×") },
                )
            }
            AddTimeButton { t -> d = d.copy(timesMin = (d.timesMin + (t.hour * 60 + t.minute)).distinct().sorted()) }
        }
        if (d.timesMin.isEmpty()) {
            Text(stringResource(R.string.meds_as_needed), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                DayOfWeek.entries.forEach { day ->
                    val bit = 1 shl (day.value - 1)
                    FilterChip(
                        selected = d.weekdays and bit != 0,
                        onClick = { haptics.perform(HapticEvent.SegmentTick); d = d.copy(weekdays = d.weekdays xor bit) },
                        label = { Text(day.getDisplayName(TextStyle.SHORT, locale)) },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.meds_reminder), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Switch(checked = d.remind, onCheckedChange = { d = d.copy(remind = it) })
            }
        }
        Button(
            enabled = ready != null,
            onClick = { haptics.perform(HapticEvent.Commit); ready?.let(onSave) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.health_save)) }
        if (initial != null) {
            OutlinedButton(onClick = { onSetActive(initial, !initial.active) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (initial.active) R.string.meds_archive else R.string.meds_unarchive))
            }
            TextButton(
                onClick = { haptics.perform(HapticEvent.Warn); confirmDelete = true },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.meds_delete), color = MaterialTheme.colorScheme.error) }
        }
    }
    if (confirmDelete && initial != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.meds_delete_title, initial.name)) },
            confirmButton = {
                TextButton(onClick = { haptics.perform(HapticEvent.Commit); confirmDelete = false; onDelete(initial) }) {
                    Text(stringResource(R.string.meds_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.health_cancel)) }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddTimeButton(onPick: (LocalTime) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    TextButton(onClick = { picking = true }) { Text(stringResource(R.string.meds_add_time)) }
    if (!picking) return
    val state = rememberTimePickerState(8, 0, is24Hour = true)
    AlertDialog(
        onDismissRequest = { picking = false },
        confirmButton = {
            TextButton(onClick = { onPick(LocalTime.of(state.hour, state.minute)); picking = false }) {
                Text(stringResource(R.string.health_ok))
            }
        },
        dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.health_cancel)) } },
        text = { TimePicker(state) },
    )
}

/** Header, adherence over a chosen window, and the answers newest first. */
@Composable
fun MedicationDetailScreen(
    med: Medication,
    intakes: List<MedicationIntake>,
    onEdit: () -> Unit,
    onEditIntake: (MedicationIntake, Long, String, String?) -> Unit,
    onDeleteIntake: (MedicationIntake) -> Unit,
    modifier: Modifier = Modifier,
) {
    val zone = remember { ZoneId.systemDefault() }
    val now = rememberNowMs()
    val locale = LocalConfiguration.current.locales[0]
    var window by remember { mutableStateOf(HealthWindow.D30) }
    var open by remember { mutableStateOf<MedicationIntake?>(null) }
    val haptics = rememberPolyphemusHaptics()
    val cs = MaterialTheme.colorScheme
    open?.let { row ->
        IntakeDialog(row, zone, onSave = { at, st, note -> onEditIntake(row, at, st, note); open = null }, onDelete = {
            onDeleteIntake(row)
            open = null
        }) { open = null }
    }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(Modifier.healthCard(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(med.name, style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                val sched = if (med.schedule.asNeeded) stringResource(R.string.meds_as_needed) else scheduleText(med.schedule, locale)
                Text(listOfNotNull(med.dose, sched).joinToString(" | "), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                med.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
                TextButton(onClick = onEdit) { Text(stringResource(R.string.meds_edit)) }
            }
        }
        val windowStart = window.ms?.let { now - it } ?: Long.MIN_VALUE
        val adherence = MedicationPlan.adherence(med, intakes, windowStart, now, zone)
        if (adherence != null) item {
            Column(Modifier.healthCard(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(HealthWindow.entries) { w ->
                        FilterChip(
                            selected = w == window,
                            onClick = { haptics.perform(HapticEvent.SegmentTick); window = w },
                            label = { Text(w.days?.let { stringResource(R.string.health_range_days, it) } ?: stringResource(R.string.health_range_all)) },
                        )
                    }
                }
                val clipped = adherence.sinceMs > windowStart
                val since = Instant.ofEpochMilli(adherence.sinceMs).atZone(zone).format(DATE)
                Text(
                    listOfNotNull(
                        stringResource(R.string.meds_adherence, adherence.taken, adherence.scheduled),
                        if (clipped) stringResource(R.string.meds_since, since) else null,
                    ).joinToString(" "),
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                )
            }
        }
        if (intakes.isEmpty()) item {
            Text(stringResource(R.string.health_none), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        }
        items(intakes, key = { it.id }) { row ->
            Row(
                Modifier.hapticClickable(HapticEvent.Tap) { open = row }.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(logTimeLabel(row.atMs, row.tzOffsetMin), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    val due = row.scheduledMs?.let { stringResource(R.string.meds_due, MedicationPlan.localOf(it, zone).format(HHMM)) }
                    val detail = listOfNotNull(due, row.note).joinToString(" | ")
                    if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
                }
                Text(statusText(row.status), style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
            }
        }
    }
}

@Composable
private fun IntakeDialog(
    row: MedicationIntake,
    zone: ZoneId,
    onSave: (Long, String, String?) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = rememberPolyphemusHaptics()
    var status by remember(row.id) { mutableStateOf(row.status) }
    var at by remember(row.id) { mutableStateOf(Instant.ofEpochMilli(row.atMs).atZone(zone)) }
    var note by remember(row.id) { mutableStateOf(row.note.orEmpty()) }
    val future = at.toInstant().toEpochMilli() > System.currentTimeMillis()
    AlertDialog(
        onDismissRequest = { haptics.perform(HapticEvent.Reject); onDismiss() },
        title = { Text(stringResource(R.string.health_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(IntakeStatus.TAKEN, IntakeStatus.SKIPPED).forEach { s ->
                        FilterChip(selected = status == s, onClick = { status = s }, label = { Text(statusText(s)) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DateButton(at.toLocalDate()) { at = ZonedDateTime.of(it, at.toLocalTime(), zone) }
                    TimeButton(at.toLocalTime()) { at = ZonedDateTime.of(at.toLocalDate(), it, zone) }
                }
                if (future) Text(stringResource(R.string.health_future), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.health_note)) }, singleLine = true)
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { haptics.perform(HapticEvent.Warn); onDelete() }) {
                    Text(stringResource(R.string.health_delete), color = MaterialTheme.colorScheme.error)
                }
                TextButton(
                    enabled = !future,
                    onClick = {
                        haptics.perform(HapticEvent.Commit)
                        onSave(at.toInstant().toEpochMilli(), status, note.trim().takeIf { it.isNotEmpty() })
                    },
                ) { Text(stringResource(R.string.health_save)) }
            }
        },
        dismissButton = {
            TextButton(onClick = { haptics.perform(HapticEvent.Reject); onDismiss() }) { Text(stringResource(R.string.health_cancel)) }
        },
    )
}
