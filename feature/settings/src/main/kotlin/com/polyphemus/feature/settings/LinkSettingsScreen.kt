package com.polyphemus.feature.settings

import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.rememberPolyphemusHaptics

/** Pairing, SAS, key rotation and unpair live in the Security panel; this only routes there. */
@Composable
fun LinkSettingsScreen(
    /** (advertised name, link phase), one per pairing. */
    devices: List<Pair<String, String>>,
    onOpenSecurity: () -> Unit = {},
) {
    SettingsScaffold(SettingsScreenKey.LINK) {
        Text(stringResource(R.string.settings_link_glance), style = MaterialTheme.typography.bodyMedium)
        if (devices.isEmpty()) Text(stringResource(R.string.settings_link_nothing_paired), style = MaterialTheme.typography.bodyLarge)
        devices.forEach { (name, phase) -> Text("$name: $phase", style = MaterialTheme.typography.bodyLarge) }

        val haptics = rememberPolyphemusHaptics()
        SettingsAnchor(linkPairing) {
            Button(
                onClick = { haptics.perform(HapticEvent.NavSwitch); onOpenSecurity() },
            ) { Text(stringResource(R.string.settings_link_open_security)) }
        }
    }
}

private val linkPairing = SettingsKnob(
    id = "watch.pairing",
    screen = SettingsScreenKey.LINK,
    section = R.string.settings_link_sec,
    label = R.string.settings_link_pairing_label,
    subtitle = R.string.settings_link_pairing_sub,
    synonyms = listOf(
        "link", "watch", "wrist", "receiver", "esp32", "esp32-c3", "accessory", "pair", "pairing", "unpair", "bond",
        "keys", "key rotation", "sas", "encryption", "x25519", "aes", "glance", "wearable",
        "security", "crypto", "desktop", "wallpaper", "kde", "peripheral",
    ),
)

internal val settingsLinkKnobs = listOf(linkPairing)
