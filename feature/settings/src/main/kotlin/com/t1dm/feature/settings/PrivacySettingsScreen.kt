package com.t1dm.feature.settings

import android.os.Build
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.t1dm.core.design.ServerUrlField
import java.net.URI

/** Each place data can leave the phone, as it stands now. */
class OutboundDestinations(
    val nightscoutUrl: String? = null,
    /** Switch on, URL and secret present: rows are being sent. */
    val nightscoutSending: Boolean = false,
    val nightscoutLastSentMs: Long? = null,
    val linkPaired: Int = 0,
    val backupFolder: String? = null,
    val backupEncrypted: Boolean = false,
)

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
    hideRecents: Boolean,
    onSetHideRecents: (Boolean) -> Unit,
    offline: Boolean,
    onSetOffline: (Boolean) -> Unit,
    destinations: OutboundDestinations,
    onOpenNightscout: () -> Unit,
    onOpenLink: () -> Unit,
    onOpenBackup: () -> Unit,
    mapTiles: Boolean,
    onSetMapTiles: (Boolean) -> Unit,
    systemBackup: Boolean,
    onSetSystemBackup: (Boolean) -> Unit,
    systemBackupE2eOnly: Boolean,
    onSetSystemBackupE2eOnly: (Boolean) -> Unit,
    medHideNames: Boolean,
    onSetMedHideNames: (Boolean) -> Unit,
    recordSteps: Boolean,
    onSetRecordSteps: (Boolean) -> Unit,
    analyze: Boolean,
    onSetAnalyze: (Boolean) -> Unit,
    analyzeUrl: String?,
    analyzeCleartext: Boolean,
    /** A code is stored: its token is bound to the current server. */
    analyzeUrlLocked: Boolean,
    onSaveAnalyzeUrl: (url: String, allowCleartext: Boolean) -> Unit,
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
        val recentsAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ToggleRow(privacyRecents, hideRecents && recentsAvailable, enabled = recentsAvailable) { onSetHideRecents(it) }
        if (!recentsAvailable) SettingsNote(R.string.settings_privacy_recents_unavailable)
        ToggleRow(privacyMedNames, medHideNames) { onSetMedHideNames(it) }
        ToggleRow(privacyRecordSteps, recordSteps) { onSetRecordSteps(it) }

        SettingsSectionHeader(R.string.settings_privacy_dest_sec)
        SettingsAnchor(privacyDestinations) {
            Destinations(destinations, offline, onOpenNightscout, onOpenLink, onOpenBackup) {
                ToggleRow(privacyMapTiles, mapTiles && !offline, enabled = !offline) { onSetMapTiles(it) }
                if (offline) SettingsNote(R.string.settings_privacy_tiles_offline)
                ToggleRow(privacyAnalyze, analyze && !offline, enabled = !offline) { onSetAnalyze(it) }
                if (offline) SettingsNote(R.string.settings_privacy_tiles_offline)
                SettingsAnchor(privacyAnalyzeUrl) {
                    ServerUrlField(
                        analyzeUrl,
                        analyzeCleartext,
                        label = stringResource(privacyAnalyzeUrl.label),
                        enabled = true,
                        locked = analyzeUrlLocked,
                        lockedText = stringResource(R.string.settings_privacy_analyze_url_locked),
                        onSave = onSaveAnalyzeUrl,
                    )
                }
            }
        }
        ToggleRow(privacySystemBackup, systemBackup) { onSetSystemBackup(it) }
        ToggleRow(privacySystemBackupE2e, systemBackupE2eOnly, enabled = systemBackup) { onSetSystemBackupE2eOnly(it) }
        SettingsNote(R.string.settings_privacy_dest_nothing_else)
    }
}

@Composable
private fun Destinations(
    d: OutboundDestinations,
    offline: Boolean,
    onOpenNightscout: () -> Unit,
    onOpenLink: () -> Unit,
    onOpenBackup: () -> Unit,
    mapTilesRow: @Composable () -> Unit,
) {
    val on = stringResource(R.string.settings_privacy_dest_on)
    val off = stringResource(R.string.settings_privacy_dest_off)
    val offlineText = stringResource(R.string.settings_privacy_offline_label)
    val nsState = when {
        d.nightscoutSending && offline -> offlineText
        d.nightscoutSending -> on
        else -> off
    }
    val nsSent = d.nightscoutLastSentMs?.let {
        stringResource(R.string.settings_privacy_dest_sent, DateUtils.getRelativeTimeSpanString(it).toString())
    } ?: stringResource(R.string.settings_privacy_dest_never_sent)
    SettingsNavRow(
        stringResource(R.string.settings_privacy_dest_ns),
        listOf(hostOf(d.nightscoutUrl) ?: stringResource(R.string.settings_privacy_dest_not_set), nsState, nsSent)
            .joinToString(" | "),
        onClick = onOpenNightscout,
    )

    mapTilesRow()

    SettingsNavRow(
        stringResource(R.string.settings_privacy_dest_link),
        pluralStringResource(R.plurals.settings_privacy_dest_paired, d.linkPaired, d.linkPaired),
        onClick = onOpenLink,
    )

    SettingsNavRow(
        stringResource(R.string.settings_privacy_dest_backups),
        listOf(
            d.backupFolder ?: stringResource(R.string.settings_privacy_dest_no_folder),
            stringResource(if (d.backupEncrypted) R.string.settings_privacy_dest_encrypted else R.string.settings_privacy_dest_plain),
        ).joinToString(" | "),
        onClick = onOpenBackup,
    )
}

