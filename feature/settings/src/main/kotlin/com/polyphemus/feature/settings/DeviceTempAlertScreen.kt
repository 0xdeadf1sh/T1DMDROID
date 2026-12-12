package com.polyphemus.feature.settings

import androidx.compose.runtime.Composable

/** Phone battery-sensor temperature in °C. Exempt from biohacker mode's global suppression (D4). */
@Composable
fun DeviceTempAlertScreen(
    enabled: Boolean,
    alertC: Double,
    clearC: Double,
    critical: Boolean,
    onSetEnabled: (Boolean) -> Unit,
    onSetAlertC: (Double) -> Unit,
    onSetClearC: (Double) -> Unit,
    onSetCritical: (Boolean) -> Unit,
) {
    SettingsScaffold(SettingsScreenKey.DEVICE_TEMP) {
        SettingsNote(R.string.settings_device_temp_note)
        ToggleRow(deviceTempEnabled, enabled) { onSetEnabled(it) }
        DoubleStepper(deviceTempAlertAbove, alertC, "C", step = 0.5, min = 0.0) { onSetAlertC(it) }
        DoubleStepper(deviceTempClearBelow, clearC, "C", step = 0.5, min = 0.0) { onSetClearC(it) }
        ToggleRow(deviceTempCritical, critical) { onSetCritical(it) }
    }
}

private val TEMP_SECTION = R.string.settings_device_temp_sec

private val deviceTempEnabled = SettingsKnob(
    id = "device_temp.enabled",
    screen = SettingsScreenKey.DEVICE_TEMP,
    section = TEMP_SECTION,
    label = R.string.settings_device_temp_enabled_label,
    subtitle = R.string.settings_device_temp_enabled_sub,
    synonyms = listOf(
        "overheat", "overheating", "hot", "heat", "temperature", "phone temperature", "battery temperature",
        "thermal alarm", "device temp", "warm", "burning",
    ),
)

private val deviceTempAlertAbove = SettingsKnob(
    id = "device_temp.alert_above",
    screen = SettingsScreenKey.DEVICE_TEMP,
    section = TEMP_SECTION,
    label = R.string.settings_device_temp_alert_label,
    subtitle = R.string.settings_device_temp_alert_sub,
    synonyms = listOf("alert above", "trip", "fire at", "threshold", "hot", "overheat", "celsius", "degrees", "temperature"),
)

private val deviceTempClearBelow = SettingsKnob(
    id = "device_temp.clear_below",
    screen = SettingsScreenKey.DEVICE_TEMP,
    section = TEMP_SECTION,
    label = R.string.settings_device_temp_clear_label,
    subtitle = R.string.settings_device_temp_clear_sub,
    synonyms = listOf("clear below", "reset", "cool", "cooled", "hysteresis", "chatter", "recover", "celsius", "degrees"),
)

private val deviceTempCritical = SettingsKnob(
    id = "device_temp.critical",
    screen = SettingsScreenKey.DEVICE_TEMP,
    section = TEMP_SECTION,
    label = R.string.settings_device_temp_critical_label,
    subtitle = R.string.settings_device_temp_critical_sub,
    synonyms = listOf("critical", "urgent", "priority", "channel", "severity", "loud", "escalate"),
)

internal val settingsDeviceTempKnobs = listOf(
    deviceTempEnabled,
    deviceTempAlertAbove,
    deviceTempClearBelow,
    deviceTempCritical,
)
