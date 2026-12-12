package com.polyphemus.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/** mg/dL, unbounded, out-of-order warns not blocks; a raise never silences a standing low. */
@Composable
fun AlarmThresholdsScreen(
    urgentLow: Int,
    low: Int,
    high: Int,
    urgentHigh: Int,
    onChange: (urgentLow: Int, low: Int, high: Int, urgentHigh: Int) -> Unit,
) {
    SettingsScaffold(SettingsScreenKey.ALARM_THRESHOLDS) {
        SettingsNote(R.string.settings_alarm_note)

        IntStepper(alarmUrgentLow, urgentLow, "mg/dL", step = 5, min = 0) { onChange(it, low, high, urgentHigh) }
        IntStepper(alarmLow, low, "mg/dL", step = 5, min = 0) { onChange(urgentLow, it, high, urgentHigh) }
        IntStepper(alarmHigh, high, "mg/dL", step = 5, min = 0) { onChange(urgentLow, low, it, urgentHigh) }
        IntStepper(alarmUrgentHigh, urgentHigh, "mg/dL", step = 5, min = 0) { onChange(urgentLow, low, high, it) }

        val ordered = urgentLow <= low && low <= high && high <= urgentHigh
        if (!ordered) {
            DangerBanner(
                stringResource(R.string.settings_alarm_out_of_order),
            )
        }
    }
}

private val ALARM_SECTION = R.string.settings_alarm_sec

private val alarmUrgentLow = SettingsKnob(
    id = "alarm.urgent_low",
    screen = SettingsScreenKey.ALARM_THRESHOLDS,
    section = ALARM_SECTION,
    label = R.string.settings_alarm_urgent_low_label,
    subtitle = R.string.settings_alarm_urgent_low_sub,
    synonyms = listOf(
        "urgent low", "critical low", "severe low", "hypo", "hypoglycemia", "hypoglycaemia",
        "alarm", "threshold", "band", "danger", "55", "emergency",
    ),
)

private val alarmLow = SettingsKnob(
    id = "alarm.low",
    screen = SettingsScreenKey.ALARM_THRESHOLDS,
    section = ALARM_SECTION,
    label = R.string.settings_alarm_low_label,
    subtitle = R.string.settings_alarm_low_sub,
    synonyms = listOf(
        "low", "low alarm", "hypo", "hypoglycemia", "hypoglycaemia", "warning", "alarm",
        "threshold", "band", "70",
    ),
)

private val alarmHigh = SettingsKnob(
    id = "alarm.high",
    screen = SettingsScreenKey.ALARM_THRESHOLDS,
    section = ALARM_SECTION,
    label = R.string.settings_alarm_high_label,
    subtitle = R.string.settings_alarm_high_sub,
    synonyms = listOf(
        "high", "high alarm", "hyper", "hyperglycemia", "hyperglycaemia", "warning", "alarm",
        "threshold", "band", "180",
    ),
)

private val alarmUrgentHigh = SettingsKnob(
    id = "alarm.urgent_high",
    screen = SettingsScreenKey.ALARM_THRESHOLDS,
    section = ALARM_SECTION,
    label = R.string.settings_alarm_urgent_high_label,
    subtitle = R.string.settings_alarm_urgent_high_sub,
    synonyms = listOf(
        "urgent high", "critical high", "severe high", "hyper", "hyperglycemia", "hyperglycaemia",
        "alarm", "threshold", "band", "danger", "250", "dka",
    ),
)

internal val settingsAlarmThresholdKnobs = listOf(alarmUrgentLow, alarmLow, alarmHigh, alarmUrgentHigh)
