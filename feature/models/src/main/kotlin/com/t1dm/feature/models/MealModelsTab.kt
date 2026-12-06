package com.t1dm.feature.models

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.LocalT1dmFonts
import com.t1dm.core.design.fadingEdges
import com.t1dm.core.design.rememberT1dmHaptics
import com.t1dm.core.model.MealModelInfo
import com.t1dm.core.model.MealModelKind

@Composable
internal fun MealModelsTab(
    models: List<MealModelInfo>,
    importStatus: String?,
    onImport: () -> Unit,
    onSelect: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    val haptics = rememberT1dmHaptics()
    val listState = rememberLazyListState()
    LazyColumn(
        Modifier.fillMaxSize().padding(16.dp).fadingEdges(listState),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            OutlinedButton(onClick = { haptics.perform(HapticEvent.Tap); onImport() }) {
                Text(stringResource(R.string.models_import_zip))
            }
            importStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (models.isEmpty()) {
                Text(stringResource(R.string.models_meal_none), style = MaterialTheme.typography.bodyMedium)
            }
        }
        for (kind in MealModelKind.entries) {
            val group = models.filter { it.kind == kind }
            if (group.isEmpty()) continue
            item(key = "h:" + kind.name) {
                Text(
                    stringResource(if (kind == MealModelKind.DISH) R.string.models_meal_dish else R.string.models_meal_carbs),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
                HorizontalDivider()
            }
            items(group, key = { "m:" + it.id }) { m ->
                MealModelRow(m, onSelect, onRequestDelete = { confirmDelete = it })
                HorizontalDivider()
            }
        }
    }
    confirmDelete?.let { id ->
        LaunchedEffect(id) { haptics.perform(HapticEvent.Warn) }
        AlertDialog(
            onDismissRequest = { haptics.perform(HapticEvent.Reject); confirmDelete = null },
            title = { Text(stringResource(R.string.models_remove_title)) },
            text = { Text(stringResource(R.string.models_meal_remove_body, id)) },
            confirmButton = {
                TextButton(onClick = { haptics.perform(HapticEvent.Commit); onDelete(id); confirmDelete = null }) {
                    Text(stringResource(R.string.models_remove), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { haptics.perform(HapticEvent.Reject); confirmDelete = null }) {
                    Text(stringResource(R.string.models_cancel))
                }
            },
        )
    }
}

@Composable
private fun MealModelRow(m: MealModelInfo, onSelect: (String) -> Unit, onRequestDelete: (String) -> Unit) {
    val haptics = rememberT1dmHaptics()
    val res = LocalContext.current.resources
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = m.selected,
                onClick = { haptics.perform(HapticEvent.SegmentTick); onSelect(m.id) },
                modifier = Modifier.size(28.dp),
            )
            Text(
                m.id,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (m.selected) FontWeight.Bold else FontWeight.Normal,
                fontFamily = LocalT1dmFonts.current.mono,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            IconButton(
                onClick = { haptics.perform(HapticEvent.Tap); onRequestDelete(m.id) },
                modifier = Modifier.size(40.dp),
            ) {
                Text("x", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
            }
        }
        val facts = buildList {
            if (m.kind == MealModelKind.DISH) add(pluralStringResource(R.plurals.models_meal_classes, m.classes, m.classes))
            m.paramCount?.let { add(res.getString(R.string.models_meta_params, fmtParams(it))) }
            add(fmtBytes(m.diskBytes))
        }
        for (line in listOfNotNull(facts.joinToString(" | "), m.metric, m.license)) {
            Text(
                line,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = LocalT1dmFonts.current.mono,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 36.dp),
            )
        }
    }
}
