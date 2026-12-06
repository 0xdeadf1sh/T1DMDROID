package com.t1dm.feature.models

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.res.stringResource
import com.t1dm.core.design.LocalT1dmFonts
import com.t1dm.core.design.text
import com.t1dm.core.model.UiText
import androidx.compose.ui.unit.dp
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.rememberHapticDetent
import com.t1dm.core.design.rememberT1dmHaptics
import com.t1dm.core.model.LoraObjective
import com.t1dm.core.model.MaskGeometry
import kotlin.math.roundToInt

@Composable
fun MaskGeometry.label(): String = stringResource(
    when (this) {
        MaskGeometry.FORECAST -> R.string.models_lora_forecast
        MaskGeometry.INFILL -> R.string.models_lora_infill
        MaskGeometry.BACKCAST -> R.string.models_lora_backcast
    },
)

@Composable
private fun MaskGeometry.lowerLabel(): String = stringResource(
    when (this) {
        MaskGeometry.FORECAST -> R.string.models_lora_forecast_lc
        MaskGeometry.INFILL -> R.string.models_lora_infill_lc
        MaskGeometry.BACKCAST -> R.string.models_lora_backcast_lc
    },
)

data class LoraFitSpec(
    val name: String,
    val rank: Int,
    val epochs: Int,
    val windows: Int,
    val targetHidden: Boolean = false,
    val targetL0: Boolean = false,
    val targetL1: Boolean = true,
    val targetL2: Boolean = true,
    val objective: LoraObjective = LoraObjective.DOSE_RESPONSE,
    val kind: MaskGeometry = MaskGeometry.FORECAST,
)

/** Held-out metric, frozen → adapter; null [objective] falls back to held-out pinball. */
fun loraMetricLine(objective: LoraObjective?, before: Double?, after: Double?): String {
    fun f(v: Double?, fmt: String) = v?.takeIf { it.isFinite() }?.let { fmt.format(it) } ?: "-"
    return when (objective) {
        LoraObjective.MEAN_RMSE -> "median RMSE ${f(before, "%.1f")} -> ${f(after, "%.1f")} mg/dL"
        LoraObjective.DTS_A -> "median DTS A ${f(before, "%.1f")} -> ${f(after, "%.1f")}%"
        LoraObjective.DOSE_RESPONSE, null -> "pinball ${f(before, "%.4f")} -> ${f(after, "%.4f")}"
    }
}

/** The panel's [loraMetricLine]; that one stays English while LabController's note is a String. */
fun loraMetric(objective: LoraObjective?, before: Double?, after: Double?): UiText {
    fun f(v: Double?, fmt: String) = v?.takeIf { it.isFinite() }?.let { fmt.format(it) } ?: "-"
    return when (objective) {
        LoraObjective.MEAN_RMSE -> UiText.res(R.string.models_lora_metric_rmse, f(before, "%.1f"), f(after, "%.1f"))
        LoraObjective.DTS_A -> UiText.res(R.string.models_lora_metric_dts, f(before, "%.1f"), f(after, "%.1f"))
        LoraObjective.DOSE_RESPONSE, null ->
            UiText.res(R.string.models_lora_metric_pinball, f(before, "%.4f"), f(after, "%.4f"))
    }
}

data class LoraFitProgress(val phase: Phase, val done: Int, val total: Int) {
    enum class Phase { Replay, Train }

    val fraction: Float? get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null

    val label: UiText get() = when (phase) {
        Phase.Replay -> UiText.res(R.string.models_lora_replay, done, total)
        Phase.Train -> UiText.res(R.string.models_lora_epoch, done, total)
    }
}

data class LoraAdapter(
    val id: Long,
    val modelId: String,
    val name: String,
    val rank: Int,
    val nParams: Int,
    val nTrain: Int,
    val nHoldout: Int,
    val holdoutBefore: Double,
    val holdoutAfter: Double,
    val improved: Boolean,
    val attached: Boolean,
    val updatedAtMs: Long,
    /** Null when it may attach; resolved by the same predicate LabController.attach enforces. */
    val attachRefusal: UiText? = null,
    /** Marginal dose response kept, as a ratio in risk space; 1.0 is preservation. */
    val guardRetention: Double = 0.0,
    val guardWindows: Int = 0,
    /** mg/dL per unit at the horizon, frozen model and adapted. */
    val guardFrozenMgdl: Double = 0.0,
    val guardAdaptedMgdl: Double = 0.0,
    val guardOverridden: Boolean = false,
    /** Null for an import, which never recorded what it was fitted for. */
    val objective: LoraObjective? = null,
    val metricBefore: Double? = null,
    val metricAfter: Double? = null,
    val kind: MaskGeometry = MaskGeometry.FORECAST,
)

