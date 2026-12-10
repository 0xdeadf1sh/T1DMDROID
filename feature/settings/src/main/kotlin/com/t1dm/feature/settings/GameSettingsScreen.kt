package com.t1dm.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.t1dm.core.model.GamePropDensity
import com.t1dm.core.model.RunPrefs

@Composable
fun GameSettingsScreen(
    props: GamePropDensity,
    onSetProps: (GamePropDensity) -> Unit,
    run: RunPrefs,
    onSetRun: (RunPrefs) -> Unit,
) {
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
        SettingsSectionHeader(RUN_SECTION)
        ToggleRow(runMusic, run.music) { onSetRun(run.copy(music = it)) }
        ToggleRow(runEffects, run.effects) { onSetRun(run.copy(effects = it)) }
        ToggleRow(runStats, run.stats) { onSetRun(run.copy(stats = it)) }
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
