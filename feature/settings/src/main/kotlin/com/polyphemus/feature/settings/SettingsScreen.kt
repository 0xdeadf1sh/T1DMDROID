package com.polyphemus.feature.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** Hub: rows only navigate; search field pinned outside scaffold, stays reachable scrolling. */
@Composable
fun SettingsScreen(
    onOpenDisplay: () -> Unit = {},
    onOpenGraph: () -> Unit = {},
    onOpenGames: () -> Unit = {},
    onOpenAlarmThresholds: () -> Unit = {},
    onOpenSignalSafety: () -> Unit = {},
    onOpenAlerts: () -> Unit = {},
    onOpenForecast: () -> Unit = {},
    onOpenCalculator: () -> Unit = {},
    onOpenCurveParams: () -> Unit = {},
    onOpenModels: () -> Unit = {},
    onOpenCgm: () -> Unit = {},
    onOpenNightscout: () -> Unit = {},
    onOpenLink: () -> Unit = {},
    onOpenPolyphemus: () -> Unit = {},
    onOpenPower: () -> Unit = {},
    onOpenBackground: () -> Unit = {},
    onOpenPrivacy: () -> Unit = {},
    onOpenPermissions: () -> Unit = {},
    onOpenTrackers: () -> Unit = {},
    onOpenData: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onOpenBiohacker: () -> Unit = {},
    onOpenDeviceTemp: () -> Unit = {},
    /** Newest first; persisted by `:app`. */
    recentSearches: List<String> = emptyList(),
    onOpenKnob: (SettingsKnob) -> Unit = {},
    onRecordSearch: (String) -> Unit = {},
    onClearRecentSearches: () -> Unit = {},
    // False in public flavor: fail-open biohacker override compiled out, row withheld not inert.
    biohackerModeSupported: Boolean = true,
    // The games are easter eggs: their row stays hidden until one has been found.
    gamesFound: Boolean = false,
) {
    Column(Modifier.fillMaxSize()) {
        SettingsSearchBar(
            index = SettingsIndex.visible(biohackerModeSupported, gamesFound),
            recent = recentSearches,
            onOpen = onOpenKnob,
            onRecordSearch = onRecordSearch,
            onClearRecentSearches = onClearRecentSearches,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        )
        Box(Modifier.weight(1f)) {
            SettingsScaffold(SettingsScreenKey.ROOT) {
                SettingsSectionHeader(stringResource(R.string.settings_hub_display))
                SettingsNavRow(stringResource(R.string.settings_hub_display_row), stringResource(R.string.settings_hub_display_row_sub), onClick = onOpenDisplay)
                SettingsNavRow(stringResource(R.string.settings_hub_graph_row), stringResource(R.string.settings_hub_graph_row_sub), onClick = onOpenGraph)
                if (gamesFound) {
                    SettingsNavRow(stringResource(R.string.settings_hub_games_row), stringResource(R.string.settings_hub_games_row_sub), onClick = onOpenGames)
                }

                SettingsSectionHeader(stringResource(R.string.settings_hub_alarms))
                SettingsNavRow(stringResource(R.string.settings_hub_thresholds_row), stringResource(R.string.settings_hub_thresholds_row_sub), onClick = onOpenAlarmThresholds)
                SettingsNavRow(stringResource(R.string.settings_hub_signal_row), stringResource(R.string.settings_hub_signal_row_sub), onClick = onOpenSignalSafety)
                SettingsNavRow(stringResource(R.string.settings_hub_alerts_row), stringResource(R.string.settings_hub_alerts_row_sub), onClick = onOpenAlerts)
                SettingsNavRow(stringResource(R.string.settings_hub_device_temp_row), stringResource(R.string.settings_hub_device_temp_row_sub), onClick = onOpenDeviceTemp)

                SettingsSectionHeader(stringResource(R.string.settings_hub_forecast))
                SettingsNavRow(stringResource(R.string.settings_hub_forecast_row), stringResource(R.string.settings_hub_forecast_row_sub), onClick = onOpenForecast)
                SettingsNavRow(stringResource(R.string.settings_hub_calculator_row), stringResource(R.string.settings_hub_calculator_row_sub), onClick = onOpenCalculator)
                SettingsNavRow(stringResource(R.string.settings_hub_curves_row), stringResource(R.string.settings_hub_curves_row_sub), onClick = onOpenCurveParams)
                SettingsNavRow(stringResource(R.string.settings_hub_models_row), stringResource(R.string.settings_hub_models_row_sub), onClick = onOpenModels)

                SettingsSectionHeader(stringResource(R.string.settings_hub_devices))
                SettingsNavRow(stringResource(R.string.settings_hub_cgm_row), stringResource(R.string.settings_hub_cgm_row_sub), onClick = onOpenCgm)
                SettingsNavRow(stringResource(R.string.settings_hub_nightscout_row), stringResource(R.string.settings_hub_nightscout_row_sub), onClick = onOpenNightscout)
                SettingsNavRow(stringResource(R.string.settings_hub_link_row), stringResource(R.string.settings_hub_link_row_sub), onClick = onOpenLink)
                SettingsNavRow(stringResource(R.string.settings_hub_polyphemus_row), stringResource(R.string.settings_hub_polyphemus_row_sub), onClick = onOpenPolyphemus)
                SettingsNavRow(stringResource(R.string.settings_hub_power_row), stringResource(R.string.settings_hub_power_row_sub), onClick = onOpenPower)
                SettingsNavRow(stringResource(R.string.settings_hub_background_row), stringResource(R.string.settings_hub_background_row_sub), onClick = onOpenBackground)

                SettingsSectionHeader(stringResource(R.string.settings_hub_privacy))
                SettingsNavRow(stringResource(R.string.settings_hub_privacy_row), stringResource(R.string.settings_hub_privacy_row_sub), onClick = onOpenPrivacy)
                SettingsNavRow(stringResource(R.string.settings_hub_permissions_row), stringResource(R.string.settings_hub_permissions_row_sub), onClick = onOpenPermissions)
                SettingsNavRow(stringResource(R.string.settings_hub_trackers_row), stringResource(R.string.settings_hub_trackers_row_sub), onClick = onOpenTrackers)

                SettingsSectionHeader(stringResource(R.string.settings_hub_data))
                SettingsNavRow(stringResource(R.string.settings_hub_data_row), stringResource(R.string.settings_hub_data_row_sub), onClick = onOpenData)
                SettingsNavRow(stringResource(R.string.settings_hub_about_row), stringResource(R.string.settings_hub_about_row_sub), onClick = onOpenAbout)

                if (biohackerModeSupported) {
                    SettingsSectionHeader(stringResource(R.string.settings_hub_experimental))
                    SettingsNavRow(
                        stringResource(R.string.settings_hub_biohacker_mode_row),
                        stringResource(R.string.settings_hub_biohacker_mode_row_sub),
                        onClick = onOpenBiohacker,
                    )
                }
            }
        }
    }
}

/** Rendered by `:feature:models`, so these are whole-screen entries: a hit navigates and stops. */
internal val settingsModelsKnobs = listOf(
    SettingsKnob(
        id = "models.select",
        screen = SettingsScreenKey.MODELS,
        section = R.string.settings_models_section,
        label = R.string.settings_models_label,
        subtitle = R.string.settings_models_subtitle,
        synonyms = listOf(
            "model", "models", "checkpoint", "weights", "network", "executorch", "pte",
            "inference", "backend", "select model", "running model",
        ),
        anchored = false,
    ),
)
