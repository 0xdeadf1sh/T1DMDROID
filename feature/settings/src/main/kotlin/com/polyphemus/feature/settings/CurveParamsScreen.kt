package com.polyphemus.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.polyphemus.core.design.LocalPolyphemusFonts
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.rememberHapticDetent
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.model.BezierCurve
import com.polyphemus.core.model.InsulinFamily
import com.polyphemus.core.model.InsulinPresetSpec
import com.polyphemus.ui.graph.CurveEditor
import com.polyphemus.ui.graph.CurvePreview
import kotlin.math.roundToInt

/** The clinical insulin preset is not chosen here; the insulin panel picks it per dose. */
data class CurveParams(
    val insulinPresets: List<InsulinPresetSpec>,
    val carbHighGiK: Double,
    val carbHighGiTheta: Double,
    val carbLowGiK: Double,
    val carbLowGiTheta: Double,
    /** Fixed by SPEC §5. */
    val exerciseK: Double,
    val exerciseTheta: Double,
)

@Composable
fun CurveParamsScreen(
    params: CurveParams,
    carbCurve: BezierCurve,
    insulinCurve: BezierCurve,
    onSaveCarbCurve: (BezierCurve) -> Unit,
    onSaveInsulinCurve: (BezierCurve) -> Unit,
    exerciseCarbEquivPerMin: Double,
    exerciseCarbEquivRange: ClosedFloatingPointRange<Double>,
    onSetExerciseCarbEquivPerMin: (Double) -> Unit,
) {
    SettingsScaffold(SettingsScreenKey.CURVES) {
        SettingsNote(R.string.settings_curves_note_intro)

        SettingsSectionHeader(curveCarbBezier.section)
        SettingsNote(R.string.settings_curves_note_carb)
        SettingsAnchor(curveCarbBezier) {
            BezierDesigner(carbCurve, defaultDurationMin = 180.0, onSave = onSaveCarbCurve)
        }

        SettingsSectionHeader(curveInsulinBezier.section)
        SettingsNote(R.string.settings_curves_note_insulin)
        SettingsAnchor(curveInsulinBezier) {
            BezierDesigner(insulinCurve, defaultDurationMin = 300.0, onSave = onSaveInsulinCurve)
        }

        SettingsSectionHeader(R.string.settings_curves_sec_rapid)
        params.insulinPresets.filter { it.family == InsulinFamily.RapidGamma }.forEach {
            Kv(
                it.label,
                stringResource(
                    R.string.settings_curves_rapid_params,
                    "%.2f".format(it.gammaK),
                    "%.0f".format(it.gammaTheta),
                    "%.1f".format(it.diaBaseHours),
                ),
            )
        }

        SettingsSectionHeader(R.string.settings_curves_sec_basal)
        params.insulinPresets.filter { it.family == InsulinFamily.BasalBateman }.forEach {
            Kv(
                it.label,
                stringResource(
                    R.string.settings_curves_basal_params,
                    "%.3f".format(it.kaPerHour),
                    "%.4f".format(it.kePerHour),
                    "%.0f".format(it.actionMin / 60.0),
                ),
            )
        }

        SettingsSectionHeader(R.string.settings_curves_sec_carb_preset)
        SettingsNote(R.string.settings_curves_note_gi)
        Kv(stringResource(R.string.settings_curves_high_gi), "%.1f / %.0f".format(params.carbHighGiK, params.carbHighGiTheta))
        Kv(stringResource(R.string.settings_curves_low_gi), "%.1f / %.0f".format(params.carbLowGiK, params.carbLowGiTheta))

        SettingsSectionHeader(curveExerciseCarbEquiv.section)
        SettingsAnchor(curveExerciseCarbEquiv) {
            CarbEquivSlider(exerciseCarbEquivPerMin, exerciseCarbEquivRange, onSetExerciseCarbEquivPerMin)
        }
        Kv(stringResource(R.string.settings_curves_shape), "%.1f / %.0f".format(params.exerciseK, params.exerciseTheta))
    }
}

