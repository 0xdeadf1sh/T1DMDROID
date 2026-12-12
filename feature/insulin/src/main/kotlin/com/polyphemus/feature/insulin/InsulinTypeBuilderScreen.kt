package com.polyphemus.feature.insulin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.ConfirmLogDialog
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.PendingLog
import com.polyphemus.core.design.decimalFieldText
import com.polyphemus.core.design.fadingEdges
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.design.verticalScrollbar
import com.polyphemus.core.model.InsulinKind
import com.polyphemus.core.model.InsulinType
import com.polyphemus.core.model.BezierCurve
import com.polyphemus.ui.graph.CurveEditor
import com.polyphemus.ui.graph.CurvePreview

@Composable
fun InsulinTypeBuilderScreen(
    types: List<InsulinType>,
    onResolve: suspend (InsulinType, Double) -> List<Double>,
    maxActionMin: Long,
    onSaveType: (InsulinType) -> Unit,
    onDeleteType: (Long) -> Unit,
    onLogDose: (InsulinType, Double) -> Unit = { _, _ -> },
) {
    var selectedId by remember(types) { mutableStateOf(types.firstOrNull()?.id) }
    val selected = types.firstOrNull { it.id == selectedId } ?: types.firstOrNull()
    var unitsText by remember { mutableStateOf("") }
    val units = unitsText.toDoubleOrNull()
    val scroll = rememberScrollState()
    var pending by remember { mutableStateOf<Pair<InsulinType, PendingLog.Dose>?>(null) }
    val haptics = rememberPolyphemusHaptics()

    Column(
        Modifier.fillMaxSize().verticalScrollbar(scroll).fadingEdges(scroll).verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            types.forEach { t ->
                FilterChip(
                    selected = selected?.id == t.id,
                    onClick = { haptics.perform(HapticEvent.SegmentTick); selectedId = t.id },
                    label = { Text(if (t.builtin) t.name else "${t.name}*") },
                )
            }
        }

        selected?.let { type ->
            Text(
                stringResource(R.string.insulin_type_summary, kindLabel(type.kind), (type.durationMin / 60).toInt()) +
                    (type.customCurve?.let { stringResource(R.string.insulin_custom_curve_suffix) } ?: ""),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
            )
            OutlinedTextField(
                value = unitsText,
                onValueChange = { unitsText = decimalFieldText(it) },
                label = { Text(stringResource(R.string.insulin_trial_dose)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (units != null && units > 0.0) {
                Text(stringResource(R.string.insulin_pk_action), style = MaterialTheme.typography.labelMedium)
                val resolved by produceState<Pair<Pair<InsulinType, Double>, List<Double>>?>(null, type, units) {
                    value = (type to units) to runCatching { onResolve(type, units) }.getOrDefault(emptyList())
                }
                val curve = resolved?.second.orEmpty()
                CurvePreview(values = curve)
                Button(
                    onClick = {
                        haptics.perform(HapticEvent.Tap)
                        pending = type to PendingLog.Dose(units, type.kind, type.name)
                    },
                    enabled = resolved?.first == (type to units) && curve.isNotEmpty(),
                ) { Text(stringResource(R.string.insulin_log_dose)) }
            }
            if (!type.builtin) {
                TextButton(
                    onClick = { haptics.perform(HapticEvent.Reject); onDeleteType(type.id) },
                ) { Text(stringResource(R.string.insulin_delete_type)) }
            }
        }

        HorizontalDivider()
        CustomTypeBuilder(onResolve, maxActionMin, onSaveType)
    }

    pending?.let { (type, p) ->
        ConfirmLogDialog(
            pending = p,
            onConfirm = { onLogDose(type, p.units); unitsText = ""; pending = null },
            onDismiss = { pending = null },
        )
    }
}

@Composable
private fun CustomTypeBuilder(
    onResolve: suspend (InsulinType, Double) -> List<Double>,
    maxActionMin: Long,
    onSaveType: (InsulinType) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(InsulinKind.BOLUS) }
    var durText by remember { mutableStateOf("300") }
    var p1Text by remember { mutableStateOf("") } // k (bolus) or ka (basal)
    var p2Text by remember { mutableStateOf("") } // theta (bolus) or ke (basal)
    var drawCurve by remember { mutableStateOf(false) }
    var curve by remember { mutableStateOf(BezierCurve.default(300.0)) }
    val haptics = rememberPolyphemusHaptics()

    Text(stringResource(R.string.insulin_add_custom_type), style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(
        value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.insulin_name)) },
        singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = kind == InsulinKind.BOLUS,
            onClick = { haptics.perform(HapticEvent.SegmentTick); kind = InsulinKind.BOLUS },
            label = { Text(stringResource(R.string.insulin_bolus_gamma)) },
        )
        FilterChip(
            selected = kind == InsulinKind.BASAL,
            onClick = { haptics.perform(HapticEvent.SegmentTick); kind = InsulinKind.BASAL },
            label = { Text(stringResource(R.string.insulin_basal_bateman)) },
        )
    }
    OutlinedTextField(
        value = durText,
        onValueChange = { durText = it.filter { c -> c.isDigit() } },
        label = { Text(stringResource(R.string.insulin_duration_min)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = drawCurve, onCheckedChange = { on -> haptics.toggled(on); drawCurve = on })
        Text(
            stringResource(R.string.insulin_draw_custom_curve),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
    val curveDegenerate = drawCurve && curve.isDegenerate()
    LaunchedEffect(curveDegenerate) {
        if (curveDegenerate) haptics.perform(HapticEvent.Warn)
    }
    if (drawCurve) {
        CurveEditor(curve = curve, onChange = { curve = it }, resetKey = durText)
        if (curveDegenerate) {
            Text(
                stringResource(R.string.insulin_flat_curve),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = p1Text,
                onValueChange = { p1Text = decimalFieldText(it) },
                label = { Text(if (kind == InsulinKind.BOLUS) stringResource(R.string.insulin_shape_k) else "ka /h") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true, modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = p2Text,
                onValueChange = { p2Text = decimalFieldText(it) },
                label = { Text(if (kind == InsulinKind.BOLUS) stringResource(R.string.insulin_scale_theta) else "ke /h") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true, modifier = Modifier.weight(1f),
            )
        }
    }
    val dur = durText.toDoubleOrNull()
    val actionMin = if (drawCurve) curve.durationMin else dur
    val tooLong = actionMin != null && actionMin > maxActionMin
    val draft = if (dur == null || actionMin == null || tooLong) null else {
        val p1 = p1Text.toDoubleOrNull()
        val p2 = p2Text.toDoubleOrNull()
        InsulinType(
            id = 0L,
            name = "",
            kind = kind,
            durationMin = actionMin,
            k = if (!drawCurve && kind == InsulinKind.BOLUS) p1 else null,
            theta = if (!drawCurve && kind == InsulinKind.BOLUS) p2 else null,
            kaPerHour = if (!drawCurve && kind == InsulinKind.BASAL) p1 else null,
            kePerHour = if (!drawCurve && kind == InsulinKind.BASAL) p2 else null,
            customCurve = if (drawCurve) curve.sampleNormalized(1.0) else null,
            builtin = false,
        )
    }
    val verdict by produceState<Pair<InsulinType, Boolean>?>(null, draft) {
        value = draft?.let { d -> d to runCatching { onResolve(d, 1.0) }.getOrDefault(emptyList()).isNotEmpty() }
    }
    val encodes = verdict?.takeIf { it.first == draft }?.second
    if (tooLong) {
        Text(
            stringResource(R.string.insulin_max_action, maxActionMin / 60),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    } else if (!drawCurve && encodes == false) {
        Text(
            stringResource(R.string.insulin_encodes_none),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    Button(
        onClick = {
            val type = draft ?: return@Button
            haptics.perform(HapticEvent.Confirm)
            onSaveType(type.copy(name = name.trim()))
            name = ""; p1Text = ""; p2Text = ""; drawCurve = false
        },
        enabled = name.isNotBlank() && !curveDegenerate && encodes == true,
    ) { Text(stringResource(R.string.insulin_save_type)) }
}

@Composable
private fun kindLabel(kind: InsulinKind): String = stringResource(
    if (kind == InsulinKind.BOLUS) R.string.insulin_kind_rapid_bolus else R.string.insulin_kind_long_basal,
)
