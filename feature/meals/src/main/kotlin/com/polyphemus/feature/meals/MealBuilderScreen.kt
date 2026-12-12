package com.polyphemus.feature.meals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.ConfirmLogDialog
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.PendingLog
import com.polyphemus.core.design.decimalFieldText
import com.polyphemus.core.design.fadingEdges
import com.polyphemus.core.design.hapticClickable
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.design.verticalScrollbar
import com.polyphemus.core.model.Food
import com.polyphemus.core.model.MealComponent
import com.polyphemus.core.model.BezierCurve
import com.polyphemus.core.model.ResolvedMealCurve
import com.polyphemus.core.model.SavedMeal
import com.polyphemus.core.model.mealMacrosOf
import com.polyphemus.core.design.MacroFields
import com.polyphemus.core.design.rememberMacroDraft
import androidx.compose.runtime.mutableIntStateOf
import com.polyphemus.ui.graph.CurveEditor

@Composable
fun MealBuilderScreen(
    savedMeals: List<SavedMeal>,
    customFoods: List<Food>,
    onSearch: suspend (String) -> List<Food>,
    onResolve: suspend (List<MealComponent>) -> ResolvedMealCurve,
    onLogMeal: (List<MealComponent>) -> Unit,
    onSaveMeal: (String, List<MealComponent>) -> Unit,
    onSaveFood: (Food) -> Unit,
    onEditMeal: (Long) -> Unit,
    onEditFood: (Long) -> Unit,
    onDeleteMeal: (Long) -> Unit,
    onDeleteFood: (Long) -> Unit,
) {
    val draft = rememberMealDraft()
    val scroll = rememberScrollState()

    Column(
        Modifier.fillMaxSize().verticalScrollbar(scroll).fadingEdges(scroll).verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BuilderSummary(
            draft = draft,
            onResolve = onResolve,
            onLogMeal = onLogMeal,
            onSaveMeal = onSaveMeal,
        )
        HorizontalDivider()
        FoodSearch(onSearch) { food, grams -> draft.add(food.toComponentUi(grams)) }
        HorizontalDivider()
        SavedMeals(
            savedMeals = savedMeals,
            onLoad = { meal -> draft.replaceAll(meal.components) },
            onEdit = onEditMeal,
            onDelete = onDeleteMeal,
        )
        HorizontalDivider()
        FoodBuilder(customFoods, onSaveFood, onEditFood, onDeleteFood)
    }
}

