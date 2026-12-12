package com.polyphemus.core.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.polyphemus.core.model.Atwater
import com.polyphemus.core.model.MealMacros
import java.util.Locale

/** Optional protein, fat and kcal; until typed over, kcal holds the Atwater sum when it has one. */
@Stable
class MacroDraft(initial: MealMacros) {
    var protein by mutableStateOf(initial.proteinG?.let(::fmtMacro).orEmpty())
        private set
    var fat by mutableStateOf(initial.fatG?.let(::fmtMacro).orEmpty())
        private set
    private var kcalText by mutableStateOf(initial.kcal?.let(::fmtMacro).orEmpty())
    private var kcalTyped by mutableStateOf(initial.kcal != null)

    fun editProtein(raw: String) { protein = decimalFieldText(raw) }
    fun editFat(raw: String) { fat = decimalFieldText(raw) }
    fun editKcal(raw: String) {
        kcalText = decimalFieldText(raw)
        kcalTyped = true
    }

    fun kcalShown(carbsG: Double?): String =
        if (kcalTyped) kcalText else suggestedKcal(carbsG)?.let { "%.0f".format(Locale.ROOT, it) }.orEmpty()

    fun suggestedKcal(carbsG: Double?): Double? = Atwater.kcal(carbsG, protein.toDoubleOrNull(), fat.toDoubleOrNull())

    fun valid(carbsG: Double?): Boolean = listOf(protein, fat, kcalShown(carbsG)).all(::fieldOk)

    fun value(carbsG: Double?): MealMacros =
        MealMacros(protein.toDoubleOrNull(), fat.toDoubleOrNull(), kcalShown(carbsG).toDoubleOrNull())

    private fun fieldOk(text: String): Boolean = text.isBlank() || text.toDoubleOrNull() != null
}

/** Point decimal whatever the locale: the field parses with toDoubleOrNull. */
fun fmtMacro(v: Double): String =
    if (v == Math.rint(v) && !v.isInfinite()) v.toLong().toString() else "%.1f".format(Locale.ROOT, v)

@Composable
fun rememberMacroDraft(initial: MealMacros = MealMacros.NONE, key: Any? = Unit): MacroDraft =
    remember(key) { MacroDraft(initial) }

/** [carbsG] feeds only the kcal suggestion; per-100 g fields pass carbs per 100 g. */
@Composable
fun MacroFields(draft: MacroDraft, carbsG: Double?, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MacroField(draft.protein, draft::editProtein, stringResource(R.string.design_field_protein), Modifier.weight(1f))
        MacroField(draft.fat, draft::editFat, stringResource(R.string.design_field_fat), Modifier.weight(1f))
        MacroField(draft.kcalShown(carbsG), draft::editKcal, stringResource(R.string.design_field_kcal), Modifier.weight(1f))
    }
}

@Composable
private fun MacroField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, maxLines = 1) },
        singleLine = true,
        isError = value.isNotBlank() && value.toDoubleOrNull() == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier,
    )
}
