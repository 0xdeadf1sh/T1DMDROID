package com.polyphemus.feature.meals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.LocalPolyphemusFonts
import com.polyphemus.core.model.DailyMealTotal
import com.polyphemus.core.model.MealMacros
import com.polyphemus.core.model.PartialSum
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** "-" with no carrier; a sum over some of the day's meals names how many, e.g. "54 (2/3)". */
fun partialLabel(p: PartialSum?): String = when {
    p == null -> "-"
    p.complete -> "%.0f".format(Locale.ROOT, p.sum)
    else -> "%.0f (%d/%d)".format(Locale.ROOT, p.sum, p.counted, p.meals)
}

private val DAY = DateTimeFormatter.ofPattern("EEE d MMM")

/** Only the macros every component carries; nothing when none does. */
@Composable
internal fun MacroSummary(m: MealMacros) {
    if (m.isEmpty) return
    val parts = listOfNotNull(
        m.proteinG?.let { "${stringResource(R.string.meals_col_protein)} %.0f".format(Locale.ROOT, it) },
        m.fatG?.let { "${stringResource(R.string.meals_col_fat)} %.0f".format(Locale.ROOT, it) },
        m.kcal?.let { "kcal %.0f".format(Locale.ROOT, it) },
    )
    Text(parts.joinToString(" | "), style = MaterialTheme.typography.bodySmall)
}

/** Newest day first. */
@Composable
internal fun DailyTotals(totals: List<DailyMealTotal>) {
    val mono = LocalPolyphemusFonts.current.mono
    val style = MaterialTheme.typography.bodySmall.copy(fontFamily = mono)
    Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.meals_daily_totals), style = MaterialTheme.typography.labelMedium)
        TotalsRow(
            "",
            listOf(
                stringResource(R.string.meals_col_carbs),
                stringResource(R.string.meals_col_protein),
                stringResource(R.string.meals_col_fat),
                "kcal",
            ),
            style.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
        )
        totals.asReversed().forEach { t ->
            TotalsRow(
                LocalDate.ofEpochDay(t.epochDay).format(DAY),
                listOf("%.0f".format(Locale.ROOT, t.carbsG), partialLabel(t.proteinG), partialLabel(t.fatG), partialLabel(t.kcal)),
                style,
            )
        }
    }
}

@Composable
private fun TotalsRow(day: String, cells: List<String>, style: androidx.compose.ui.text.TextStyle) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(day, Modifier.weight(1.3f), style = style, maxLines = 1)
        cells.forEach { Text(it, Modifier.weight(1f), style = style, textAlign = TextAlign.End, maxLines = 1) }
    }
}
