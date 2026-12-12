package com.polyphemus.feature.settings

import androidx.compose.runtime.Composable

/** Crossing the floor suspends the link push only; the CGM scan and alarms keep running. */
@Composable
fun PowerSettingsScreen(
    enabled: Boolean,
    percent: Int,
    useOsSaver: Boolean,
    onSetEnabled: (Boolean) -> Unit,
    onSetPercent: (Int) -> Unit,
    onSetUseOsSaver: (Boolean) -> Unit,
) {
    SettingsScaffold(SettingsScreenKey.POWER) {
        SettingsNote(R.string.settings_power_note)
        ToggleRow(powerEnabled, enabled) { onSetEnabled(it) }
        IntStepper(powerPercent, percent, "%", step = 5, min = 0, max = 100) { onSetPercent(it) }
        ToggleRow(powerOsSaver, useOsSaver) { onSetUseOsSaver(it) }
    }
}

private val POWER_SECTION = R.string.settings_power_sec

private val powerEnabled = SettingsKnob(
    id = "power.enabled",
    screen = SettingsScreenKey.POWER,
    section = POWER_SECTION,
    label = R.string.settings_power_enabled_label,
    subtitle = R.string.settings_power_enabled_sub,
    synonyms = listOf(
        "low power", "battery", "battery saver", "power saving", "suspend", "conserve", "economy",
        "link push", "energy", "drain",
    ),
)

private val powerPercent = SettingsKnob(
    id = "power.percent",
    screen = SettingsScreenKey.POWER,
    section = POWER_SECTION,
    label = R.string.settings_power_percent_label,
    subtitle = R.string.settings_power_percent_sub,
    synonyms = listOf("battery", "percent", "percentage", "level", "threshold", "charge", "20%", "low battery"),
)

private val powerOsSaver = SettingsKnob(
    id = "power.os_saver",
    screen = SettingsScreenKey.POWER,
    section = POWER_SECTION,
    label = R.string.settings_power_os_saver_label,
    subtitle = R.string.settings_power_os_saver_sub,
    synonyms = listOf(
        "os", "system", "android", "battery saver", "power saver", "follow", "doze", "adaptive battery",
    ),
)

internal val settingsPowerKnobs = listOf(powerEnabled, powerPercent, powerOsSaver)
