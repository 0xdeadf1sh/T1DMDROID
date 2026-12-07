package com.t1dm.feature.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.rememberT1dmHaptics

class TrackerChoice(val id: String, val label: String, val on: Boolean)

/** Shown once, on the first Health visit; Settings › Trackers changes it later. */
@Composable
fun TrackerChooser(
    choices: List<TrackerChoice>,
    onSet: (id: String, on: Boolean) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberT1dmHaptics()
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "title") { Text(stringResource(R.string.health_trackers_title), style = MaterialTheme.typography.titleMedium) }
        items(choices, key = { it.id }) { c ->
            Row(Modifier.healthCard(), verticalAlignment = Alignment.CenterVertically) {
                Text(c.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Switch(checked = c.on, onCheckedChange = { haptics.toggled(it); onSet(c.id, it) })
            }
        }
        item(key = "done") {
            Button(onClick = { haptics.perform(HapticEvent.Commit); onDone() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.health_ok))
            }
        }
    }
}
