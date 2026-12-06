package com.t1dm.feature.models

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.TabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Tab
import androidx.compose.runtime.mutableIntStateOf
import com.t1dm.core.model.MealModelInfo
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.t1dm.core.design.LocalT1dmFonts
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.fadingEdges
import com.t1dm.core.design.hapticClickable
import com.t1dm.core.design.rememberT1dmHaptics
import com.t1dm.core.design.text
import com.t1dm.core.model.BacktestRefusal
import com.t1dm.core.model.ForecastStatus
import com.t1dm.core.model.InferenceState
import com.t1dm.core.model.ModelComparison
import com.t1dm.core.model.ModelMeta
import com.t1dm.core.model.ModelPrediction
import com.t1dm.core.model.RunningModel
import com.t1dm.core.design.label
import kotlinx.coroutines.launch

@Composable
fun ModelsScreen(
    state: InferenceState,
    onSelect: (String) -> Unit,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit = {},
    onOpenAdapters: (String) -> Unit = {},
    importStatus: String? = null,
    onImport: () -> Unit = {},
    /** SPEC/zoo.md models: id to family; selectable, never for dosing. */
    zooModels: List<Pair<String, String>> = emptyList(),
    zooPredictions: List<ModelPrediction> = emptyList(),
    comparison: ModelComparison? = null,
    onCompare: (days: Int?) -> Unit = {},
    onCancelCompare: () -> Unit = {},
    mealModels: List<MealModelInfo> = emptyList(),
    mealImportStatus: String? = null,
    onImportMeal: () -> Unit = {},
    onSelectMeal: (String) -> Unit = {},
    onDeleteMeal: (String) -> Unit = {},
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val haptics = rememberT1dmHaptics()
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            for ((i, label) in listOf(R.string.models_tab_forecast, R.string.models_tab_meal).withIndex()) {
                Tab(
                    selected = tab == i,
                    onClick = { if (tab != i) haptics.perform(HapticEvent.SegmentTick); tab = i },
                    text = { Text(stringResource(label)) },
                )
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (tab == 0) {
                ForecastModels(
                    state, onSelect, onOpen, onDelete, onOpenAdapters, importStatus, onImport,
                    zooModels, zooPredictions, comparison, onCompare, onCancelCompare,
                )
            } else {
                MealModelsTab(mealModels, mealImportStatus, onImportMeal, onSelectMeal, onDeleteMeal)
            }
        }
    }
}

@Composable
private fun ForecastModels(
    state: InferenceState,
    onSelect: (String) -> Unit,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
    onOpenAdapters: (String) -> Unit,
    importStatus: String?,
    onImport: () -> Unit,
    zooModels: List<Pair<String, String>>,
    zooPredictions: List<ModelPrediction>,
    comparison: ModelComparison?,
    onCompare: (days: Int?) -> Unit,
    onCancelCompare: () -> Unit,
) {
    // Hoisted to the screen: a row recycling out of the viewport would drop a per-row confirmation.
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    val haptics = rememberT1dmHaptics()
    val listState = rememberLazyListState()
    var query by rememberSaveable { mutableStateOf("") }
    val shownZoo = remember(query, zooModels) { zooModels.filter { (id, family) -> matches(query, id, family) } }
    val shownRunning = remember(query, state.running) { state.running.filter { matches(query, it.modelId) } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().padding(16.dp).fadingEdges(listState),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                val installed = state.running.size + zooModels.size
                Text(
                    pluralStringResource(R.plurals.models_installed_count, installed, installed),
                    style = MaterialTheme.typography.bodySmall,
                )
                state.note?.let {
                    Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                OutlinedButton(onClick = { haptics.perform(HapticEvent.Tap); onImport() }) {
                    Text(stringResource(R.string.models_import_zip))
                }
                importStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                HorizontalDivider(Modifier.padding(top = 8.dp))
            }

            item { CompareSection(comparison, onCompare, onCancelCompare) }

            if (state.running.size + zooModels.size > 1) {
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(stringResource(R.string.models_search_label)) },
                        singleLine = true,
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                TextButton(onClick = { haptics.perform(HapticEvent.Reject); query = "" }) { Text("x") }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotBlank() && shownZoo.isEmpty() && shownRunning.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.models_search_no_match, query.trim()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        )
                    }
                }
            }

            items(shownZoo, key = { "zoo:" + it.first }) { (id, family) ->
                ZooRow(
                    id = id,
                    family = family,
                    selected = state.selectedModelId == id,
                    prediction = zooPredictions.firstOrNull { it.modelId == id },
                    onSelect = onSelect,
                    onOpen = onOpen,
                    onRequestDelete = { confirmDelete = it },
                )
                HorizontalDivider()
            }

            if (state.running.isEmpty() && zooModels.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.models_none_installed),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else {
                items(shownRunning, key = { it.modelId }) { model ->
                    ModelRow(
                        model = model,
                        prediction = state.predictions.firstOrNull { it.modelId == model.modelId },
                        meta = state.metaOf(model.modelId),
                        onSelect = onSelect,
                        onOpen = onOpen,
                        onRequestDelete = { confirmDelete = it },
                        onOpenAdapters = onOpenAdapters,
                    )
                    HorizontalDivider()
                }
            }
        }
        confirmDelete?.let { id ->
            LaunchedEffect(id) { haptics.perform(HapticEvent.Warn) }
            AlertDialog(
                onDismissRequest = { haptics.perform(HapticEvent.Reject); confirmDelete = null },
                title = { Text(stringResource(R.string.models_remove_title)) },
                text = { Text(stringResource(R.string.models_remove_body, id)) },
                confirmButton = {
                    TextButton(
                        onClick = { haptics.perform(HapticEvent.Commit); onDelete(id); confirmDelete = null },
                    ) {
                        Text(stringResource(R.string.models_remove), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { haptics.perform(HapticEvent.Reject); confirmDelete = null },
                    ) { Text(stringResource(R.string.models_cancel)) }
                },
            )
        }
    }
}