@Composable
private fun BuilderSummary(
    draft: MealDraft,
    onResolve: suspend (List<MealComponent>) -> ResolvedMealCurve,
    onLogMeal: (List<MealComponent>) -> Unit,
    onSaveMeal: (String, List<MealComponent>) -> Unit,
) {
    val resolved = resolvedCurve(draft.components, onResolve)
    var pending by remember { mutableStateOf<PendingLog.Meal?>(null) }
    var justLoggedCarbs by rememberSaveable { mutableStateOf<Double?>(null) }
    var mealName by rememberSaveable { mutableStateOf("") }
    val isEmpty = draft.isEmpty
    val haptics = rememberPolyphemusHaptics()
    LaunchedEffect(isEmpty) { if (!isEmpty) justLoggedCarbs = null }

    if (isEmpty) {
        justLoggedCarbs?.let {
            Text(
                stringResource(R.string.meals_logged_carbs, "%.0f".format(it)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            stringResource(R.string.meals_search_below),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
        )
        return
    }

    ComponentRows(draft)
    ResolvedCurveSummary(resolved)
    MacroSummary(mealMacrosOf(draft.components))

    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = {
                haptics.perform(HapticEvent.Tap)
                pending = PendingLog.Meal(
                    grams = resolved.totalCarbs,
                    gi = null, // a combined Ra curve, not one GI
                    detail = draft.components.joinToString(", ") { "${it.name} ${it.grams.toInt()} g" },
                )
            },
            enabled = resolved.totalCarbs > 0.0,
        ) {
            Text(stringResource(R.string.meals_log_meal))
        }
        OutlinedButton(
            onClick = { haptics.perform(HapticEvent.Reject); draft.clear() },
        ) { Text(stringResource(R.string.meals_clear)) }
    }
    pending?.let { p ->
        ConfirmLogDialog(
            pending = p,
            onConfirm = {
                onLogMeal(draft.snapshot())
                draft.clear()
                justLoggedCarbs = p.grams
                pending = null
            },
            onDismiss = { pending = null },
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = mealName,
            onValueChange = { mealName = it },
            label = { Text(stringResource(R.string.meals_save_as)) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        val defaultName = stringResource(R.string.meals_default_name)
        TextButton(
            onClick = {
                haptics.perform(HapticEvent.Confirm)
                onSaveMeal(mealName.ifBlank { defaultName }, draft.snapshot())
                mealName = ""
            },
        ) { Text(stringResource(R.string.meals_save)) }
    }
}

@Composable
private fun SavedMeals(
    savedMeals: List<SavedMeal>,
    onLoad: (SavedMeal) -> Unit,
    onEdit: (Long) -> Unit,
    onDelete: (Long) -> Unit,
) {
    Text(stringResource(R.string.meals_saved_meals), style = MaterialTheme.typography.titleMedium)
    if (savedMeals.isEmpty()) {
        Text(
            stringResource(R.string.meals_none_yet),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
        )
        return
    }
    Text(
        stringResource(R.string.meals_tap_loads_copy),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
    )
    savedMeals.forEach { meal ->
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).hapticClickable(HapticEvent.Confirm) { onLoad(meal) }) {
                Text(meal.name, style = MaterialTheme.typography.bodyMedium)
                Text(
                    pluralStringResource(
                        R.plurals.meals_items_summary,
                        meal.components.size,
                        meal.components.size,
                        "%.0f".format(meal.totalCarbs),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
            }
            RowActions(onEdit = { onEdit(meal.id) }, onDelete = { onDelete(meal.id) })
        }
    }
}

@Composable
private fun FoodBuilder(
    customFoods: List<Food>,
    onSaveFood: (Food) -> Unit,
    onEditFood: (Long) -> Unit,
    onDeleteFood: (Long) -> Unit,
) {
    // Saveable: an editor route opened from a row below displaces this composition mid-draft.
    var name by rememberSaveable { mutableStateOf("") }
    var carbsText by rememberSaveable { mutableStateOf("") }
    var giText by rememberSaveable { mutableStateOf("") }
    var useCustomCurve by rememberSaveable { mutableStateOf(false) }
    var curve by rememberSaveable(stateSaver = BezierCurveSaver) {
        mutableStateOf(BezierCurve.default(180.0))
    }
    var macroKey by rememberSaveable { mutableIntStateOf(0) }
    val macros = rememberMacroDraft(key = macroKey)
    val haptics = rememberPolyphemusHaptics()

    Text(stringResource(R.string.meals_add_custom_food), style = MaterialTheme.typography.titleMedium)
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
    MacroFields(macros, carbsText.toDoubleOrNull())
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = useCustomCurve, onCheckedChange = { on -> haptics.toggled(on); useCustomCurve = on })
        Text(
            stringResource(R.string.meals_draw_custom_curve),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
    val curveDegenerate = useCustomCurve && curve.isDegenerate()
    LaunchedEffect(curveDegenerate) { if (curveDegenerate) haptics.perform(HapticEvent.Warn) }
    if (useCustomCurve) {
        CurveEditor(curve = curve, onChange = { curve = it })
        if (curveDegenerate) {
            Text(
                stringResource(R.string.meals_flat_curve),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
    Button(
        onClick = {
            haptics.perform(HapticEvent.Confirm)
            val carbs = carbsText.toDoubleOrNull()
            if (name.isNotBlank() && carbs != null) {
                val m = macros.value(carbs)
                onSaveFood(
                    Food(
                        id = 0L, name = name.trim(), brand = null, carbsPer100g = carbs,
                        giOrNull = giText.toDoubleOrNull(), category = "Custom", source = "user",
                        custom = true,
                        customCurve = if (useCustomCurve) curve.sampleNormalized(1.0) else null,
                        proteinPer100g = m.proteinG, fatPer100g = m.fatG, kcalPer100g = m.kcal,
                    ),
                )
                name = ""; carbsText = ""; giText = ""; useCustomCurve = false; macroKey++
            }
        },
        enabled = name.isNotBlank() && carbsText.toDoubleOrNull() != null && !curveDegenerate &&
            macros.valid(carbsText.toDoubleOrNull()),
    ) { Text(stringResource(R.string.meals_save_food)) }

    if (customFoods.isNotEmpty()) {
        Text(stringResource(R.string.meals_your_foods), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
        customFoods.forEach { f ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(foodLabel(f), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        foodFacts(f),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    )
                }
                RowActions(onEdit = { onEditFood(f.id) }, onDelete = { onDeleteFood(f.id) })
            }
        }
    }
}
