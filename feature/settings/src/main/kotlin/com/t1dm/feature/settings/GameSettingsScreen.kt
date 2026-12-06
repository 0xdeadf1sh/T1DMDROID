package com.t1dm.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.t1dm.core.model.GamePropDensity

@Composable
fun GameSettingsScreen(
    props: GamePropDensity,
    onSetProps: (GamePropDensity) -> Unit,
) {
    SettingsScaffold(SettingsScreenKey.GAMES) {
        ChipPicker(
            gameProps,
            listOf(
                GamePropDensity.Sparse to stringResource(R.string.settings_games_sparse),
                GamePropDensity.Busy to stringResource(R.string.settings_games_busy),
            ),
            props,
        ) { onSetProps(it) }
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

internal val settingsGameKnobs = listOf(gameProps)
