package com.t1dm.feature.meals

import android.net.Uri
import com.t1dm.core.model.MealPhotoResult
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.text.KeyboardOptions
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.t1dm.core.design.ConfirmLogDialog
import com.t1dm.core.design.CurveSparkline
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.IobCobLine
import com.t1dm.core.design.PendingLog
import com.t1dm.core.design.decimalFieldText
import com.t1dm.core.design.fadingEdges
import com.t1dm.core.design.hapticClickable
import com.t1dm.core.design.rememberHapticDetent
import com.t1dm.core.design.rememberT1dmHaptics
import com.t1dm.core.design.verticalScrollbar
import androidx.compose.runtime.mutableIntStateOf
import com.t1dm.core.design.MacroFields
import com.t1dm.core.design.rememberMacroDraft
import com.t1dm.core.model.DailyMealTotal
import com.t1dm.core.model.Food
import com.t1dm.core.model.GiChip
import com.t1dm.core.model.MealMacros
import com.t1dm.core.model.IobCobReadout
import com.t1dm.core.model.RecentMeal
import com.t1dm.core.model.SensitivityEstimate
import com.t1dm.core.model.UnitSpace
import kotlin.math.roundToInt

@StringRes
private fun giChipRes(chip: GiChip): Int = when (chip) {
    GiChip.JUICE -> R.string.meals_gi_juice
    GiChip.WHITE_BREAD -> R.string.meals_gi_white_bread
    GiChip.RICE -> R.string.meals_gi_rice
    GiChip.MIXED -> R.string.meals_gi_mixed
    GiChip.PASTA -> R.string.meals_gi_pasta
}

