package com.polyphemus.core.design

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val DAY_MS = 86_400_000L

/** Inclusive local dates as epoch days, none after [maxDay]; formatted in the app language. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateRangeField(
    fromDay: Long,
    toDay: Long,
    maxDay: Long,
    onChange: (Long, Long) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var picking by remember { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    val fmt = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    val label = "${LocalDate.ofEpochDay(fromDay).format(fmt)} ${Char(0x2013)} ${LocalDate.ofEpochDay(toDay).format(fmt)}"
    OutlinedButton(onClick = { picking = true }, enabled = enabled, modifier = modifier) { Text(label) }
    if (!picking) return
    // The picker speaks UTC midnight, so an epoch day maps to it exactly.
    val state = rememberDateRangePickerState(
        initialSelectedStartDateMillis = fromDay * DAY_MS,
        initialSelectedEndDateMillis = toDay * DAY_MS,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis / DAY_MS <= maxDay
        },
    )
    DatePickerDialog(
        onDismissRequest = { picking = false },
        confirmButton = {
            val start = state.selectedStartDateMillis
            TextButton(
                enabled = start != null,
                onClick = {
                    if (start != null) {
                        val end = state.selectedEndDateMillis ?: start
                        onChange(start / DAY_MS, end / DAY_MS)
                    }
                    picking = false
                },
            ) { Text(stringResource(R.string.design_ok)) }
        },
        dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.design_cancel)) } },
    ) { DateRangePicker(state, Modifier.fillMaxWidth().heightIn(max = 520.dp)) }
}
