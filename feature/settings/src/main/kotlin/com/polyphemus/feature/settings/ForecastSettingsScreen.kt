package com.polyphemus.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.rememberPolyphemusHaptics

@Composable
fun ForecastSettingsScreen(
    warmupHoursValue: Int,
    onSetWarmupHours: (Int) -> Unit,
    adaptive: Boolean,
    periodMinutes: Int,
    logDebounceSeconds: Int,
    onSetAdaptive: (Boolean) -> Unit,
    onSetPeriodMinutes: (Int) -> Unit,
    onSetLogDebounceSeconds: (Int) -> Unit,
    thermalOn: Boolean,
    maxTempC: Double,
    warnMarginC: Double,
    onSetThermalEnabled: (Boolean) -> Unit,
    onSetMaxTempC: (Double) -> Unit,
    onSetWarnMarginC: (Double) -> Unit,
    warmupMinHours: Int = 8,
    warmupMaxHours: Int = 72,
) {
    SettingsScaffold(SettingsScreenKey.FORECAST) {
        SettingsSectionHeader(warmupHours.section)
        WarmupSection(warmupHoursValue, warmupMinHours, warmupMaxHours, onSetWarmupHours)

        SettingsSectionHeader(forecastCadenceMode.section)
        SettingsNote(R.string.settings_forecast_note_cadence)
        ChipPicker(
            forecastCadenceMode,
            listOf(
                true to stringResource(R.string.settings_forecast_adaptive),
                false to stringResource(R.string.settings_forecast_timed),
            ),
            adaptive,
        ) { onSetAdaptive(it) }
        // Absent in adaptive mode; the scaffold releases a search request that finds no row.
        if (!adaptive) {
            IntStepper(forecastCadencePeriod, periodMinutes, stringResource(R.string.settings_unit_min), step = 1, min = 1, max = 60) { onSetPeriodMinutes(it) }
        }
        IntStepper(logReforecastDebounce, logDebounceSeconds, stringResource(R.string.settings_unit_s), step = 1, min = 0, max = 60) { onSetLogDebounceSeconds(it) }

        SettingsSectionHeader(THERMAL_SECTION)
        SettingsNote(R.string.settings_forecast_note_thermal)
        ToggleRow(thermalEnabled, thermalOn) { onSetThermalEnabled(it) }
        DoubleStepper(thermalPauseAt, maxTempC, "C", step = 0.5, min = 0.0) { onSetMaxTempC(it) }
        DoubleStepper(thermalWarnWithin, warnMarginC, stringResource(R.string.settings_forecast_c_of_threshold), step = 0.5, min = 0.0) { onSetWarnMarginC(it) }
    }
}

/** Hours of measured, non-interpolated BG. Floored at the model's MIN_CONTEXT. */
@Composable
private fun WarmupSection(hours: Int, minHours: Int, maxHours: Int, onChange: (Int) -> Unit) {
    val haptics = rememberPolyphemusHaptics()
    SettingsNote(R.string.settings_forecast_note_warmup)
    SettingsAnchor(warmupHours) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = {
                    haptics.perform(HapticEvent.SegmentTick)
                    onChange((hours - 1).coerceAtLeast(minHours))
                },
                enabled = hours > minHours,
            ) { Text(stringResource(R.string.settings_forecast_minus_hour)) }

            Text(
                text = stringResource(R.string.settings_forecast_hours, hours),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )

            Button(
                onClick = {
                    haptics.perform(HapticEvent.SegmentTick)
                    onChange((hours + 1).coerceAtMost(maxHours))
                },
                enabled = hours < maxHours,
            ) { Text(stringResource(R.string.settings_forecast_plus_hour)) }
        }
    }
    SettingsNote(stringResource(R.string.settings_forecast_warmup_bounds, minHours, maxHours))
}

private val warmupHours = SettingsKnob(
    id = "warmup.hours",
    screen = SettingsScreenKey.FORECAST,
    section = R.string.settings_forecast_sec_warmup,
    label = R.string.settings_forecast_warmup_label,
    subtitle = R.string.settings_forecast_warmup_sub,
    synonyms = listOf(
        "warmup", "warm up", "warm-up", "history", "context", "hours", "before forecasting",
        "startup", "settle", "min context", "no forecast", "waiting", "first run", "delay",
    ),
)

private val forecastCadenceMode = SettingsKnob(
    id = "forecast_cadence.mode",
    screen = SettingsScreenKey.FORECAST,
    section = R.string.settings_forecast_sec_cadence,
    label = R.string.settings_forecast_cadence_label,
    subtitle = R.string.settings_forecast_cadence_sub,
    synonyms = listOf(
        "cadence", "adaptive", "timed", "period", "how often", "frequency", "interval",
        "re-forecast", "reforecast", "schedule", "tick",
    ),
)

private val forecastCadencePeriod = SettingsKnob(
    id = "forecast_cadence.period",
    screen = SettingsScreenKey.FORECAST,
    section = R.string.settings_forecast_sec_cadence,
    label = R.string.settings_forecast_period_label,
    subtitle = R.string.settings_forecast_period_sub,
    synonyms = listOf("period", "minutes", "every", "interval", "timed", "grid", "clock"),
)

private val logReforecastDebounce = SettingsKnob(
    id = "forecast_cadence.log_debounce",
    screen = SettingsScreenKey.FORECAST,
    section = R.string.settings_forecast_sec_cadence,
    label = R.string.settings_forecast_debounce_label,
    subtitle = R.string.settings_forecast_debounce_sub,
    synonyms = listOf(
        "debounce", "after logging", "meal", "bolus", "dose", "coalesce", "wait", "seconds",
        "batch", "re-forecast", "reforecast",
    ),
)

private val THERMAL_SECTION = R.string.settings_forecast_sec_thermal

private val thermalEnabled = SettingsKnob(
    id = "thermal.enabled",
    screen = SettingsScreenKey.FORECAST,
    section = THERMAL_SECTION,
    label = R.string.settings_forecast_thermal_label,
    subtitle = R.string.settings_forecast_thermal_sub,
    synonyms = listOf(
        "thermal", "thermal gate", "throttle", "overheat", "hot", "heat", "pause inference",
        "npu", "cpu load", "protection", "temperature", "cooling",
    ),
)

private val thermalPauseAt = SettingsKnob(
    id = "thermal.pause_at",
    screen = SettingsScreenKey.FORECAST,
    section = THERMAL_SECTION,
    label = R.string.settings_forecast_pause_at_label,
    subtitle = R.string.settings_forecast_pause_at_sub,
    synonyms = listOf("pause", "stop", "threshold", "trip", "max temperature", "celsius", "degrees", "hot", "cutoff"),
)

private val thermalWarnWithin = SettingsKnob(
    id = "thermal.warn_within",
    screen = SettingsScreenKey.FORECAST,
    section = THERMAL_SECTION,
    label = R.string.settings_forecast_warn_within_label,
    subtitle = R.string.settings_forecast_warn_within_sub,
    synonyms = listOf("warn", "warning", "margin", "headroom", "approaching", "nearly", "buffer", "hysteresis", "degrees"),
)

internal val settingsForecastKnobs = listOf(
    warmupHours,
    forecastCadenceMode,
    forecastCadencePeriod,
    logReforecastDebounce,
    thermalEnabled,
    thermalPauseAt,
    thermalWarnWithin,
)
