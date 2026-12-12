package com.polyphemus.feature.meals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.decimalFieldText
import com.polyphemus.core.design.fadingEdges
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.design.verticalScrollbar
import com.polyphemus.core.model.BezierCurve
import com.polyphemus.core.model.Food
import com.polyphemus.ui.graph.CurveEditor
import com.polyphemus.ui.graph.CurvePreview
import java.util.Locale
import com.polyphemus.core.design.MacroFields
import com.polyphemus.core.design.rememberMacroDraft
import com.polyphemus.core.model.MealMacros

/** Edits the dictionary row only; a stored curve is kept verbatim or redrawn, never nudged. */
@Composable
fun FoodEditorScreen(
    food: Food,
    onSave: (Food) -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    var name by remember(food.id) { mutableStateOf(food.name) }
    var carbsText by remember(food.id) { mutableStateOf(numText(food.carbsPer100g)) }
    var giText by remember(food.id) {
        mutableStateOf(food.giOrNull?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "")
    }
    var useCurve by remember(food.id) { mutableStateOf(food.customCurve != null) }
    // Null while the stored shape is kept verbatim; non-null once redrawn.
    var drawn by remember(food.id) {
        mutableStateOf(if (food.customCurve == null) BezierCurve.default(180.0) else null)
    }
    val macros = rememberMacroDraft(MealMacros(food.proteinPer100g, food.fatPer100g, food.kcalPer100g), food.id)
    val haptics = rememberPolyphemusHaptics()
    val scroll = rememberScrollState()

    val carbs = carbsText.toDoubleOrNull()
    val degenerate = useCurve && drawn?.isDegenerate() == true
    LaunchedEffect(degenerate) { if (degenerate) haptics.perform(HapticEvent.Warn) }

    Column(
        Modifier.fillMaxSize().verticalScrollbar(scroll).fadingEdges(scroll).verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.meals_saved_keep_copy),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
        )
        OutlinedTextField(
            value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.meals_name)) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = carbsText,
                onValueChange = { carbsText = decimalFieldText(it) },
                label = { Text(stringResource(R.string.meals_carbs_per_100g)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true, modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = giText,
                onValueChange = { giText = it.filter { c -> c.isDigit() } },
                label = { Text(stringResource(R.string.meals_gi_optional)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true, modifier = Modifier.weight(1f),
            )
        }
        Text(stringResource(R.string.meals_per_100g), style = MaterialTheme.typography.labelSmall)
        MacroFields(macros, carbs)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = useCurve, onCheckedChange = { on -> haptics.toggled(on); useCurve = on })
            Text(
                stringResource(R.string.meals_custom_curve),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        if (useCurve) {
            val kept = drawn
            if (kept == null) {
                CurvePreview(values = food.customCurve.orEmpty())
                TextButton(
                    onClick = {
                        haptics.perform(HapticEvent.Tap)
                        drawn = BezierCurve.default((food.customCurve?.size ?: 36) * 5.0)
                    },
                ) { Text(stringResource(R.string.meals_redraw)) }
            } else {
                CurveEditor(curve = kept, onChange = { drawn = it })
                if (degenerate) {
                    Text(
                        stringResource(R.string.meals_flat_curve),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = {
                    haptics.perform(HapticEvent.Commit)
                    val shape = drawn
                    val m = macros.value(carbs)
                    onSave(
                        food.copy(
                            name = name.trim(),
                            carbsPer100g = carbs ?: food.carbsPer100g,
                            giOrNull = giText.toDoubleOrNull(),
                            customCurve = when {
                                !useCurve -> null
                                shape != null -> shape.sampleNormalized(1.0)
                                else -> food.customCurve
                            },
                            proteinPer100g = m.proteinG,
                            fatPer100g = m.fatG,
                            kcalPer100g = m.kcal,
                        ),
                    )
                },
                enabled = name.isNotBlank() && carbs != null && !degenerate && macros.valid(carbs),
            ) { Text(stringResource(R.string.meals_save)) }
            OutlinedButton(
                onClick = { haptics.perform(HapticEvent.Reject); onCancel() },
            ) { Text(stringResource(R.string.meals_cancel)) }
            TextButton(
                onClick = { haptics.perform(HapticEvent.Reject); onDelete() },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(R.string.meals_delete)) }
        }
    }
}

/** [Locale.ROOT]: the field is read back with `toDoubleOrNull`, which knows only `'.'`. */
private fun numText(v: Double): String =
    String.format(Locale.ROOT, "%.2f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }
