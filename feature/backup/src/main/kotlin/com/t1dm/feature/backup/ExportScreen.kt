package com.t1dm.feature.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.t1dm.core.design.DateRangeField
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.fadingEdges
import com.t1dm.core.design.hapticClickable
import com.t1dm.core.design.rememberT1dmHaptics
import com.t1dm.core.model.ExportFormat

/** [key] is an ExportKind key; [label] is resolved in `:app`, which owns the type labels. */
class ExportChoice(val key: String, val label: String)

/** [routeKey]: the choice whose tick offers Include route. [status]: the last outcome. */
class ExportPanelState(
    val choices: List<ExportChoice>,
    val selected: Set<String>,
    val format: ExportFormat,
    val fromDay: Long,
    val toDay: Long,
    val maxDay: Long,
    val routeKey: String,
    val includeRoute: Boolean,
    val busy: Boolean,
    val status: String?,
)

@Composable
fun ExportScreen(
    state: ExportPanelState,
    onToggle: (String, Boolean) -> Unit,
    onFormat: (ExportFormat) -> Unit,
    onRange: (Long, Long) -> Unit,
    onIncludeRoute: (Boolean) -> Unit,
    onExport: () -> Unit,
) {
    val haptics = rememberT1dmHaptics()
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
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportFormat.entries.forEach { f ->
                    FilterChip(
                        selected = f == state.format,
                        onClick = { haptics.perform(HapticEvent.SegmentTick); onFormat(f) },
                        enabled = enabled,
                        label = { Text(f.name) },
                    )
                }
            }
        }
        items(state.choices, key = { it.key }) { c ->
            val on = c.key in state.selected
            CheckRow(c.label, on, enabled) { onToggle(c.key, !on) }
            if (c.key == state.routeKey && on) {
                CheckRow(stringResource(R.string.export_route), state.includeRoute, enabled, Modifier.padding(start = 32.dp)) {
                    onIncludeRoute(!state.includeRoute)
                }
            }
        }
        item {
            Button(
                onClick = { haptics.perform(HapticEvent.Commit); onExport() },
                enabled = enabled && state.selected.isNotEmpty(),
                modifier = Modifier.padding(top = 8.dp),
            ) { Text(stringResource(R.string.backup_export)) }
        }
        if (state.busy) item {
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.padding(2.dp))
                Text(stringResource(R.string.export_writing), style = MaterialTheme.typography.bodyMedium)
            }
        }
        state.status?.let { s ->
            item { Text(s, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().hapticClickable(enabled = enabled, role = Role.Checkbox, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Normal)
    }
}
