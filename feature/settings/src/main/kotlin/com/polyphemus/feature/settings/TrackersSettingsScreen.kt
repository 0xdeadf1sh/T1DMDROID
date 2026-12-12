package com.polyphemus.feature.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.rememberPolyphemusHaptics

/** One Health tracker; [label] comes from the module that owns it. */
class TrackerRow(val id: String, val label: String, val on: Boolean)

/** Off hides a tracker everywhere and stops its reminders; its rows stay stored. */
@Composable
fun TrackersSettingsScreen(
    rows: List<TrackerRow>,
    onSet: (id: String, on: Boolean) -> Unit,
    recordSteps: Boolean,
    onSetRecordSteps: (Boolean) -> Unit,
) {
    SettingsScaffold(SettingsScreenKey.TRACKERS) {
        SettingsNote(R.string.settings_trackers_note)
        SettingsAnchor(trackersList) {
            rows.forEach { r -> TrackerSwitch(r.label, r.on) { onSet(r.id, it) } }
        }
        ToggleRow(trackersSteps, recordSteps) { onSetRecordSteps(it) }
    }
}

@Composable
private fun TrackerSwitch(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val haptics = rememberPolyphemusHaptics()
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = on, onCheckedChange = { haptics.toggled(it); onChange(it) })
    }
}

private val TRACKERS_SECTION = R.string.settings_trackers_sec

private val trackersList = SettingsKnob(
    id = "trackers.list",
    screen = SettingsScreenKey.TRACKERS,
    section = TRACKERS_SECTION,
    label = R.string.settings_trackers_list_label,
    subtitle = R.string.settings_trackers_note,
    synonyms = listOf(
        "trackers", "health", "weight", "sleep", "blood pressure", "medications", "caffeine", "alcohol",
        "temperature", "spo2", "ketone", "cholesterol", "hba1c", "hide", "show", "choose",
    ),
)

private val trackersSteps = SettingsKnob(
    id = "trackers.steps",
    screen = SettingsScreenKey.TRACKERS,
    section = TRACKERS_SECTION,
    label = R.string.settings_privacy_steps_label,
    subtitle = R.string.settings_privacy_steps_sub,
    synonyms = listOf("steps", "step counter", "pedometer"),
)

internal val settingsTrackersKnobs = listOf(trackersList, trackersSteps)
