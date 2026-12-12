package com.polyphemus.feature.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.TrendChart
import com.polyphemus.core.design.hapticClickable
import com.polyphemus.core.design.logTimeLabel
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.model.MeasureUnit
import com.polyphemus.core.model.Measurement
import com.polyphemus.core.model.MeasurementForm
import com.polyphemus.core.model.MeasurementSource
import com.polyphemus.core.model.MeasurementType
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** [rows] oldest first. A camera row may be deleted, never edited. */
@Composable
fun HealthTrackerScreen(
    type: MeasurementType,
    rows: List<Measurement>,
    unitKey: String?,
    onUnit: (String) -> Unit,
    heightCm: Double?,
    onLog: (EntryResult.Ok) -> Unit,
    onEdit: (Measurement, EntryResult.Ok) -> Unit,
    onDelete: (Measurement) -> Unit,
    modifier: Modifier = Modifier,
    onExport: (() -> Unit)? = null,
) {
    val zone = remember { ZoneId.systemDefault() }
    val unit = type.unit(unitKey)
    val now = rememberNowMs()
    var draft by remember(type) { mutableStateOf(EntryDraft.now(System.currentTimeMillis(), zone)) }
    var window by remember(type) { mutableStateOf(HealthWindow.D30) }
    var open by remember(type) { mutableStateOf<Measurement?>(null) }
    val haptics = rememberPolyphemusHaptics()
    val cs = MaterialTheme.colorScheme
    val newestFirst = remember(rows) { rows.asReversed() }
    val marked = remember(rows) { showsSource(rows) }

    open?.let { row ->
        RowDialog(type, unit, row, zone, onEdit = { onEdit(row, it); open = null }, onDelete = {
            onDelete(row)
            open = null
        }) { open = null }
    }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (type.display.size > 1) item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                type.display.forEach { u ->
                    FilterChip(
                        selected = u.key == unit.key,
                        onClick = { haptics.perform(HapticEvent.SegmentTick); onUnit(u.key) },
                        label = { Text(u.symbol) },
                    )
                }
            }
        }
        item {
            Column(Modifier.healthCard(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EntryFields(type, unit, draft, zone) { draft = it }
                val result = parseEntry(type, unit, draft, zone, System.currentTimeMillis())
                RefusalText(result)
                Button(
                    enabled = result is EntryResult.Ok,
                    onClick = {
                        (result as? EntryResult.Ok)?.let(onLog)
                        draft = EntryDraft.now(System.currentTimeMillis(), zone)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.health_save)) }
            }
        }
        item {
            TrendSection(type, unit, rows, window, { window = it }, now, heightCm)
        }
        if (onExport != null && rows.isNotEmpty()) item {
            TextButton(onClick = { haptics.perform(HapticEvent.Tap); onExport() }) { Text(stringResource(R.string.health_export)) }
        }
        if (rows.isEmpty()) item {
            Text(stringResource(R.string.health_none), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        }
        items(newestFirst, key = { it.id }) { row ->
            HistoryRow(row, type, unit, marked) {
                haptics.perform(HapticEvent.Tap)
                open = row
            }
        }
    }
}

@Composable
private fun TrendSection(
    type: MeasurementType,
    unit: MeasureUnit,
    rows: List<Measurement>,
    window: HealthWindow,
    onWindow: (HealthWindow) -> Unit,
    nowMs: Long,
    heightCm: Double?,
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberPolyphemusHaptics()
    val shown = remember(rows, window, nowMs) { window.ms?.let { s -> rows.filter { it.tsMs >= nowMs - s } } ?: rows }
    Column(Modifier.healthCard(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(HealthWindow.entries) { w ->
                FilterChip(
                    selected = w == window,
                    onClick = { haptics.perform(HapticEvent.SegmentTick); onWindow(w) },
                    label = { Text(w.days?.let { stringResource(R.string.health_range_days, it) } ?: stringResource(R.string.health_range_all)) },
                )
            }
        }
        rows.lastOrNull()?.let { last ->
            val bmi = if (type == MeasurementType.WEIGHT) bmiText(last.value, heightCm) else null
            Text(
                listOfNotNull("${formatValue(last, unit)} ${unit.symbol}", bmi).joinToString(" | "),
                style = MaterialTheme.typography.titleMedium,
                color = cs.onSurface,
            )
        }
        if (shown.size >= 2) {
            MeasurementChart(shown, unit, Modifier.fillMaxWidth().height(140.dp))
        }
    }
}

/** Display units on the axis; a pair draws its second value as the second line. */
@Composable
internal fun MeasurementChart(rows: List<Measurement>, unit: MeasureUnit, modifier: Modifier = Modifier) {
    val points = remember(rows, unit) { rows.map { it.tsMs to unit.fromCanonical(it.value) } }
    val second = remember(rows, unit) { rows.mapNotNull { r -> r.value2?.let { r.tsMs to unit.fromCanonical(it) } } }
    TrendChart(points, { "%.${unit.decimals}f %s".format(Locale.ROOT, it, unit.symbol) }, modifier, second)
}

