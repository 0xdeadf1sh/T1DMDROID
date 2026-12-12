package com.polyphemus.feature.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.rememberPolyphemusHaptics

/** One manifest permission, as the OS reports it now. [name] is the full manifest name. */
data class PermissionRow(val name: String, val granted: Boolean)

/** Read-only; a tap opens the system page where grants change. */
@Composable
fun PermissionsScreen(rows: List<PermissionRow>, onOpenSystem: () -> Unit) {
    val haptics = rememberPolyphemusHaptics()
    SettingsScaffold(SettingsScreenKey.PERMISSIONS) {
        rows.forEach { row ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { haptics.perform(HapticEvent.NavSwitch); onOpenSystem() }
                    .padding(vertical = 8.dp),
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(row.name.substringAfterLast('.'), style = MaterialTheme.typography.bodyLarge)
                    permissionReason(row.name)?.let {
                        Text(
                            stringResource(it),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    stringResource(if (row.granted) R.string.settings_perm_granted else R.string.settings_perm_denied),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (row.granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@StringRes
private fun permissionReason(name: String): Int? = when (name.substringAfterLast('.')) {
    "INTERNET" -> R.string.settings_perm_internet
    "ACCESS_NETWORK_STATE" -> R.string.settings_perm_network_state
    "BLUETOOTH_SCAN" -> R.string.settings_perm_bt_scan
    "BLUETOOTH_CONNECT" -> R.string.settings_perm_bt_connect
    "ACTIVITY_RECOGNITION" -> R.string.settings_perm_activity
    "POST_NOTIFICATIONS" -> R.string.settings_perm_notifications
    "POST_PROMOTED_NOTIFICATIONS" -> R.string.settings_perm_promoted
    "VIBRATE" -> R.string.settings_perm_vibrate
    "WAKE_LOCK" -> R.string.settings_perm_wake_lock
    "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" -> R.string.settings_perm_battery
    "RECEIVE_BOOT_COMPLETED" -> R.string.settings_perm_boot
    "NFC" -> R.string.settings_perm_nfc
    "USE_FULL_SCREEN_INTENT" -> R.string.settings_perm_full_screen
    "ACCESS_NOTIFICATION_POLICY" -> R.string.settings_perm_dnd
    "USE_EXACT_ALARM", "SCHEDULE_EXACT_ALARM" -> R.string.settings_perm_exact_alarm
    "FOREGROUND_SERVICE" -> R.string.settings_perm_fgs
    "FOREGROUND_SERVICE_CONNECTED_DEVICE" -> R.string.settings_perm_fgs_device
    "FOREGROUND_SERVICE_DATA_SYNC" -> R.string.settings_perm_fgs_data_sync
    "FOREGROUND_SERVICE_LOCATION" -> R.string.settings_perm_fgs_location
    "CAMERA" -> R.string.settings_perm_camera
    "ACCESS_FINE_LOCATION" -> R.string.settings_perm_fine_location
    "ACCESS_COARSE_LOCATION" -> R.string.settings_perm_coarse_location
    "USE_BIOMETRIC" -> R.string.settings_perm_biometric
    "DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" -> R.string.settings_perm_internal_broadcast
    else -> null
}

internal val settingsPermissionsKnobs = listOf(
    SettingsKnob(
        id = "permissions.list",
        screen = SettingsScreenKey.PERMISSIONS,
        section = R.string.settings_perm_sec,
        label = R.string.settings_perm_label,
        subtitle = R.string.settings_perm_sub,
        synonyms = listOf(
            "permission", "permissions", "access", "camera", "location", "gps", "bluetooth",
            "notifications", "activity recognition", "steps", "granted", "privacy",
        ),
        anchored = false,
    ),
)
