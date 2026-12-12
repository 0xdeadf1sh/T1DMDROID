package com.polyphemus.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.polyphemus.core.design.ServerUrlField

/** [account] is the code, keys and pending-results section, rendered by `:feature:analyze`. */
@Composable
fun PolyphemusSettingsScreen(
    enabled: Boolean,
    onSetEnabled: (Boolean) -> Unit,
    offline: Boolean,
    url: String?,
    cleartext: Boolean,
    /** A code is stored: its token is bound to the current server. */
    urlLocked: Boolean,
    onSaveUrl: (url: String, allowCleartext: Boolean) -> Unit,
    keepFaces: Boolean,
    onSetKeepFaces: (Boolean) -> Unit,
    keepReports: Boolean,
    onSetKeepReports: (Boolean) -> Unit,
    meteredOk: Boolean,
    onSetMeteredOk: (Boolean) -> Unit,
    account: @Composable () -> Unit,
) {
    SettingsScaffold(SettingsScreenKey.POLYPHEMUS) {
        ToggleRow(polyphemusEnabled, enabled && !offline, enabled = !offline) { onSetEnabled(it) }
        if (offline) SettingsNote(R.string.settings_privacy_tiles_offline)
        SettingsAnchor(polyphemusUrl) {
            ServerUrlField(
                url,
                cleartext,
                label = stringResource(polyphemusUrl.label),
                enabled = true,
                locked = urlLocked,
                lockedText = stringResource(R.string.settings_polyphemus_url_locked),
                onSave = onSaveUrl,
            )
        }
        ToggleRow(polyphemusKeepFaces, keepFaces) { onSetKeepFaces(it) }
        ToggleRow(polyphemusKeepReports, keepReports) { onSetKeepReports(it) }
        ToggleRow(polyphemusMetered, meteredOk) { onSetMeteredOk(it) }
        SettingsSectionHeader(R.string.settings_polyphemus_account_label)
        SettingsAnchor(polyphemusAccount) { account() }
    }
}

private val POLYPHEMUS_SECTION = R.string.settings_polyphemus_sec

private val polyphemusEnabled = SettingsKnob(
    id = "polyphemus.enabled",
    screen = SettingsScreenKey.POLYPHEMUS,
    section = POLYPHEMUS_SECTION,
    label = R.string.settings_polyphemus_analyze_label,
    subtitle = R.string.settings_polyphemus_analyze_sub,
    synonyms = listOf(
        "analyze", "analysis", "encrypted", "homomorphic", "fhe", "ckks", "polyphemus", "server", "face",
        "upload", "evaluation keys",
    ),
)

private val polyphemusUrl = SettingsKnob(
    id = "polyphemus.url",
    screen = SettingsScreenKey.POLYPHEMUS,
    section = POLYPHEMUS_SECTION,
    label = R.string.settings_polyphemus_url_label,
    subtitle = R.string.settings_polyphemus_url_sub,
    synonyms = listOf("analysis server", "server url", "backend", "address", "url", "host", "endpoint"),
)

private val polyphemusKeepFaces = SettingsKnob(
    id = "polyphemus.keep_faces",
    screen = SettingsScreenKey.POLYPHEMUS,
    section = POLYPHEMUS_SECTION,
    label = R.string.settings_polyphemus_keep_label,
    subtitle = R.string.settings_polyphemus_keep_sub,
    synonyms = listOf("photo", "photos", "captures", "gallery", "face scan", "store", "save"),
)

private val polyphemusKeepReports = SettingsKnob(
    id = "polyphemus.keep_reports",
    screen = SettingsScreenKey.POLYPHEMUS,
    section = POLYPHEMUS_SECTION,
    label = R.string.settings_polyphemus_reports_label,
    subtitle = R.string.settings_polyphemus_reports_sub,
    synonyms = listOf("report", "reports", "results", "history", "trend", "metrics", "store", "save"),
)

private val polyphemusMetered = SettingsKnob(
    id = "polyphemus.metered",
    screen = SettingsScreenKey.POLYPHEMUS,
    section = POLYPHEMUS_SECTION,
    label = R.string.settings_polyphemus_metered_label,
    subtitle = R.string.settings_polyphemus_metered_sub,
    synonyms = listOf("mobile data", "cellular", "metered", "wi-fi", "wifi"),
)

private val polyphemusAccount = SettingsKnob(
    id = "polyphemus.account",
    screen = SettingsScreenKey.POLYPHEMUS,
    section = POLYPHEMUS_SECTION,
    label = R.string.settings_polyphemus_account_label,
    subtitle = R.string.settings_polyphemus_account_sub,
    synonyms = listOf(
        "code", "access code", "redeem", "keys", "key setup", "pending", "fetch", "forget",
        "security level", "post-quantum", "q128", "q192", "q256",
    ),
)

internal val settingsPolyphemusKnobs = listOf(
    polyphemusEnabled, polyphemusUrl, polyphemusKeepFaces, polyphemusKeepReports, polyphemusMetered, polyphemusAccount,
)
