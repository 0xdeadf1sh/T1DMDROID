package com.polyphemus.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/** Vibration presets stay fixed while an alarm fires (§3.6-A); opaque, no :alerts dependency. */
@Composable
fun AlertsSettingsScreen(
    vibrationOptions: List<String>,
    warningVibration: String,
    criticalVibration: String,
    warningSoundOn: Boolean,
    criticalSoundOn: Boolean,
    bypassDnd: Boolean,
    repeatCadenceMin: Int,
    minActuationMin: Int,
    snoozeMin: Int,
    onSetWarningVibration: (String) -> Unit,
    onSetCriticalVibration: (String) -> Unit,
    onSetWarningSoundOn: (Boolean) -> Unit,
    onSetCriticalSoundOn: (Boolean) -> Unit,
    onSetBypassDnd: (Boolean) -> Unit,
    onSetRepeatCadence: (Int) -> Unit,
    onSetMinActuation: (Int) -> Unit,
    onSetSnoozeMin: (Int) -> Unit,
    onPreviewVibration: (String) -> Unit = {},
) {
    val opts = vibrationOptions.map { it to it.lowercase().replaceFirstChar(Char::uppercase) }
    val min = stringResource(R.string.settings_unit_min)

    SettingsScaffold(SettingsScreenKey.ALERTS) {
        SettingsSectionHeader(WARNING_TIER)
        ToggleRow(alertsWarningSound, warningSoundOn) { onSetWarningSoundOn(it) }
        // The preset plays on select; no UI detent stacked under it.
        ChipPicker(alertsWarningVibration, opts, warningVibration, tickOnSelect = false) {
            onPreviewVibration(it)
            onSetWarningVibration(it)
        }

        SettingsSectionHeader(URGENT_TIER)
        ToggleRow(alertsCriticalSound, criticalSoundOn) { onSetCriticalSoundOn(it) }
        ChipPicker(alertsCriticalVibration, opts, criticalVibration, tickOnSelect = false) {
            onPreviewVibration(it)
            onSetCriticalVibration(it)
        }
        ToggleRow(alertsBypassDnd, bypassDnd) { onSetBypassDnd(it) }

        SettingsSectionHeader(alertsRepeatCadence.section)
        IntStepper(alertsRepeatCadence, repeatCadenceMin, min, step = 1, min = 1) { onSetRepeatCadence(it) }

        SettingsSectionHeader(alertsRateLimit.section)
        SettingsNote(R.string.settings_alerts_note_rate_limit)
        IntStepper(alertsRateLimit, minActuationMin, min, step = 1, min = 0) { onSetMinActuation(it) }

        SettingsSectionHeader(alertsSnooze.section)
        SettingsNote(R.string.settings_alerts_note_snooze)
        IntStepper(alertsSnooze, snoozeMin, min, step = 1, min = 1, max = 60) { onSetSnoozeMin(it) }

        SettingsNote(R.string.settings_alerts_note_channel)
    }
}

private val WARNING_TIER = R.string.settings_alerts_sec_warning
private val URGENT_TIER = R.string.settings_alerts_sec_urgent

private val alertsWarningSound = SettingsKnob(
    id = "alerts.warning_sound",
    screen = SettingsScreenKey.ALERTS,
    section = WARNING_TIER,
    label = R.string.settings_alerts_sound_label,
    subtitle = R.string.settings_alerts_warning_sound_sub,
    synonyms = listOf(
        "sound", "tone", "audio", "noise", "beep", "ring", "warning sound", "mute", "silent",
        "alert sound", "low", "high",
    ),
)

private val alertsWarningVibration = SettingsKnob(
    id = "alerts.warning_vibration",
    screen = SettingsScreenKey.ALERTS,
    section = WARNING_TIER,
    label = R.string.settings_alerts_vibration_label,
    subtitle = R.string.settings_alerts_warning_vibration_sub,
    synonyms = listOf(
        "vibration", "vibrate", "buzz", "rumble", "pattern", "preset", "haptic", "warning buzz",
        "shake", "silent",
    ),
)

private val alertsCriticalSound = SettingsKnob(
    id = "alerts.critical_sound",
    screen = SettingsScreenKey.ALERTS,
    section = URGENT_TIER,
    label = R.string.settings_alerts_sound_label,
    subtitle = R.string.settings_alerts_critical_sound_sub,
    synonyms = listOf(
        "sound", "tone", "audio", "alarm", "urgent sound", "critical", "siren", "loud",
        "silent mode", "ringer",
    ),
)

private val alertsCriticalVibration = SettingsKnob(
    id = "alerts.critical_vibration",
    screen = SettingsScreenKey.ALERTS,
    section = URGENT_TIER,
    label = R.string.settings_alerts_vibration_label,
    subtitle = R.string.settings_alerts_critical_vibration_sub,
    synonyms = listOf(
        "vibration", "vibrate", "buzz", "rumble", "pattern", "preset", "urgent buzz", "critical",
        "haptic", "shake",
    ),
)

private val alertsBypassDnd = SettingsKnob(
    id = "alerts.bypass_dnd",
    screen = SettingsScreenKey.ALERTS,
    section = URGENT_TIER,
    label = R.string.settings_alerts_bypass_dnd_label,
    subtitle = R.string.settings_alerts_bypass_dnd_sub,
    synonyms = listOf(
        "dnd", "do not disturb", "do-not-disturb", "bypass", "override", "silent mode", "night",
        "focus", "priority", "interruption", "pierce",
    ),
)

private val alertsRepeatCadence = SettingsKnob(
    id = "alerts.repeat_cadence",
    screen = SettingsScreenKey.ALERTS,
    section = R.string.settings_alerts_sec_repeat,
    label = R.string.settings_alerts_repeat_label,
    subtitle = R.string.settings_alerts_repeat_sub,
    synonyms = listOf("repeat", "again", "re-alert", "reannounce", "nag", "persist", "cadence", "interval", "every"),
)

private val alertsRateLimit = SettingsKnob(
    id = "alerts.rate_limit",
    screen = SettingsScreenKey.ALERTS,
    section = R.string.settings_alerts_sec_rate_limit,
    label = R.string.settings_alerts_rate_limit_label,
    subtitle = R.string.settings_alerts_rate_limit_sub,
    synonyms = listOf(
        "rate limit", "throttle", "cooldown", "minimum", "spam", "too often", "quiet",
        "debounce", "between alerts", "frequency",
    ),
)

private val alertsSnooze = SettingsKnob(
    id = "alerts.snooze",
    screen = SettingsScreenKey.ALERTS,
    section = R.string.settings_alerts_sec_snooze,
    label = R.string.settings_alerts_snooze_label,
    subtitle = R.string.settings_alerts_snooze_sub,
    synonyms = listOf("snooze", "silence", "postpone", "defer", "shush", "quiet", "dismiss", "duration", "minutes"),
)

internal val settingsAlertKnobs = listOf(
    alertsWarningSound,
    alertsWarningVibration,
    alertsCriticalSound,
    alertsCriticalVibration,
    alertsBypassDnd,
    alertsRepeatCadence,
    alertsRateLimit,
    alertsSnooze,
)