/** Every whitespace-separated term must appear in one of [fields], case ignored. */
internal fun matches(query: String, vararg fields: String): Boolean =
    query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        .all { term -> fields.any { it.contains(term, ignoreCase = true) } }

@Composable
private fun ModelRow(
    model: RunningModel,
    prediction: ModelPrediction?,
    meta: ModelMeta?,
    onSelect: (String) -> Unit,
    onOpen: (String) -> Unit,
    onRequestDelete: (String) -> Unit,
    onOpenAdapters: (String) -> Unit = {},
) {
    val haptics = rememberT1dmHaptics()
    Column(
        Modifier
            .fillMaxWidth()
            .hapticClickable(HapticEvent.NavSwitch) { onOpen(model.modelId) }
            .padding(vertical = 8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // §3.6-E — the dosing model picker, not a nav affordance.
            RadioButton(
                selected = model.selected,
                onClick = { haptics.perform(HapticEvent.SegmentTick); onSelect(model.modelId) },
                modifier = Modifier.size(28.dp),
            )
            Text(
                model.modelId,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (model.selected) FontWeight.Bold else FontWeight.Normal,
                fontFamily = LocalT1dmFonts.current.mono,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            StatusText(prediction, model.selected)
            IconButton(
                onClick = { haptics.perform(HapticEvent.Tap); onRequestDelete(model.modelId) },
                modifier = Modifier.size(40.dp),
            ) {
                Text("x", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
            }
        }
        Text(
            // label() already ends in the precision; appending the enum repeats it.
            model.backend.label() +
                (prediction?.let { " | " + stringResource(R.string.models_anchor, it.lastBg.toInt()) } ?: ""),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        meta?.let { m ->
            Text(
                metaLine(LocalContext.current.resources, m),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = LocalT1dmFonts.current.mono,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedButton(
            onClick = { haptics.perform(HapticEvent.Tap); onOpenAdapters(model.modelId) },
        ) { Text(stringResource(R.string.models_adapters)) }
    }
}

@Composable
private fun ZooRow(
    id: String,
    family: String,
    selected: Boolean,
    prediction: ModelPrediction?,
    onSelect: (String) -> Unit,
    onOpen: (String) -> Unit,
    onRequestDelete: (String) -> Unit,
) {
    val haptics = rememberT1dmHaptics()
    Column(
        Modifier
            .fillMaxWidth()
            .hapticClickable(HapticEvent.NavSwitch) { onOpen(id) }
            .padding(vertical = 8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = selected,
                onClick = { haptics.perform(HapticEvent.SegmentTick); onSelect(id) },
                modifier = Modifier.size(28.dp),
            )
            Text(
                id,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                fontFamily = LocalT1dmFonts.current.mono,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            StatusText(prediction, selected)
            IconButton(
                onClick = { haptics.perform(HapticEvent.Tap); onRequestDelete(id) },
                modifier = Modifier.size(40.dp),
            ) {
                Text("x", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
            }
        }
        Text(
            stringResource(R.string.models_zoo_line, family) +
                (prediction?.medianBg?.getOrNull(5)?.let { " | " + stringResource(R.string.models_zoo_30min, it.toInt()) } ?: ""),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 36.dp),
        )
    }
}

@Composable
private fun CompareSection(comparison: ModelComparison?, onCompare: (Int?) -> Unit, onCancel: () -> Unit) {
    val haptics = rememberT1dmHaptics()
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.models_compare),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            if (comparison is ModelComparison.Running) {
                TextButton(onClick = { haptics.perform(HapticEvent.Reject); onCancel() }) {
                    Text(stringResource(R.string.models_stop))
                }
            } else {
                for (d in COMPARE_DAYS) {
                    OutlinedButton(onClick = { haptics.perform(HapticEvent.Tap); onCompare(d) }) {
                        Text(stringResource(R.string.models_days_short, d))
                    }
                }
            }
        }
        when (comparison) {
            null -> {}
            is ModelComparison.Running -> Text(
                "${comparison.model}/${comparison.models} | ${comparison.modelId}",
                style = MaterialTheme.typography.bodySmall,
            )
            is ModelComparison.Refused -> Text(
                stringResource(
                    when (comparison.refusal) {
                        BacktestRefusal.BUSY -> R.string.models_refusal_busy_lc
                        BacktestRefusal.NOT_LOADED -> R.string.models_refusal_not_loaded_lc
                        BacktestRefusal.NO_ARTIFACT -> R.string.models_refusal_no_artifact_lc
                        BacktestRefusal.NO_SENSOR -> R.string.models_refusal_no_sensor_lc
                        BacktestRefusal.NO_HISTORY -> R.string.models_refusal_no_history_lc
                        BacktestRefusal.FAILED -> R.string.models_refusal_failed_lc
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            is ModelComparison.Done -> CompareTable(comparison)
        }
    }
}

@Composable
private fun CompareTable(done: ModelComparison.Done) {
    Text(
        stringResource(R.string.models_compare_shared, done.nShared),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    fun at(r: ModelComparison.Row, min: Int) = r.metrics.suite.horizons.firstOrNull { it.horizonMin == min }
    val rows = done.rows.sortedBy { r -> at(r, 30)?.medianLine?.rmsePoint?.takeIf { it.isFinite() } ?: Double.MAX_VALUE }
    val header = listOf(stringResource(R.string.models_col_model)) + COMPARE_HORIZONS.map { "$it" } + listOf("A 30")
    CompareLine(header, bold = true)
    for (r in rows) {
        val cells = COMPARE_HORIZONS.map { h -> at(r, h)?.medianLine?.rmsePoint.fmt1() }
        CompareLine(listOf(r.modelId + if (r.zoo) "" else " *") + cells + at(r, 30)?.medianLine?.clarkeA.fmt1(), bold = false)
    }
    Text(stringResource(R.string.models_transformer_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun CompareLine(cells: List<String>, bold: Boolean) {
    Row(Modifier.fillMaxWidth()) {
        cells.forEachIndexed { i, c ->
            Text(
                c,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = LocalT1dmFonts.current.mono,
                fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                modifier = if (i == 0) Modifier.weight(2.4f) else Modifier.weight(1f),
            )
        }
    }
}

private fun Double?.fmt1(): String = if (this == null || !isFinite()) "-" else "%.1f".format(this)

private val COMPARE_DAYS = listOf(7, 30)
private val COMPARE_HORIZONS = listOf(30, 60, 120)

internal fun metaLine(res: Resources, m: ModelMeta): String {
    val parts = buildList {
        m.paramCount?.let { add(res.getString(R.string.models_meta_params, fmtParams(it))) }
        m.diskBytes?.let { add(fmtBytes(it)) }
        val dims = listOfNotNull(
            m.dModel?.let { "d$it" },
            m.nLayers?.let { "L$it" },
            m.nHeads?.let { "H$it" },
        )
        if (dims.isNotEmpty()) add(dims.joinToString(" "))
    }
    return if (parts.isEmpty()) res.getString(R.string.models_meta_na) else parts.joinToString(" | ")
}

internal fun fmtParams(n: Long): String = when {
    n >= 1_000_000 -> "%.2fM".format(n / 1_000_000.0)
    n >= 1_000 -> "%.1fk".format(n / 1_000.0)
    else -> n.toString()
}

internal fun fmtBytes(b: Long): String = when {
    b >= 1L shl 20 -> "%.1f MB".format(b / (1L shl 20).toDouble())
    b >= 1L shl 10 -> "%.1f KB".format(b / (1L shl 10).toDouble())
    else -> "$b B"
}

@Composable
private fun statusColor(p: ModelPrediction?) = when {
    p == null -> MaterialTheme.colorScheme.onSurfaceVariant
    p.stale || p.status != ForecastStatus.OK -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.tertiary
}

@Composable
private fun StatusText(p: ModelPrediction?, selected: Boolean) {
    val shown = p.takeIf { selected }
    Text(
        if (selected) statusLabel(shown) else stringResource(R.string.models_status_off),
        style = MaterialTheme.typography.labelMedium,
        color = statusColor(shown),
    )
}

@Composable
private fun statusLabel(p: ModelPrediction?): String = when {
    p == null -> stringResource(R.string.models_status_no_forecast)
    p.stale -> stringResource(R.string.models_status_stale)
    p.status != ForecastStatus.OK -> p.status.name
    else -> stringResource(R.string.models_status_ok)
}
