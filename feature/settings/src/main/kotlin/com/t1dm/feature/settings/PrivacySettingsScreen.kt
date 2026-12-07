package com.t1dm.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/** The lock gates the UI only; alarms, notifications and the CGM service run regardless. */
@Composable
fun PrivacySettingsScreen(
    lockAvailable: Boolean,
    lockEnabled: Boolean,
    timeoutMin: Int,
    timeoutOptionsMin: List<Int>,
    onSetLockEnabled: (Boolean) -> Unit,
    onSetTimeoutMin: (Int) -> Unit,
    blockScreenshots: Boolean,
    onSetBlockScreenshots: (Boolean) -> Unit,
    offline: Boolean,
    onSetOffline: (Boolean) -> Unit,
) {
    SettingsScaffold(SettingsScreenKey.PRIVACY) {
        ToggleRow(privacyOffline, offline) { onSetOffline(it) }
        ToggleRow(privacyLock, lockEnabled && lockAvailable, enabled = lockAvailable) { onSetLockEnabled(it) }
        if (!lockAvailable) SettingsNote(R.string.settings_privacy_lock_unavailable)
        ChipPicker(
            privacyTimeout,
            timeoutOptionsMin.map { m ->
                m to if (m == 0) {
                    stringResource(R.string.settings_privacy_timeout_now)
                } else {
                    stringResource(R.string.settings_privacy_timeout_min, m)
                }
            },
            selected = timeoutMin,
        ) { onSetTimeoutMin(it) }
        ToggleRow(privacyScreenshots, blockScreenshots) { onSetBlockScreenshots(it) }
    }
}

private val PRIVACY_SECTION = R.string.settings_privacy_sec

private val privacyLock = SettingsKnob(
    id = "privacy.app_lock",
    screen = SettingsScreenKey.PRIVACY,
    section = PRIVACY_SECTION,
    label = R.string.settings_privacy_lock_label,
    subtitle = R.string.settings_privacy_lock_sub,
    synonyms = listOf(
        "lock", "app lock", "biometric", "fingerprint", "face", "pin", "password", "pattern",
        "unlock", "privacy", "security",
    ),
)

private val privacyTimeout = SettingsKnob(
    id = "privacy.lock_timeout",
    screen = SettingsScreenKey.PRIVACY,
    section = PRIVACY_SECTION,
    label = R.string.settings_privacy_timeout_label,
    subtitle = R.string.settings_privacy_timeout_sub,
    synonyms = listOf("timeout", "lock after", "background", "relock", "delay", "minutes"),
)

private val privacyScreenshots = SettingsKnob(
    id = "privacy.block_screenshots",
    screen = SettingsScreenKey.PRIVACY,
    section = PRIVACY_SECTION,
    label = R.string.settings_privacy_screenshots_label,
    subtitle = R.string.settings_privacy_screenshots_sub,
    synonyms = listOf(
        "screenshot", "screenshots", "screen capture", "screen recording", "recents", "flag_secure",
        "secure", "privacy", "thumbnail", "cast",
    ),
)

private val privacyOffline = SettingsKnob(
    id = "privacy.offline",
    screen = SettingsScreenKey.PRIVACY,
    section = PRIVACY_SECTION,
    label = R.string.settings_privacy_offline_label,
    subtitle = R.string.settings_privacy_offline_sub,
    synonyms = listOf(
        "offline", "airplane", "no network", "internet", "network", "disconnect", "air gap",
        "no internet", "block network", "nightscout", "sync",
    ),
)

internal val settingsPrivacyKnobs = listOf(privacyOffline, privacyLock, privacyTimeout, privacyScreenshots)
