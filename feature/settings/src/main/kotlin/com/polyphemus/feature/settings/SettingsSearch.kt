package com.polyphemus.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.hapticClickable
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.design.verticalScrollbar

/** Tall enough for a screen of hits, short enough to leave the hub's rows visible. */
private val RESULTS_MAX_HEIGHT = 320.dp

/** Grouped by destination breadcrumb, labels alone collide; recorded on tap, not keystroke. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SettingsSearchBar(
    index: List<SettingsKnob>,
    recent: List<String>,
    onOpen: (SettingsKnob) -> Unit,
    onRecordSearch: (String) -> Unit,
    onClearRecentSearches: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val resources = LocalContext.current.resources
    val locales = LocalConfiguration.current.locales
    val results = remember(query, index, locales) { searchSettings(query, index) { resources.getString(it) } }
    val haptics = rememberPolyphemusHaptics()

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.settings_search_label)) },
            singleLine = true,
            trailingIcon = {
                if (query.isNotEmpty()) {
                    TextButton(onClick = { haptics.perform(HapticEvent.Reject); query = "" }) { Text("x") }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )

        if (query.isBlank()) {
            if (recent.isNotEmpty()) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    recent.forEach { past ->
                        SuggestionChip(
                            onClick = { haptics.perform(HapticEvent.Tap); query = past },
                            label = { Text(past) },
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.settings_search_recent),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { haptics.perform(HapticEvent.Reject); onClearRecentSearches() }) {
                        Text(stringResource(R.string.settings_search_clear_recents))
                    }
                }
            }
            return@Column
        }

        if (results.isEmpty()) {
            Text(
                stringResource(R.string.settings_search_no_match, query.trim()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            )
            return@Column
        }

        Text(
            pluralStringResource(R.plurals.settings_search_count, results.size, results.size),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
        )
        // Bounded and independently scrollable so it can nest without fighting the outer scroll.
        val listState = rememberLazyListState()
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = RESULTS_MAX_HEIGHT)
                .verticalScrollbar(listState),
        ) {
            groupByScreen(results).forEach { (screen, knobs) ->
                item(key = "hdr-${screen.name}") {
                    Text(
                        stringResource(R.string.settings_search_group, stringResource(screen.breadcrumb)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                    )
                }
                items(knobs, key = { it.id }) { knob ->
                    ResultRow(knob) {
                        onRecordSearch(query.trim())
                        onOpen(knob)
                    }
                }
            }
        }
    }
}

/** Screens in first-hit order, each carrying its own hits in rank order. */
private fun groupByScreen(results: List<SettingsKnob>): List<Pair<SettingsScreenKey, List<SettingsKnob>>> {
    val grouped = LinkedHashMap<SettingsScreenKey, MutableList<SettingsKnob>>()
    results.forEach { grouped.getOrPut(it.screen) { mutableListOf() }.add(it) }
    return grouped.map { (screen, knobs) -> screen to knobs.toList() }
}

@Composable
private fun ResultRow(knob: SettingsKnob, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .hapticClickable(HapticEvent.Tap, onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 2.dp),
    ) {
        Text(stringResource(knob.label), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        val section = stringResource(knob.section)
        val subtitle = if (knob.subtitle == 0) "" else stringResource(knob.subtitle)
        val detail = listOf(section, subtitle).filter { it.isNotBlank() }.joinToString(" | ")
        if (detail.isNotEmpty()) {
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                maxLines = 2,
            )
        }
    }
}
