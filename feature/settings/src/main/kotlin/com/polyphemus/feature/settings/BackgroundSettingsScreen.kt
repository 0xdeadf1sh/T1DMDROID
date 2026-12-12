package com.polyphemus.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.rememberPolyphemusHaptics

/** Read live from the OS; null where this phone or Android version lacks the control. */
data class BackgroundAccess(
    val batteryUnrestricted: Boolean,
    val exactAlarms: Boolean?,
    val notifications: Boolean,
    val fullScreenAlerts: Boolean?,
    /** The maker's own background page, by the maker's name for it. */
    val vendorPage: String?,
)

enum class BackgroundFix { BATTERY, EXACT_ALARMS, NOTIFICATIONS, FULL_SCREEN_ALERTS, VENDOR }

@Composable
fun BackgroundSettingsScreen(access: BackgroundAccess, onFix: (BackgroundFix) -> Unit) {
    SettingsScaffold(SettingsScreenKey.BACKGROUND) {
        SettingsAnchor(bgBattery) {
            val ok = access.batteryUnrestricted
            AccessRow(
                stringResource(bgBattery.label),
                stringResource(if (ok) R.string.settings_bg_unrestricted else R.string.settings_bg_restricted),
                ok,
            ) {
                onFix(BackgroundFix.BATTERY)
            }
        }
        access.exactAlarms?.let { ok ->
            SettingsAnchor(bgExactAlarms) {
                AccessRow(
                    stringResource(bgExactAlarms.label),
                    stringResource(if (ok) R.string.settings_bg_allowed else R.string.settings_bg_exact_denied),
                    ok,
                ) {
                    onFix(BackgroundFix.EXACT_ALARMS)
                }
            }
        }
        SettingsAnchor(bgNotifications) {
            val ok = access.notifications
            AccessRow(
                stringResource(bgNotifications.label),
                stringResource(if (ok) R.string.settings_bg_allowed else R.string.settings_bg_notif_blocked),
                ok,
            ) {
                onFix(BackgroundFix.NOTIFICATIONS)
            }
        }
        access.fullScreenAlerts?.let { ok ->
            SettingsAnchor(bgFullScreen) {
                AccessRow(
                    stringResource(bgFullScreen.label),
                    stringResource(if (ok) R.string.settings_bg_allowed else R.string.settings_bg_full_screen_denied),
                    ok,
                ) {
                    onFix(BackgroundFix.FULL_SCREEN_ALERTS)
                }
            }
        }
        access.vendorPage?.let { page ->
            SettingsAnchor(bgVendor) {
                AccessRow(page, stringResource(R.string.settings_bg_vendor_status), ok = true) { onFix(BackgroundFix.VENDOR) }
            }
        }
    }
}

@Composable
private fun AccessRow(label: String, status: String, ok: Boolean, onClick: () -> Unit) {
    val haptics = rememberPolyphemusHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { haptics.perform(HapticEvent.NavSwitch); onClick() }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(
                status,
                style = MaterialTheme.typography.bodySmall,
                color = if (ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
        }
        Text(">", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val BACKGROUND_SECTION = R.string.settings_bg_sec

private val bgBattery = SettingsKnob(
    id = "background.battery",
    screen = SettingsScreenKey.BACKGROUND,
    section = BACKGROUND_SECTION,
    label = R.string.settings_bg_battery_label,
    subtitle = R.string.settings_bg_battery_sub,
    synonyms = listOf(
        "battery", "optimisation", "doze", "unrestricted", "restricted", "exempt", "whitelist", "killed",
        "background",
    ),
)

private val bgExactAlarms = SettingsKnob(
    id = "background.exact_alarms",
    screen = SettingsScreenKey.BACKGROUND,
    section = BACKGROUND_SECTION,
    label = R.string.settings_bg_exact_label,
    subtitle = R.string.settings_bg_exact_sub,
    synonyms = listOf("alarm", "exact", "schedule", "repeat", "timing", "late"),
)

private val bgNotifications = SettingsKnob(
    id = "background.notifications",
    screen = SettingsScreenKey.BACKGROUND,
    section = BACKGROUND_SECTION,
    label = R.string.settings_bg_notif_label,
    subtitle = R.string.settings_bg_notif_sub,
    synonyms = listOf("notification", "blocked", "permission", "alerts", "shade"),
)

private val bgFullScreen = SettingsKnob(
    id = "background.full_screen",
    screen = SettingsScreenKey.BACKGROUND,
    section = BACKGROUND_SECTION,
    label = R.string.settings_bg_full_screen_label,
    subtitle = R.string.settings_bg_full_screen_sub,
    synonyms = listOf("full screen", "fullscreen", "lock screen", "urgent", "intent", "wake"),
)

private val bgVendor = SettingsKnob(
    id = "background.vendor",
    screen = SettingsScreenKey.BACKGROUND,
    section = BACKGROUND_SECTION,
    label = R.string.settings_bg_vendor_label,
    subtitle = R.string.settings_bg_vendor_sub,
    synonyms = listOf(
        "autostart", "auto start", "auto launch", "app launch", "sleeping apps", "background startup",
        "xiaomi", "miui", "hyperos", "samsung", "oneplus", "oppo", "realme", "vivo", "huawei", "honor",
    ),
)

internal val settingsBackgroundKnobs = listOf(bgBattery, bgExactAlarms, bgNotifications, bgFullScreen, bgVendor)