@Composable
private fun HistoryRow(row: Measurement, type: MeasurementType, unit: MeasureUnit, marked: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val source = when (row.source) {
        MeasurementSource.CAMERA -> stringResource(R.string.health_source_camera)
        MeasurementSource.MANUAL -> stringResource(R.string.health_source_manual)
        else -> row.source
    }
    Row(
        Modifier.hapticClickable(HapticEvent.Tap, onClick = onClick).fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(logTimeLabel(row.tsMs, row.tzOffsetMin), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            val detail = listOfNotNull(source.takeIf { marked }, row.note).joinToString(" | ")
            if (detail.isNotEmpty()) {
                Text(detail, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
            }
        }
        Text("${formatValue(row, unit)} ${unit.symbol}", style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
    }
}

@Composable
private fun RowDialog(
    type: MeasurementType,
    unit: MeasureUnit,
    row: Measurement,
    zone: ZoneId,
    onEdit: (EntryResult.Ok) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = rememberPolyphemusHaptics()
    val canEdit = editable(row)
    var draft by remember(row.id) { mutableStateOf(EntryDraft.of(row, type, unit, zone)) }
    val result = parseEntry(type, unit, draft, zone, System.currentTimeMillis())
    AlertDialog(
        onDismissRequest = { haptics.perform(HapticEvent.Reject); onDismiss() },
        title = { Text(if (canEdit) stringResource(R.string.health_edit) else "${formatValue(row, unit)} ${unit.symbol}") },
        text = {
            if (canEdit) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    EntryFields(type, unit, draft, zone, pulse = false) { draft = it }
                    RefusalText(result)
                }
            } else {
                Text(logTimeLabel(row.tsMs, row.tzOffsetMin))
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { haptics.perform(HapticEvent.Warn); onDelete() }) {
                    Text(stringResource(R.string.health_delete), color = MaterialTheme.colorScheme.error)
                }
                if (canEdit) {
                    TextButton(
                        enabled = result is EntryResult.Ok,
                        onClick = { haptics.perform(HapticEvent.Commit); (result as? EntryResult.Ok)?.let(onEdit) },
                    ) { Text(stringResource(R.string.health_save)) }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { haptics.perform(HapticEvent.Reject); onDismiss() }) {
                Text(stringResource(R.string.health_cancel))
            }
        },
    )
}

@Composable
private fun RefusalText(result: EntryResult) {
    val r = result as? EntryResult.Refused ?: return
    val text = when (r.problem) {
        EntryProblem.BP_ORDER -> stringResource(R.string.health_bp_order)
        EntryProblem.FUTURE -> stringResource(R.string.health_future)
        else -> stringResource(R.string.health_range, r.lo, r.hi, r.unit)
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun EntryFields(
    type: MeasurementType,
    unit: MeasureUnit,
    d: EntryDraft,
    zone: ZoneId,
    pulse: Boolean = true,
    onChange: (EntryDraft) -> Unit,
) {
    when (type.form) {
        MeasurementForm.SINGLE -> NumberField(d.primary, unit.symbol) { onChange(d.copy(primary = it)) }
        MeasurementForm.BLOOD_PRESSURE -> {
            NumberField(d.primary, stringResource(R.string.health_systolic)) { onChange(d.copy(primary = it)) }
            NumberField(d.secondary, stringResource(R.string.health_diastolic)) { onChange(d.copy(secondary = it)) }
            if (pulse) {
                NumberField(d.pulse, stringResource(R.string.health_pulse)) { onChange(d.copy(pulse = it)) }
            }
        }
        MeasurementForm.SLEEP -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                DateButton(d.wakeDate) { onChange(d.copy(wakeDate = it)) }
                Text(stringResource(R.string.health_bed))
                TimeButton(d.bed) { onChange(d.copy(bed = it)) }
                Text(stringResource(R.string.health_wake))
                TimeButton(d.wake) { onChange(d.copy(wake = it)) }
            }
        }
        MeasurementForm.ALCOHOL -> {
            NumberField(d.primary, unit.symbol) { onChange(d.copy(primary = it)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(d.volumeMl, stringResource(R.string.health_volume), Modifier.weight(1f)) {
                    onChange(d.copy(volumeMl = it))
                }
                NumberField(d.abvPct, stringResource(R.string.health_abv), Modifier.weight(1f)) {
                    onChange(d.copy(abvPct = it))
                }
            }
        }
    }
    if (type.form != MeasurementForm.SLEEP) {
        val at = Instant.ofEpochMilli(d.tsMs).atZone(zone)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DateButton(at.toLocalDate()) { onChange(d.copy(tsMs = ZonedDateTime.of(it, at.toLocalTime(), zone).toEpochMs())) }
            TimeButton(at.toLocalTime()) { onChange(d.copy(tsMs = ZonedDateTime.of(at.toLocalDate(), it, zone).toEpochMs())) }
        }
    }
    OutlinedTextField(
        value = d.note,
        onValueChange = { onChange(d.copy(note = it)) },
        label = { Text(stringResource(R.string.health_note)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun ZonedDateTime.toEpochMs(): Long = toInstant().toEpochMilli()

@Composable
private fun NumberField(value: String, label: String, modifier: Modifier = Modifier.fillMaxWidth(), onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier,
    )
}

private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")
private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateButton(date: LocalDate, onPick: (LocalDate) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    TextButton(onClick = { picking = true }) { Text(date.format(DATE_FMT)) }
    if (!picking) return
    // DatePicker speaks UTC midnight, not the wall zone.
    val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
        onDismissRequest = { picking = false },
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                picking = false
            }) { Text(stringResource(R.string.health_ok)) }
        },
        dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.health_cancel)) } },
    ) { DatePicker(state) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeButton(time: LocalTime, onPick: (LocalTime) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    TextButton(onClick = { picking = true }) { Text(time.format(TIME_FMT)) }
    if (!picking) return
    val state = rememberTimePickerState(time.hour, time.minute, is24Hour = true)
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
