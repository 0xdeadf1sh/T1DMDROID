package com.polyphemus.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/** The loss windows count minutes with no MEASURED reading; they have a 1-minute floor only. */
@Composable
fun SignalSafetyScreen(
    lossMin: Int,
    lossEscalatedMin: Int,
    weakSignalEnabled: Boolean,
    weakSignalDbm: Int,
    weakSignalSustainMin: Int,
    onSetLoss: (lossMin: Int, escalatedMin: Int) -> Unit,
    onSetWeakSignal: (enabled: Boolean, dbm: Int, sustainMin: Int) -> Unit,
) {
    val min = stringResource(R.string.settings_unit_min)
    SettingsScaffold(SettingsScreenKey.SIGNAL) {
        SettingsSectionHeader(signalLossWindow.section)
        SettingsNote(R.string.settings_signal_note_loss)
        IntStepper(signalLossWindow, lossMin, min, step = 1, min = 1) { onSetLoss(it, lossEscalatedMin) }
        IntStepper(signalLossEscalated, lossEscalatedMin, min, step = 1, min = 1) { onSetLoss(lossMin, it) }

        SettingsSectionHeader(signalWeakEnabled.section)
        SettingsNote(R.string.settings_signal_note_weak)
        ToggleRow(signalWeakEnabled, weakSignalEnabled) { onSetWeakSignal(it, weakSignalDbm, weakSignalSustainMin) }
        IntStepper(signalWeakDbm, weakSignalDbm, "dBm", step = 5, min = -110, max = -40) {
            onSetWeakSignal(weakSignalEnabled, it, weakSignalSustainMin)
        }
        IntStepper(signalWeakSustain, weakSignalSustainMin, min, step = 1, min = 0) {
            onSetWeakSignal(weakSignalEnabled, weakSignalDbm, it)
        }
    }
}

private val signalLossWindow = SettingsKnob(
    id = "signal.loss_window",
    screen = SettingsScreenKey.SIGNAL,
    section = R.string.settings_signal_sec_loss,
    label = R.string.settings_signal_loss_window_label,
    subtitle = R.string.settings_signal_loss_window_sub,
    synonyms = listOf(
        "loss of signal", "signal loss", "no signal", "no readings", "disconnected", "dropout",
        "gap", "silence", "missing data", "timeout", "sensor lost", "bluetooth",
    ),
)

private val signalLossEscalated = SettingsKnob(
    id = "signal.loss_escalated",
    screen = SettingsScreenKey.SIGNAL,
    section = R.string.settings_signal_sec_loss,
    label = R.string.settings_signal_loss_escalated_label,
    subtitle = R.string.settings_signal_loss_escalated_sub,
    synonyms = listOf(
        "escalated", "escalation", "shorter window", "falling", "low and falling", "urgent gap",
        "loss of signal", "signal loss",
    ),
)

private val signalWeakEnabled = SettingsKnob(
    id = "signal.weak_enabled",
    screen = SettingsScreenKey.SIGNAL,
    section = R.string.settings_signal_sec_weak,
    label = R.string.settings_signal_weak_enabled_label,
    subtitle = R.string.settings_signal_weak_enabled_sub,
    synonyms = listOf(
        "weak signal", "rssi", "dbm", "radio", "reception", "range", "bars", "link quality",
        "bluetooth", "ble", "far away", "out of range",
    ),
)

private val signalWeakDbm = SettingsKnob(
    id = "signal.weak_dbm",
    screen = SettingsScreenKey.SIGNAL,
    section = R.string.settings_signal_sec_weak,
    label = R.string.settings_signal_weak_dbm_label,
    subtitle = R.string.settings_signal_weak_dbm_sub,
    synonyms = listOf("dbm", "rssi", "signal strength", "weak", "threshold", "radio", "reception", "bars"),
)

private val signalWeakSustain = SettingsKnob(
    id = "signal.weak_sustain",
    screen = SettingsScreenKey.SIGNAL,
    section = R.string.settings_signal_sec_weak,
    label = R.string.settings_signal_weak_sustain_label,
    subtitle = R.string.settings_signal_weak_sustain_sub,
    synonyms = listOf("sustain", "sustained", "duration", "hold", "debounce", "how long", "weak signal", "rssi"),
)

internal val settingsSignalKnobs = listOf(
    signalLossWindow,
    signalLossEscalated,
    signalWeakEnabled,
    signalWeakDbm,
    signalWeakSustain,
)
