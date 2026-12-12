package com.polyphemus.feature.settings

import androidx.compose.runtime.Composable

/** Thresholds unbounded, an enabled rail fails closed on bad input; objective is an opaque key. */
@Composable
fun CalculatorSettingsScreen(
    objectiveOptions: List<Pair<String, String>>,
    objective: String,
    targetLow: Double,
    targetHigh: Double,
    targetMid: Double,
    hypoWeight: Double,
    hyperWeight: Double,
    predictedLow: Double,
    iobCeiling: Double,
    gridMaxU: Double,
    gridStepU: Double,
    railPredictedLow: Boolean,
    railIobCeiling: Boolean,
    railConfirm: Boolean,
    railHypoTreatment: Boolean,
    onSetObjective: (String) -> Unit,
    onSetTarget: (low: Double, high: Double, mid: Double) -> Unit,
    onSetAsymmetry: (hypo: Double, hyper: Double) -> Unit,
    onSetPredictedLow: (Double) -> Unit,
    onSetIobCeiling: (Double) -> Unit,
    onSetGrid: (maxU: Double, stepU: Double) -> Unit,
    onSetRailPredictedLow: (Boolean) -> Unit,
    onSetRailIobCeiling: (Boolean) -> Unit,
    onSetRailConfirm: (Boolean) -> Unit,
    onSetRailHypoTreatment: (Boolean) -> Unit,
) {
    SettingsScaffold(SettingsScreenKey.CALCULATOR) {
        SettingsSectionHeader(calcObjective.section)
        ChipPicker(calcObjective, objectiveOptions, objective) { onSetObjective(it) }

        SettingsSectionHeader(TARGET_SECTION)
        DoubleStepper(calcTargetLow, targetLow, "mg/dL", step = 5.0, min = 0.0) { onSetTarget(it, targetHigh, targetMid) }
        DoubleStepper(calcTargetHigh, targetHigh, "mg/dL", step = 5.0, min = 0.0) { onSetTarget(targetLow, it, targetMid) }
        DoubleStepper(calcAimPoint, targetMid, "mg/dL", step = 5.0, min = 0.0) { onSetTarget(targetLow, targetHigh, it) }

        SettingsSectionHeader(ASYMMETRY_SECTION)
        SettingsNote(R.string.settings_calc_note_asymmetry)
        DoubleStepper(calcHypoWeight, hypoWeight, "x", step = 0.5, min = 0.0) { onSetAsymmetry(it, hyperWeight) }
        DoubleStepper(calcHyperWeight, hyperWeight, "x", step = 0.5, min = 0.0) { onSetAsymmetry(hypoWeight, it) }

        SettingsSectionHeader(GRID_SECTION)
        DoubleStepper(calcGridMax, gridMaxU, "U", step = 0.5, min = 0.0) { onSetGrid(it, gridStepU) }
        DoubleStepper(calcGridStep, gridStepU, "U", step = 0.1, min = 0.1) { onSetGrid(gridMaxU, it) }

        SettingsSectionHeader(RAILS_SECTION)
        ToggleRow(calcRailPredictedLow, railPredictedLow) { onSetRailPredictedLow(it) }
        DoubleStepper(calcPredictedLowFloor, predictedLow, "mg/dL", step = 5.0, min = 0.0) { onSetPredictedLow(it) }
        ToggleRow(calcRailIobCeiling, railIobCeiling) { onSetRailIobCeiling(it) }
        DoubleStepper(calcIobCeiling, iobCeiling, "U", step = 0.5, min = 0.0) { onSetIobCeiling(it) }
        ToggleRow(calcRailConfirm, railConfirm) { onSetRailConfirm(it) }
        ToggleRow(calcRailHypoTreatment, railHypoTreatment) { onSetRailHypoTreatment(it) }
    }
}

private val TARGET_SECTION = R.string.settings_calc_sec_target
private val ASYMMETRY_SECTION = R.string.settings_calc_sec_asymmetry
private val GRID_SECTION = R.string.settings_calc_sec_grid
private val RAILS_SECTION = R.string.settings_calc_sec_rails

private val calcObjective = SettingsKnob(
    id = "calc.objective",
    screen = SettingsScreenKey.CALCULATOR,
    section = R.string.settings_calc_sec_objective,
    label = R.string.settings_calc_objective_label,
    subtitle = R.string.settings_calc_objective_sub,
    synonyms = listOf(
        "objective", "score", "scoring", "risk", "kovatchev", "cost", "criterion", "optimise",
        "optimize", "time out of range", "tor", "hit target", "goal", "strategy",
    ),
)

private val calcTargetLow = SettingsKnob(
    id = "calc.target_low",
    screen = SettingsScreenKey.CALCULATOR,
    section = TARGET_SECTION,
    label = R.string.settings_calc_target_low_label,
    subtitle = R.string.settings_calc_target_low_sub,
    synonyms = listOf("target low", "low", "band", "target range", "bottom", "floor", "dose target", "calculator"),
)

private val calcTargetHigh = SettingsKnob(
    id = "calc.target_high",
    screen = SettingsScreenKey.CALCULATOR,
    section = TARGET_SECTION,
    label = R.string.settings_calc_target_high_label,
    subtitle = R.string.settings_calc_target_high_sub,
    synonyms = listOf("target high", "high", "band", "target range", "top", "ceiling", "dose target", "calculator"),
)

