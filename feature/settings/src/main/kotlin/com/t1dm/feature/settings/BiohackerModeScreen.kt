package com.t1dm.feature.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.LocalT1dmSemantics
import com.t1dm.core.design.rememberT1dmHaptics

/** [DangerBanner] is suppressed while biohacker mode is on, so the on state draws its own line. */
@Composable
fun BiohackerModeScreen(active: Boolean, onActivate: () -> Unit, onDeactivate: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberT1dmHaptics()
    SettingsScaffold(SettingsScreenKey.BIOHACKER_MODE) {
        if (active) {
            Text(
                stringResource(R.string.settings_biohacker_active),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = cs.error,
            )
            OutlinedButton(onClick = { haptics.perform(HapticEvent.Commit); onDeactivate() }) {
                Text(stringResource(R.string.settings_biohacker_disable))
            }
        } else {
            var accepted by remember { mutableStateOf(false) }
            DangerBanner(stringResource(R.string.settings_biohacker_warning))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = accepted, onCheckedChange = { accepted = it })
                Text(stringResource(R.string.settings_biohacker_ack), style = MaterialTheme.typography.bodyLarge)
            }
            Button(
                onClick = { haptics.perform(HapticEvent.Warn); onActivate() },
                enabled = accepted,
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.error,
                    contentColor = if (LocalT1dmSemantics.current.dark) Color.Black else Color.White,
                ),
            ) {
                Text(stringResource(R.string.settings_biohacker_enable), fontWeight = FontWeight.Bold)
            }
        }
    }
}

// Withheld in public flavor by SettingsIndex.visible; the override is compiled out there.

private val biohackerModeToggle = SettingsKnob(
    id = "biohacker_mode.toggle",
    screen = SettingsScreenKey.BIOHACKER_MODE,
    section = R.string.settings_biohacker_sec,
    label = R.string.settings_biohacker_label,
    subtitle = R.string.settings_biohacker_sub,
    synonyms = listOf(
        "biohacker", "biohacking", "fail open", "silence", "mute all", "disable alarms",
        "disable safety", "rails off", "override", "danger", "no warnings", "suppress",
    ),
    anchored = false,
)

internal val settingsBiohackerModeKnobs = listOf(biohackerModeToggle)
