package com.polyphemus.feature.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.model.GamePropDensity
import com.polyphemus.core.model.RunPrefs

@Composable
fun GameSettingsScreen(
    props: GamePropDensity,
    onSetProps: (GamePropDensity) -> Unit,
    run: RunPrefs,
    onSetRun: (RunPrefs) -> Unit,
    /** Whether Drive or Golf has a best saved; the reset is dead without one. */
    hasBests: Boolean = false,
    onResetBests: () -> Unit = {},
) {
    val haptics = rememberPolyphemusHaptics()
    var confirming by remember { mutableStateOf(false) }
    SettingsScaffold(SettingsScreenKey.GAMES) {
        SettingsSectionHeader(gameProps.section)
        ChipPicker(
            gameProps,
            listOf(
                GamePropDensity.Sparse to stringResource(R.string.settings_games_sparse),
                GamePropDensity.Busy to stringResource(R.string.settings_games_busy),
            ),
            props,
        ) { onSetProps(it) }
        TextButton(enabled = hasBests, onClick = { haptics.perform(HapticEvent.Tap); confirming = true }) {
            Text(stringResource(R.string.settings_games_reset_bests))
        }
        SettingsSectionHeader(RUN_SECTION)
        ToggleRow(runMusic, run.music) { onSetRun(run.copy(music = it)) }
        ToggleRow(runEffects, run.effects) { onSetRun(run.copy(effects = it)) }
        ToggleRow(runStats, run.stats) { onSetRun(run.copy(stats = it)) }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.settings_games_reset_bests_title)) },
            confirmButton = {
                TextButton(onClick = { haptics.perform(HapticEvent.Commit); confirming = false; onResetBests() }) {
                    Text(stringResource(R.string.settings_games_reset))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.settings_data_cancel)) }
            },
        )
    }
}

private val gameProps = SettingsKnob(
    id = "games.props",
    screen = SettingsScreenKey.GAMES,
    section = R.string.settings_games_sec_scenery,
    label = R.string.settings_games_props_label,
    subtitle = R.string.settings_games_props_sub,
    synonyms = listOf(
        "game", "games", "drive", "golf", "scenery", "props", "background", "clouds", "birds", "trees",
        "fossils", "signs", "sparse", "busy", "minigame",
    ),
)

private val RUN_SECTION = R.string.settings_games_sec_run

private val runMusic = SettingsKnob(
    id = "games.run.music",
    screen = SettingsScreenKey.GAMES,
    section = RUN_SECTION,
    label = R.string.settings_games_run_music_label,
    subtitle = R.string.settings_games_run_music_sub,
    synonyms = listOf("game", "runner", "twin", "music", "song", "soundtrack", "audio", "sound", "mute"),
)

private val runEffects = SettingsKnob(
    id = "games.run.effects",
    screen = SettingsScreenKey.GAMES,
    section = RUN_SECTION,
    label = R.string.settings_games_run_effects_label,
    subtitle = R.string.settings_games_run_effects_sub,
    synonyms = listOf("game", "runner", "twin", "effects", "sfx", "audio", "sound", "mute"),
)

private val runStats = SettingsKnob(
    id = "games.run.stats",
    screen = SettingsScreenKey.GAMES,
    section = RUN_SECTION,
    label = R.string.settings_games_run_stats_label,
    subtitle = R.string.settings_games_run_stats_sub,
    synonyms = listOf(
        "game", "runner", "twin", "stats", "fps", "frame rate", "frame time", "draw calls", "triangles",
        "performance", "debug", "overlay", "profiler",
    ),
)

internal val settingsGameKnobs = listOf(gameProps, runMusic, runEffects, runStats)
