package com.polyphemus.ui.graph

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

/** Chrome words resolved per locale in composition; draw code reads these, never resources. */
@Immutable
data class GraphText(
    val carb: String,
    val ins: String,
    val exr: String,
    val steps: String,
    val local: String,
    val model: String,
    val legendSmoothed: String,
    val legendRaw: String,
    val modelTag: String,
    val modelNa: String,
    /** Month, day, ordinal suffix, weekday. */
    val axisDate: String,
    /** Suffixes for 1st, 2nd, 3rd and every other day, in that order. */
    val ordinals: List<String>,
    val locale: Locale,
) {
    val scrubLabels: List<String> get() = listOf("BG", carb, ins, exr, steps, local, model)

    /** The teens take the fourth suffix whatever their last digit claims. */
    fun ordinal(day: Int): String = when {
        day / 10 == 1 -> ordinals[3]
        day % 10 == 1 -> ordinals[0]
        day % 10 == 2 -> ordinals[1]
        day % 10 == 3 -> ordinals[2]
        else -> ordinals[3]
    }
}

@Composable
fun rememberGraphText(): GraphText {
    val conf = LocalConfiguration.current
    val res = LocalContext.current.resources
    return remember(conf, res) {
        GraphText(
            carb = res.getString(R.string.graph_carb),
            ins = res.getString(R.string.graph_ins),
            exr = res.getString(R.string.graph_exr),
            steps = res.getString(R.string.graph_steps),
            local = res.getString(R.string.graph_local),
            model = res.getString(R.string.graph_model),
            legendSmoothed = res.getString(R.string.graph_legend_smoothed),
            legendRaw = res.getString(R.string.graph_legend_raw),
            modelTag = res.getString(R.string.graph_model_tag),
            modelNa = res.getString(R.string.graph_model_na),
            axisDate = res.getString(R.string.graph_axis_date),
            ordinals = listOf(
                res.getString(R.string.graph_ordinal_1),
                res.getString(R.string.graph_ordinal_2),
                res.getString(R.string.graph_ordinal_3),
                res.getString(R.string.graph_ordinal_n),
            ),
            locale = res.configuration.locales[0],
        )
    }
}
