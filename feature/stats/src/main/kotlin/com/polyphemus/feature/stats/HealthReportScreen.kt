package com.polyphemus.feature.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.CheckboxRow
import com.polyphemus.core.design.DateRangeField
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.fadingEdges
import com.polyphemus.core.design.rememberPolyphemusHaptics

/** [label] is resolved in `:app`, which owns the tracker labels. */
class ReportChoice(val key: String, val label: String)

/** [name] lives only in this screen's state: it is printed, never stored. */
class ReportPanelState(
    val choices: List<ReportChoice>,
    val selected: Set<String>,
    val fromDay: Long,
    val toDay: Long,
    val maxDay: Long,
    val name: String,
    val busy: Boolean,
    val status: String?,
)

@Composable
fun HealthReportScreen(
    state: ReportPanelState,
    onToggle: (String, Boolean) -> Unit,
    onRange: (Long, Long) -> Unit,
    onName: (String) -> Unit,
    onCreate: () -> Unit,
) {
    val haptics = rememberPolyphemusHaptics()
    val enabled = !state.busy
    val listState = rememberLazyListState()
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp).fadingEdges(listState),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = PaddingValues(vertical = 16.dp),
    ) {
        item {
            DateRangeField(state.fromDay, state.toDay, state.maxDay, onRange, Modifier.fillMaxWidth(), enabled)
        }
        item {
            OutlinedTextField(
                value = state.name,
                onValueChange = onName,
                label = { Text(stringResource(R.string.stats_report_name)) },
                supportingText = { Text(stringResource(R.string.stats_report_name_note)) },
                singleLine = true,
                enabled = enabled,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
        }
        items(state.choices, key = { it.key }) { c ->
            val on = c.key in state.selected
            CheckboxRow(c.label, on, enabled) { onToggle(c.key, !on) }
        }
        item {
            Button(
                onClick = { haptics.perform(HapticEvent.Commit); onCreate() },
                enabled = enabled && state.selected.isNotEmpty(),
                modifier = Modifier.padding(top = 8.dp),
            ) { Text(stringResource(R.string.stats_report_create)) }
        }
        if (state.busy) item {
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.padding(2.dp))
                Text(stringResource(R.string.stats_report_writing), style = MaterialTheme.typography.bodyMedium)
            }
        }
        state.status?.let { s ->
            item { Text(s, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
        }
    }
}