private val calcAimPoint = SettingsKnob(
    id = "calc.aim_point",
    screen = SettingsScreenKey.CALCULATOR,
    section = TARGET_SECTION,
    label = R.string.settings_calc_aim_label,
    subtitle = R.string.settings_calc_aim_sub,
    synonyms = listOf("aim", "aim point", "midpoint", "mid", "centre", "center", "setpoint", "ideal", "target"),
)

private val calcHypoWeight = SettingsKnob(
    id = "calc.hypo_weight",
    screen = SettingsScreenKey.CALCULATOR,
    section = ASYMMETRY_SECTION,
    label = R.string.settings_calc_hypo_weight_label,
    subtitle = R.string.settings_calc_hypo_weight_sub,
    synonyms = listOf(
        "hypo", "hypoglycemia", "hypoglycaemia", "low", "weight", "penalty", "asymmetry",
        "conservative", "cautious", "bias", "risk",
    ),
)

private val calcHyperWeight = SettingsKnob(
    id = "calc.hyper_weight",
    screen = SettingsScreenKey.CALCULATOR,
    section = ASYMMETRY_SECTION,
    label = R.string.settings_calc_hyper_weight_label,
    subtitle = R.string.settings_calc_hyper_weight_sub,
    synonyms = listOf(
        "hyper", "hyperglycemia", "hyperglycaemia", "high", "weight", "penalty", "asymmetry",
        "aggressive", "bias", "risk",
    ),
)

private val calcGridMax = SettingsKnob(
    id = "calc.grid_max",
    screen = SettingsScreenKey.CALCULATOR,
    section = GRID_SECTION,
    label = R.string.settings_calc_grid_max_label,
    subtitle = R.string.settings_calc_grid_max_sub,
    synonyms = listOf(
        "max bolus", "maximum dose", "largest", "cap", "units", "search space", "candidate",
        "grid", "upper", "limit",
    ),
)

private val calcGridStep = SettingsKnob(
    id = "calc.grid_step",
    screen = SettingsScreenKey.CALCULATOR,
    section = GRID_SECTION,
    label = R.string.settings_calc_grid_step_label,
    subtitle = R.string.settings_calc_grid_step_sub,
    synonyms = listOf("grid", "step", "increment", "resolution", "granularity", "units", "search", "quantisation"),
)

private val calcRailPredictedLow = SettingsKnob(
    id = "calc.rail_predicted_low",
    screen = SettingsScreenKey.CALCULATOR,
    section = RAILS_SECTION,
    label = R.string.settings_calc_rail_predicted_low_label,
    subtitle = R.string.settings_calc_rail_predicted_low_sub,
    synonyms = listOf(
        "predicted low", "veto", "rail", "block", "hypo", "lower band", "forecast low",
        "safety", "refuse",
    ),
)

private val calcPredictedLowFloor = SettingsKnob(
    id = "calc.predicted_low_floor",
    screen = SettingsScreenKey.CALCULATOR,
    section = RAILS_SECTION,
    label = R.string.settings_calc_predicted_low_floor_label,
    subtitle = R.string.settings_calc_predicted_low_floor_sub,
    synonyms = listOf("predicted low", "floor", "threshold", "hypo", "lower band", "mgdl", "veto level", "rail"),
)

private val calcRailIobCeiling = SettingsKnob(
    id = "calc.rail_iob_ceiling",
    screen = SettingsScreenKey.CALCULATOR,
    section = RAILS_SECTION,
    label = R.string.settings_calc_iob_ceiling_label,
    subtitle = R.string.settings_calc_rail_iob_ceiling_sub,
    synonyms = listOf(
        "iob", "insulin on board", "stacking", "rail", "ceiling", "block", "cap", "safety", "veto",
    ),
)

private val calcIobCeiling = SettingsKnob(
    id = "calc.iob_ceiling_units",
    screen = SettingsScreenKey.CALCULATOR,
    section = RAILS_SECTION,
    label = R.string.settings_calc_iob_ceiling_label,
    subtitle = R.string.settings_calc_iob_ceiling_units_sub,
    synonyms = listOf(
        "iob", "insulin on board", "stacking", "ceiling", "units", "maximum iob", "threshold", "cap",
    ),
)

private val calcRailConfirm = SettingsKnob(
    id = "calc.rail_confirm",
    screen = SettingsScreenKey.CALCULATOR,
    section = RAILS_SECTION,
    label = R.string.settings_calc_rail_confirm_label,
    subtitle = R.string.settings_calc_rail_confirm_sub,
    synonyms = listOf(
        "confirm", "confirmation", "acknowledge", "double check", "are you sure", "dialog",
        "rail", "accept", "safety",
    ),
)

private val calcRailHypoTreatment = SettingsKnob(
    id = "calc.rail_hypo_treatment",
    screen = SettingsScreenKey.CALCULATOR,
    section = RAILS_SECTION,
    label = R.string.settings_calc_rail_hypo_label,
    subtitle = R.string.settings_calc_rail_hypo_sub,
    synonyms = listOf(
        "hypo treatment", "rescue", "carbs", "sugar", "juice", "glucose tabs", "low",
        "rail", "path", "treat",
    ),
)

internal val settingsCalculatorKnobs = listOf(
    calcObjective,
    calcTargetLow,
    calcTargetHigh,
    calcAimPoint,
    calcHypoWeight,
    calcHyperWeight,
    calcGridMax,
    calcGridStep,
    calcRailPredictedLow,
    calcPredictedLowFloor,
    calcRailIobCeiling,
    calcIobCeiling,
    calcRailConfirm,
    calcRailHypoTreatment,
)
