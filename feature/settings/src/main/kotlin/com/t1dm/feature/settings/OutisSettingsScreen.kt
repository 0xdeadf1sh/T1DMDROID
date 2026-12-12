package com.t1dm.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.t1dm.core.design.ServerUrlField

/** [account] is the code, keys and pending-results section, rendered by `:feature:analyze`. */
@Composable
fun OutisSettingsScreen(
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
    SettingsScaffold(SettingsScreenKey.OUTIS) {
        ToggleRow(outisEnabled, enabled && !offline, enabled = !offline) { onSetEnabled(it) }
        if (offline) SettingsNote(R.string.settings_privacy_tiles_offline)
        SettingsAnchor(outisUrl) {
            ServerUrlField(
                url,
                cleartext,
                label = stringResource(outisUrl.label),
                enabled = true,
                locked = urlLocked,
                lockedText = stringResource(R.string.settings_outis_url_locked),
                onSave = onSaveUrl,
            )
        }
        ToggleRow(outisKeepFaces, keepFaces) { onSetKeepFaces(it) }
        ToggleRow(outisKeepReports, keepReports) { onSetKeepReports(it) }
        ToggleRow(outisMetered, meteredOk) { onSetMeteredOk(it) }
        SettingsSectionHeader(R.string.settings_outis_account_label)
        SettingsAnchor(outisAccount) { account() }
    }
}

private val OUTIS_SECTION = R.string.settings_outis_sec

private val outisEnabled = SettingsKnob(
    id = "polyphemus.enabled",
    screen = SettingsScreenKey.OUTIS,
    section = OUTIS_SECTION,
    label = R.string.settings_outis_analyze_label,
    subtitle = R.string.settings_outis_analyze_sub,
    synonyms = listOf(
        "analyze", "analysis", "encrypted", "homomorphic", "fhe", "ckks", "outis", "polyphemus", "server", "face",
        "upload", "evaluation keys",
    ),
)

private val outisUrl = SettingsKnob(
    id = "polyphemus.url",
    screen = SettingsScreenKey.OUTIS,
    section = OUTIS_SECTION,
    label = R.string.settings_outis_url_label,
    subtitle = R.string.settings_outis_url_sub,
    synonyms = listOf("analysis server", "server url", "backend", "address", "url", "host", "endpoint"),
)

private val outisKeepFaces = SettingsKnob(
    id = "polyphemus.keep_faces",
    screen = SettingsScreenKey.OUTIS,
    section = OUTIS_SECTION,
    label = R.string.settings_outis_keep_label,
    subtitle = R.string.settings_outis_keep_sub,
    synonyms = listOf("photo", "photos", "captures", "gallery", "face scan", "store", "save"),
)

private val outisKeepReports = SettingsKnob(
    id = "polyphemus.keep_reports",
    screen = SettingsScreenKey.OUTIS,
    section = OUTIS_SECTION,
    label = R.string.settings_outis_reports_label,
    subtitle = R.string.settings_outis_reports_sub,
    synonyms = listOf("report", "reports", "results", "history", "trend", "metrics", "store", "save"),
)

private val outisMetered = SettingsKnob(
    id = "polyphemus.metered",
    screen = SettingsScreenKey.OUTIS,
    section = OUTIS_SECTION,
    label = R.string.settings_outis_metered_label,
    subtitle = R.string.settings_outis_metered_sub,
    synonyms = listOf("mobile data", "cellular", "metered", "wi-fi", "wifi"),
)

private val outisAccount = SettingsKnob(
    id = "polyphemus.account",
    screen = SettingsScreenKey.OUTIS,
    section = OUTIS_SECTION,
    label = R.string.settings_outis_account_label,
    subtitle = R.string.settings_outis_account_sub,
    synonyms = listOf(
        "code", "access code", "redeem", "keys", "key setup", "pending", "fetch", "forget",
        "security level", "post-quantum", "q128", "q192", "q256",
    ),
)

internal val settingsOutisKnobs = listOf(
    outisEnabled, outisUrl, outisKeepFaces, outisKeepReports, outisMetered, outisAccount,
)