@Composable
private fun GiFoodSearch(onSearch: suspend (String) -> List<Food>, onPick: (Double) -> Unit) {
    var query by remember { mutableStateOf("") }
    val results by produceState(emptyList<Food>(), query) { value = onSearch(query) }
    val focus = LocalFocusManager.current

    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        label = { Text(stringResource(R.string.meals_search_foods)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    if (query.isBlank()) return
    results.forEach { food ->
        val foodGi = food.giOrNull ?: return@forEach
        Row(
            Modifier
                .fillMaxWidth()
                .hapticClickable(HapticEvent.SegmentTick) {
                    onPick(foodGi)
                    query = ""
                    focus.clearFocus()
                }
                .padding(vertical = 8.dp, horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(foodLabel(food), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text("GI ${foodGi.roundToInt()}", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

// 5–120 g in 5 g steps ⇒ 24 stops ⇒ 22 interior Slider steps.
private const val CARB_MIN = 5.0
private const val CARB_MAX = 120.0
private const val CARB_STEPS = 22

/** Owns the one vertical scroll incl. footer: sibling after this gets maxHeight=0, silently. */
@Composable
fun MealsScreen(
    iobCob: IobCobReadout? = null,
    // Display-only: nothing on this screen may act on it.
    sensitivity: SensitivityEstimate? = null,
    unit: UnitSpace = UnitSpace.MgDl,
    recentMeals: List<RecentMeal> = emptyList(),
    previewCurve: (suspend (grams: Double, gi: Double) -> DoubleArray)? = null,
    onSearchFoods: (suspend (String) -> List<Food>)? = null,
    onLogMeal: (grams: Double, gi: Double, note: String?, macros: MealMacros) -> Unit = { _, _, _, _ -> },
    dailyTotals: List<DailyMealTotal> = emptyList(),
    onAnalyzePhoto: (suspend (Uri) -> MealPhotoResult)? = null,
    newPhotoUri: () -> Uri = { Uri.EMPTY },
    onReleasePhotoModels: () -> Unit = {},
    footer: @Composable ColumnScope.() -> Unit = {},
) {
    var gramsText by remember { mutableStateOf("") }
    var noteText by remember { mutableStateOf("") }
    var gi by remember { mutableFloatStateOf(GiChip.MIXED.gi.toFloat()) }
    val grams = gramsText.toDoubleOrNull()
    val scroll = rememberScrollState()
    var pending by remember { mutableStateOf<PendingLog.Meal?>(null) }
    var pendingMacros by remember { mutableStateOf(MealMacros.NONE) }
    var macroKey by remember { mutableIntStateOf(0) }
    val macros = rememberMacroDraft(key = macroKey)
    val haptics = rememberT1dmHaptics()
    // Keyed on the 5 g stop from the drag alone; on `grams` it would buzz once per keystroke.
    val gramsDetent = rememberHapticDetent()
    val giDetent = rememberHapticDetent(HapticEvent.ScrubTick)
    val gramsGlow = rememberModelGlow()
    val giGlow = rememberModelGlow()

    Column(
        Modifier.fillMaxSize().verticalScrollbar(scroll).fadingEdges(scroll).verticalScroll(scroll)
            .padding(16.dp),
    ) {
        iobCob?.let { IobCobLine(it, sensitivity, unit) }

        OutlinedTextField(
            value = gramsText,
            onValueChange = { gramsGlow.stop(); gramsText = decimalFieldText(it) },
            label = { Text(stringResource(R.string.meals_carbs_g)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp).modelGlow(gramsGlow),
        )
        Slider(
            value = (grams ?: CARB_MIN).coerceIn(CARB_MIN, CARB_MAX).toFloat(),
            onValueChange = {
                gramsGlow.stop()
                gramsDetent.at(it.roundToInt())
                gramsText = it.roundToInt().toString()
            },
            valueRange = CARB_MIN.toFloat()..CARB_MAX.toFloat(),
            steps = CARB_STEPS,
            modifier = Modifier.padding(top = 8.dp).modelGlow(gramsGlow),
        )
        if (onAnalyzePhoto != null) {
            MealPhotoRow(onAnalyzePhoto, newPhotoUri, onReleasePhotoModels) { g, photoGi ->
                gramsText = g.roundToInt().coerceAtLeast(1).toString()
                gramsGlow.fire()
                photoGi?.let {
                    gi = it.roundToInt().coerceIn(0, 100).toFloat()
                    giGlow.fire()
                }
            }
        }

        if (recentMeals.isNotEmpty()) {
            Text(
                stringResource(R.string.meals_recent),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                recentMeals.forEach { m ->
                    AssistChip(
                        onClick = {
                            haptics.perform(HapticEvent.Tap)
                            gramsGlow.stop()
                            giGlow.stop()
                            gramsText = m.grams.toInt().toString()
                            gi = m.gi.roundToInt().toFloat()
                        },
                        label = { Text("${m.grams.toInt()} g | GI ${m.gi.toInt()}") },
                        colors = AssistChipDefaults.assistChipColors(),
                    )
                }
            }
        }

        Text(
            "GI ${gi.toInt()}",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 16.dp).modelGlow(giGlow),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GiChip.entries.forEach { chip ->
                FilterChip(
                    selected = gi.toInt() == chip.gi.toInt(),
                    onClick = { haptics.perform(HapticEvent.SegmentTick); giGlow.stop(); gi = chip.gi.toFloat() },
                    label = { Text(stringResource(giChipRes(chip))) },
                )
            }
        }
        // Whole points: raw float logged GI 54.317, read back "GI 54.3". Haptic: 1 tick/5 pts.
        Slider(
            value = gi,
            onValueChange = { giGlow.stop(); giDetent.at((it / 5f).roundToInt()); gi = it.roundToInt().toFloat() },
            valueRange = 0f..100f,
            modifier = Modifier.padding(top = 8.dp).modelGlow(giGlow),
        )
        if (onSearchFoods != null) {
            // carbGammaForGi clamps to 0..100 too, so the curve is unchanged.
            GiFoodSearch(onSearchFoods) { giGlow.stop(); gi = it.roundToInt().coerceIn(0, 100).toFloat() }
        }

        if (previewCurve != null && grams != null && grams > 0.0) {
            Text(
                stringResource(R.string.meals_appearance),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
            val curve by produceState(DoubleArray(0), grams, gi) {
                value = runCatching { previewCurve(grams, gi.toDouble()) }.getOrDefault(DoubleArray(0))
            }
            CurveSparkline(curve, MaterialTheme.colorScheme.secondary)
        }

        OutlinedTextField(
            value = noteText,
            onValueChange = { noteText = it },
            label = { Text(stringResource(com.t1dm.core.design.R.string.design_field_note)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        )
        MacroFields(macros, grams, Modifier.padding(top = 8.dp))

        Button(
            onClick = {
                haptics.perform(HapticEvent.Tap)
                grams?.let {
                    pendingMacros = macros.value(it)
                    pending = PendingLog.Meal(
                        grams = it,
                        gi = gi.toDouble(),
                        note = noteText.trim().takeIf { t -> t.isNotEmpty() },
                    )
                }
            },
            enabled = grams != null && grams > 0.0 && macros.valid(grams),
            modifier = Modifier.padding(top = 16.dp),
        ) { Text(stringResource(R.string.meals_log_meal)) }

        if (dailyTotals.isNotEmpty()) DailyTotals(dailyTotals)

        footer()
    }

    pending?.let { p ->
        ConfirmLogDialog(
            pending = p,
            onConfirm = {
                onLogMeal(p.grams, p.gi ?: GiChip.MIXED.gi, p.note, pendingMacros)
                gramsText = ""
                noteText = ""
                macroKey++
                pending = null
            },
            onDismiss = { pending = null },
        )
    }
}