data class LoraPanelState(
    val modelId: String,
    val adapters: List<LoraAdapter> = emptyList(),
    /** Why no adapter can be taken; null when one can. */
    val unavailable: String? = null,
    val progress: LoraFitProgress? = null,
    val error: String? = null,
    val lastReport: String? = null,
) {
    val busy: Boolean get() = progress != null
}

@Composable
fun LoraPanel(
    state: LoraPanelState,
    onFit: (LoraFitSpec) -> Unit,
    onAttach: (Long) -> Unit,
    /** The route out of `ABSENT` for an imported or restored adapter, short of the override. */
    onProbe: (Long) -> Unit = {},
    /** Clears a guard refusal; the controller compares the name, not this dialog. */
    onOverride: (Long, String) -> Unit = { _, _ -> },
    onDetach: () -> Unit,
    onRename: (Long, String) -> Unit,
    onDelete: (Long) -> Unit,
    onExport: (Long) -> Unit,
    onImport: () -> Unit,
) {
    val haptics = rememberT1dmHaptics()
    var fitting by remember { mutableStateOf(false) }
    var wasBusy by remember { mutableStateOf(false) }
    LaunchedEffect(state.busy) {
        if (wasBusy && !state.busy) {
            haptics.perform(if (state.error != null) HapticEvent.Warn else HapticEvent.Confirm)
        }
        wasBusy = state.busy
    }
    var renaming by remember { mutableStateOf<LoraAdapter?>(null) }
    var deleting by remember { mutableStateOf<LoraAdapter?>(null) }
    var overriding by remember { mutableStateOf<LoraAdapter?>(null) }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.unavailable?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        state.progress?.let { p ->
            Text(p.label.text(), style = MaterialTheme.typography.bodySmall, fontFamily = LocalT1dmFonts.current.mono)
            val f = p.fraction
            if (f == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth())
            }
        }
        state.error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        state.lastReport?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { haptics.perform(HapticEvent.Tap); fitting = true },
                enabled = state.unavailable == null && !state.busy,
            ) { Text(stringResource(R.string.models_lora_fit)) }
            OutlinedButton(
                onClick = { haptics.perform(HapticEvent.Tap); onImport() },
                enabled = !state.busy,
            ) { Text(stringResource(R.string.models_lora_import)) }
            if (state.adapters.any { it.attached }) {
                OutlinedButton(
                    onClick = { haptics.perform(HapticEvent.Commit); onDetach() },
                    enabled = !state.busy,
                ) { Text(stringResource(R.string.models_lora_detach)) }
            }
        }
        HorizontalDivider()

        if (state.adapters.isEmpty()) {
            Text(stringResource(R.string.models_lora_none), style = MaterialTheme.typography.bodyMedium)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(state.adapters, key = { it.id }) { a ->
                Column(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (a.attached) "* ${a.name}" else a.name,
                            style = MaterialTheme.typography.bodyLarge,
                            fontFamily = LocalT1dmFonts.current.mono,
                        )
                        Spacer()
                        if (!a.attached) {
                            // LabController.attach enforces the predicate; this is affordance only.
                            TextButton(
                                enabled = a.attachRefusal == null,
                                onClick = { haptics.perform(HapticEvent.Commit); onAttach(a.id) },
                            ) { Text(stringResource(R.string.models_lora_attach)) }
                            if (a.attachRefusal != null && !a.guardOverridden) {
                                TextButton(
                                    enabled = !state.busy,
                                    onClick = { haptics.perform(HapticEvent.Tap); onProbe(a.id) },
                                ) { Text(stringResource(R.string.models_lora_probe)) }
                                TextButton(onClick = { haptics.perform(HapticEvent.Warn); overriding = a }) {
                                    Text(stringResource(R.string.models_lora_override))
                                }
                            }
                        }
                    }
                    a.attachRefusal?.let {
                        Text(
                            it.text(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    // INCONCLUSIVE can carry a non-finite retention; NaN% reads as a measurement.
                    if (a.guardWindows > 0 && a.guardRetention.isFinite()) {
                        Text(
                            stringResource(
                                R.string.models_lora_dose_response,
                                "%.0f".format(a.guardRetention * 100),
                                a.guardWindows,
                                "%.1f".format(a.guardAdaptedMgdl),
                                "%.1f".format(a.guardFrozenMgdl),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(
                        stringResource(
                            R.string.models_lora_summary,
                            a.kind.label(), a.rank, a.nParams, a.nTrain, a.nHoldout,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        (if (a.objective == null) {
                            loraMetric(null, a.holdoutBefore, a.holdoutAfter)
                        } else {
                            loraMetric(a.objective, a.metricBefore, a.metricAfter)
                        }).text() + if (a.improved) "" else " | " + stringResource(R.string.models_lora_no_gain),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (a.improved) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = { haptics.perform(HapticEvent.Tap); renaming = a },
                        ) { Text(stringResource(R.string.models_lora_rename)) }
                        TextButton(
                            onClick = { haptics.perform(HapticEvent.Confirm); onExport(a.id) },
                        ) { Text(stringResource(R.string.models_lora_export)) }
                        TextButton(onClick = { haptics.perform(HapticEvent.Tap); deleting = a }) {
                            Text(stringResource(R.string.models_lora_delete), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    if (fitting) {
        FitDialog(
            defaultName = stringResource(R.string.models_lora_default_name, state.adapters.size + 1),
            onDismiss = { haptics.perform(HapticEvent.Reject); fitting = false },
            onFit = { haptics.perform(HapticEvent.Commit); fitting = false; onFit(it) },
        )
    }
    renaming?.let { a ->
        var name by remember(a.id) { mutableStateOf(a.name) }
        AlertDialog(
            onDismissRequest = { haptics.perform(HapticEvent.Reject); renaming = null },
            title = { Text(stringResource(R.string.models_lora_rename)) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.perform(HapticEvent.Commit)
                        onRename(a.id, name.trim().ifBlank { a.name })
                        renaming = null
                    },
                ) { Text(stringResource(R.string.models_lora_save)) }
            },
            dismissButton = {
                TextButton(
                    onClick = { haptics.perform(HapticEvent.Reject); renaming = null },
                ) { Text(stringResource(R.string.models_cancel)) }
            },
        )
    }
    overriding?.let { a ->
        var typed by remember(a.id) { mutableStateOf("") }
        LaunchedEffect(a.id) { haptics.perform(HapticEvent.Warn) }
        AlertDialog(
            onDismissRequest = { haptics.perform(HapticEvent.Reject); overriding = null },
            title = { Text(stringResource(R.string.models_lora_override_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(a.attachRefusal?.text().orEmpty())
                    Text(stringResource(R.string.models_lora_type_confirm, a.name))
                    OutlinedTextField(
                        value = typed,
                        onValueChange = { typed = it },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = typed.trim() == a.name,
                    onClick = {
                        haptics.perform(HapticEvent.Commit)
                        onOverride(a.id, typed)
                        overriding = null
                    },
                ) { Text(stringResource(R.string.models_lora_override)) }
            },
            dismissButton = {
                TextButton(
                    onClick = { haptics.perform(HapticEvent.Reject); overriding = null },
                ) { Text(stringResource(R.string.models_cancel)) }
            },
        )
    }
    deleting?.let { a ->
        LaunchedEffect(a.id) { haptics.perform(HapticEvent.Warn) }
        AlertDialog(
            onDismissRequest = { haptics.perform(HapticEvent.Reject); deleting = null },
            title = { Text(stringResource(R.string.models_lora_delete_title)) },
            text = {
                Text(
                    if (a.attached) {
                        stringResource(R.string.models_lora_delete_attached, a.name, a.kind.lowerLabel())
                    } else {
                        stringResource(R.string.models_lora_delete_body, a.name)
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { haptics.perform(HapticEvent.Commit); onDelete(a.id); deleting = null },
                ) { Text(stringResource(R.string.models_lora_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { haptics.perform(HapticEvent.Reject); deleting = null }) {
                    Text(stringResource(R.string.models_cancel))
                }
            },
        )
    }
}

@Composable
private fun Spacer() = androidx.compose.foundation.layout.Spacer(Modifier.padding(horizontal = 6.dp))

@Composable
private fun FitDialog(defaultName: String, onDismiss: () -> Unit, onFit: (LoraFitSpec) -> Unit) {
    // One detent per slider, so a tick marks the step rather than every pointer sample.
    val rankDetent = rememberHapticDetent(HapticEvent.SegmentTick)
    val epochDetent = rememberHapticDetent(HapticEvent.SegmentTick)
    val windowDetent = rememberHapticDetent(HapticEvent.SegmentTick)
    var name by remember { mutableStateOf(defaultName) }
    var rank by remember { mutableStateOf(4f) }
    var epochs by remember { mutableStateOf(20f) }
    var windows by remember { mutableStateOf(200f) }
    var tHidden by remember { mutableStateOf(false) }
    var tL0 by remember { mutableStateOf(false) }
    var tL1 by remember { mutableStateOf(true) }
    var tL2 by remember { mutableStateOf(true) }
    var objective by remember { mutableStateOf(LoraObjective.DOSE_RESPONSE) }
    var kind by remember { mutableStateOf(MaskGeometry.FORECAST) }
    val noSite = !tHidden && !tL0 && !tL1 && !tL2
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.models_lora_fit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.models_lora_name)) },
                )
                Text(stringResource(R.string.models_lora_runs_on), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (k in listOf(MaskGeometry.FORECAST, MaskGeometry.INFILL, MaskGeometry.BACKCAST)) {
                        FilterChip(kind == k, { kind = k }, { Text(k.label()) })
                    }
                }
                // RMSE and DTS read forecast horizons; a fill adapter fits on pinball alone.
                if (kind == MaskGeometry.FORECAST) {
                    Text(stringResource(R.string.models_lora_objective), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((o, label) in listOf(
                            LoraObjective.MEAN_RMSE to "RMSE",
                            LoraObjective.DTS_A to "DTS A",
                            LoraObjective.DOSE_RESPONSE to stringResource(R.string.models_lora_dose_response_chip),
                        )) {
                            FilterChip(objective == o, { objective = o }, { Text(label) })
                        }
                    }
                }
                Text(
                    stringResource(R.string.models_lora_rank, rank.roundToInt()),
                    style = MaterialTheme.typography.bodySmall,
                )
                Slider(
                    value = rank,
                    onValueChange = { rankDetent.at(it.roundToInt()); rank = it },
                    valueRange = 1f..16f,
                    steps = 14,
                )
                Text(
                    stringResource(R.string.models_lora_epochs, epochs.roundToInt()),
                    style = MaterialTheme.typography.bodySmall,
                )
                Slider(
                    value = epochs,
                    onValueChange = { epochDetent.at(it.roundToInt()); epochs = it },
                    valueRange = 5f..60f,
                    steps = 10,
                )
                Text(
                    stringResource(R.string.models_lora_windows, windows.roundToInt()),
                    style = MaterialTheme.typography.bodySmall,
                )
                Slider(
                    value = windows,
                    onValueChange = { windowDetent.at(it.roundToInt()); windows = it },
                    valueRange = 40f..400f,
                    steps = 8,
                )
                Text(stringResource(R.string.models_lora_sites), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(tHidden, { tHidden = !tHidden }, { Text(stringResource(R.string.models_lora_site_hidden)) })
                    FilterChip(tL0, { tL0 = !tL0 }, { Text("l0") })
                    FilterChip(tL1, { tL1 = !tL1 }, { Text("l1") })
                    FilterChip(tL2, { tL2 = !tL2 }, { Text("l2") })
                }
            }
        },
        confirmButton = {
            TextButton(
                // No site trains nothing; the crate refuses it too.
                enabled = !noSite,
                onClick = {
                    onFit(
                        LoraFitSpec(
                            name = name.trim().ifBlank { defaultName },
                            rank = rank.roundToInt(),
                            epochs = epochs.roundToInt(),
                            windows = windows.roundToInt(),
                            targetHidden = tHidden,
                            targetL0 = tL0,
                            targetL1 = tL1,
                            targetL2 = tL2,
                            objective = objective,
                            kind = kind,
                        ),
                    )
                },
            ) { Text(stringResource(R.string.models_lora_fit)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.models_cancel)) } },
    )
}