/** g/min, committed on release not per sample (kv-backed). [range] matches the writer's clamp. */
@Composable
private fun CarbEquivSlider(
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    onSet: (Double) -> Unit,
) {
    // Keyed on `value`: it arrives from a cold flow; unkeyed strands the thumb on the placeholder.
    var draft by remember(value) { mutableFloatStateOf(value.toFloat()) }
    val steps = ((range.endInclusive - range.start) / GRAIN).roundToInt()
    val detent = rememberHapticDetent()
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(curveExerciseCarbEquiv.label), style = MaterialTheme.typography.bodyMedium)
            Text(
                "%.1f g/min".format(draft),
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = LocalPolyphemusFonts.current.mono,
            )
        }
        Slider(
            value = draft,
            onValueChange = { raw ->
                // Snap to the printed grain so thumb and read-out cannot disagree.
                val stop = (raw / GRAIN).roundToInt()
                detent.at(stop)
                draft = stop * GRAIN
            },
            onValueChangeFinished = { onSet(draft.toDouble()) },
            valueRange = range.start.toFloat()..range.endInclusive.toFloat(),
            steps = (steps - 1).coerceAtLeast(0),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Matches the read-out's printed resolution. */
private const val GRAIN = 0.1f

@Composable
private fun BezierDesigner(initial: BezierCurve, defaultDurationMin: Double, onSave: (BezierCurve) -> Unit) {
    var resetKey by remember { mutableIntStateOf(0) }
    var draft by remember(resetKey) { mutableStateOf(initial) }
    val haptics = rememberPolyphemusHaptics()
    CurveEditor(curve = draft, onChange = { draft = it }, resetKey = resetKey)
    val sampled = draft.sampleNormalized(1.0)
    val degenerate = sampled.all { it <= 0.0 }
    CurvePreview(values = sampled, height = 100.dp, modifier = Modifier.padding(top = 4.dp))
    val peak = sampled.indices.maxByOrNull { sampled[it] } ?: 0
    Text(
        stringResource(R.string.settings_curves_peak, (peak + 1) * 5, "%.0f".format(draft.durationMin)),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontFamily = LocalPolyphemusFonts.current.mono,
    )
    androidx.compose.runtime.LaunchedEffect(degenerate) {
        if (degenerate) haptics.perform(HapticEvent.Warn)
    }
    if (degenerate) {
        Text(
            stringResource(R.string.settings_curves_degenerate),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = { haptics.perform(HapticEvent.Confirm); onSave(draft) },
            enabled = !degenerate,
        ) { Text(stringResource(R.string.settings_curves_save)) }
        OutlinedButton(
            onClick = {
                haptics.perform(HapticEvent.Reject)
                draft = BezierCurve.default(defaultDurationMin)
                resetKey++
            },
        ) { Text(stringResource(R.string.settings_curves_reset)) }
    }
}

@Composable
private fun Kv(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(k, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(v, style = MaterialTheme.typography.bodyMedium, fontFamily = LocalPolyphemusFonts.current.mono)
    }
}

private val curveCarbBezier = SettingsKnob(
    id = "curves.carb_bezier",
    screen = SettingsScreenKey.CURVES,
    section = R.string.settings_curves_sec_carb_bezier,
    label = R.string.settings_curves_carb_bezier_label,
    subtitle = R.string.settings_curves_carb_bezier_sub,
    synonyms = listOf(
        "carb", "carbs", "carbohydrate", "meal", "appearance", "ra", "absorption", "bezier",
        "curve", "designer", "custom curve", "gi", "glycemic index", "gamma", "draw", "shape",
    ),
)

private val curveInsulinBezier = SettingsKnob(
    id = "curves.insulin_bezier",
    screen = SettingsScreenKey.CURVES,
    section = R.string.settings_curves_sec_insulin_bezier,
    label = R.string.settings_curves_insulin_bezier_label,
    subtitle = R.string.settings_curves_insulin_bezier_sub,
    synonyms = listOf(
        "insulin", "action", "pk", "bezier", "curve", "designer", "custom curve", "iob",
        "pharmacokinetics", "draw", "shape", "duration", "peak",
    ),
)

private val curveExerciseCarbEquiv = SettingsKnob(
    id = "curves.exercise_carb_equiv",
    screen = SettingsScreenKey.CURVES,
    section = R.string.settings_curves_sec_exercise,
    label = R.string.settings_curves_carb_equiv_label,
    subtitle = R.string.settings_curves_carb_equiv_sub,
    synonyms = listOf(
        "exercise", "workout", "walk", "run", "activity", "disposal", "glucose disposal",
        "carb equivalent", "carbohydrate equivalent", "g/min", "grams per minute", "gamma", "curve",
        "bout",
    ),
    // Not "sensitivity": §5 keeps the post-exercise sensitivity boost a separate mechanism.
)

internal val settingsCurveKnobs = listOf(
    curveCarbBezier,
    curveInsulinBezier,
    curveExerciseCarbEquiv,
)