/** The host alone: the path can carry a token, and the row is for recognising the server. */
internal fun hostOf(url: String?): String? =
    url?.let { runCatching { URI(it.trim()).host }.getOrNull() }?.takeIf { it.isNotBlank() }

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

private val privacyRecents = SettingsKnob(
    id = "privacy.hide_recents",
    screen = SettingsScreenKey.PRIVACY,
    section = PRIVACY_SECTION,
    label = R.string.settings_privacy_recents_label,
    subtitle = R.string.settings_privacy_recents_sub,
    synonyms = listOf(
        "hide in recents", "recent apps", "overview", "app switcher", "task switcher", "multitasking",
        "recents thumbnail", "preview",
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

private val privacyMapTiles = SettingsKnob(
    id = "privacy.map_tiles",
    screen = SettingsScreenKey.PRIVACY,
    section = R.string.settings_privacy_dest_sec,
    label = R.string.settings_privacy_tiles_label,
    subtitle = R.string.settings_privacy_tiles_sub,
    synonyms = listOf(
        "map", "tiles", "openstreetmap", "osm", "basemap", "exercise map", "route", "gps", "offline map",
    ),
)

private val privacyAnalyze = SettingsKnob(
    id = "privacy.analyze",
    screen = SettingsScreenKey.PRIVACY,
    section = R.string.settings_privacy_dest_sec,
    label = R.string.settings_privacy_analyze_label,
    subtitle = R.string.settings_privacy_analyze_sub,
    synonyms = listOf(
        "analyze", "analysis", "encrypted", "homomorphic", "fhe", "ckks", "polyphemus", "server", "face",
        "upload", "evaluation keys",
    ),
)

private val privacyAnalyzeUrl = SettingsKnob(
    id = "privacy.analyze_url",
    screen = SettingsScreenKey.PRIVACY,
    section = R.string.settings_privacy_dest_sec,
    label = R.string.settings_privacy_analyze_url_label,
    subtitle = R.string.settings_privacy_analyze_url_sub,
    synonyms = listOf(
        "analysis server", "server url", "backend", "address", "url", "host", "endpoint",
    ),
)

private val privacyDestinations = SettingsKnob(
    id = "privacy.destinations",
    screen = SettingsScreenKey.PRIVACY,
    section = R.string.settings_privacy_dest_sec,
    label = R.string.settings_privacy_dest_label,
    subtitle = R.string.settings_privacy_dest_sub,
    synonyms = listOf(
        "outbound", "destinations", "data sharing", "upload", "leaves the phone", "phone home",
        "telemetry", "tracking", "where data goes", "servers", "third party", "openstreetmap",
    ),
)

private val privacySystemBackup = SettingsKnob(
    id = "privacy.system_backup",
    screen = SettingsScreenKey.PRIVACY,
    section = R.string.settings_privacy_dest_sec,
    label = R.string.settings_privacy_sysbackup_label,
    subtitle = R.string.settings_privacy_sysbackup_sub,
    synonyms = listOf(
        "system backup", "cloud backup", "google backup", "google drive", "auto backup", "device transfer",
        "phone transfer", "new phone", "android backup", "allowbackup",
    ),
)

private val privacySystemBackupE2e = SettingsKnob(
    id = "privacy.system_backup_e2e",
    screen = SettingsScreenKey.PRIVACY,
    section = R.string.settings_privacy_dest_sec,
    label = R.string.settings_privacy_sysbackup_e2e_label,
    subtitle = R.string.settings_privacy_sysbackup_e2e_sub,
    synonyms = listOf(
        "end-to-end", "e2e", "encrypted backup", "encryption", "client-side encryption", "zero knowledge",
        "screen lock",
    ),
)

private val privacyMedNames = SettingsKnob(
    id = "privacy.med_hide_names",
    screen = SettingsScreenKey.PRIVACY,
    section = PRIVACY_SECTION,
    label = R.string.settings_privacy_med_names_label,
    subtitle = R.string.settings_privacy_med_names_sub,
    synonyms = listOf(
        "medication", "medicine", "pill", "drug", "reminder", "notification", "lock screen", "shade",
        "hide name",
    ),
)

private val privacyRecordSteps = SettingsKnob(
    id = "privacy.record_steps",
    screen = SettingsScreenKey.PRIVACY,
    section = PRIVACY_SECTION,
    label = R.string.settings_privacy_steps_label,
    subtitle = R.string.settings_privacy_steps_sub,
    synonyms = listOf(
        "steps", "step counter", "pedometer", "walking", "activity", "physical activity",
        "activity recognition", "motion", "sensor",
    ),
)

internal val settingsPrivacyKnobs = listOf(
    privacyOffline, privacyLock, privacyTimeout, privacyScreenshots, privacyRecents, privacyMedNames,
    privacyRecordSteps, privacyDestinations, privacyMapTiles, privacyAnalyze, privacyAnalyzeUrl,
    privacySystemBackup, privacySystemBackupE2e,
)
