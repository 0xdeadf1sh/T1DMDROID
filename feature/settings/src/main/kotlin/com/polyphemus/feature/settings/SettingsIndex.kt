package com.polyphemus.feature.settings

import androidx.annotation.StringRes

/** Every knob in Settings, for search; shared controls need a SettingsKnob or it won't compile. */
data class SettingsKnob(
    /** Globally unique, hand-assigned: labels collide, so a derived id couldn't address a row. */
    val id: String,
    val screen: SettingsScreenKey,
    @StringRes val section: Int,
    @StringRes val label: Int,
    /** 0 = none. */
    @StringRes val subtitle: Int = 0,
    /** Lower-case English aliases, matched in every language; whole, by prefix and by substring. */
    val synonyms: List<String> = emptyList(),
    /** False for whole-screen entries with no in-page control to scroll to. */
    val anchored: Boolean = true,
)

/** [breadcrumb] is the trail BELOW the "Settings" root. */
enum class SettingsScreenKey(@StringRes val breadcrumb: Int, internal val indexed: Boolean = true) {
    ROOT(R.string.settings_crumb_root, indexed = false),
    DISPLAY(R.string.settings_crumb_display),
    GRAPH(R.string.settings_crumb_graph),
    GAMES(R.string.settings_crumb_games),
    ALARM_THRESHOLDS(R.string.settings_crumb_alarm_thresholds),
    SIGNAL(R.string.settings_crumb_signal),
    ALERTS(R.string.settings_crumb_alerts),
    DEVICE_TEMP(R.string.settings_crumb_device_temp),
    FORECAST(R.string.settings_crumb_forecast),
    CALCULATOR(R.string.settings_crumb_calculator),
    CURVES(R.string.settings_crumb_curves),
    MODELS(R.string.settings_crumb_models),
    CGM(R.string.settings_crumb_cgm),
    NIGHTSCOUT(R.string.settings_crumb_nightscout),
    LINK(R.string.settings_crumb_link),
    POLYPHEMUS(R.string.settings_crumb_polyphemus),
    POWER(R.string.settings_crumb_power),
    BACKGROUND(R.string.settings_crumb_background),
    PRIVACY(R.string.settings_crumb_privacy),
    TRACKERS(R.string.settings_crumb_trackers),
    PERMISSIONS(R.string.settings_crumb_permissions),
    DATA(R.string.settings_crumb_data),

    /** Rendered outside this module; indexed so a search for it still lands there. */
    BACKUP(R.string.settings_crumb_backup),
    ABOUT(R.string.settings_crumb_about),
    BIOHACKER_MODE(R.string.settings_crumb_biohacker_mode),
}

object SettingsIndex {
    /** Declaration order is the tie-break for equal scores, so it follows the hub's order. */
    val ALL: List<SettingsKnob> = buildList {
        addAll(settingsDisplayKnobs)
        addAll(settingsGraphKnobs)
        addAll(settingsGameKnobs)
        addAll(settingsAlarmThresholdKnobs)
        addAll(settingsSignalKnobs)
        addAll(settingsAlertKnobs)
        addAll(settingsDeviceTempKnobs)
        addAll(settingsForecastKnobs)
        addAll(settingsCalculatorKnobs)
        addAll(settingsCurveKnobs)
        addAll(settingsModelsKnobs)
        addAll(settingsCgmKnobs)
        addAll(settingsNightscoutKnobs)
        addAll(settingsLinkKnobs)
        addAll(settingsPolyphemusKnobs)
        addAll(settingsPowerKnobs)
        addAll(settingsBackgroundKnobs)
        addAll(settingsPrivacyKnobs)
        addAll(settingsTrackersKnobs)
        addAll(settingsPermissionsKnobs)
        addAll(settingsDataKnobs)
        addAll(settingsBackupKnobs)
        addAll(settingsAboutKnobs)
        addAll(settingsBiohackerModeKnobs)
    }

    private val byId: Map<String, SettingsKnob> = ALL.associateBy { it.id }

    fun byId(id: String): SettingsKnob? = byId[id]

    /** Search withholds what the hub hides: biohacker mode (public build), games till found. */
    fun visible(biohackerModeSupported: Boolean, gamesFound: Boolean = true): List<SettingsKnob> =
        ALL.filterNot {
            (!biohackerModeSupported && it.screen == SettingsScreenKey.BIOHACKER_MODE) ||
                (!gamesFound && it.screen == SettingsScreenKey.GAMES)
        }
}

/** Case-insensitive; worth: label > synonym > section > subtitle. [text] resolves a string id. */
fun searchSettings(query: String, index: List<SettingsKnob>, text: (Int) -> String): List<SettingsKnob> {
    val tokens = query.lowercase().split(' ', '\t', '\n', ',', '/').filter { it.isNotBlank() }
    if (tokens.isEmpty()) return emptyList()
    return index
        .mapIndexed { position, knob -> Triple(knob, scoreKnob(knob, tokens, text), position) }
        .filter { it.second > 0 }
        .sortedWith(compareByDescending<Triple<SettingsKnob, Int, Int>> { it.second }.thenBy { it.third })
        .map { it.first }
        .take(MAX_RESULTS)
}

private const val MAX_RESULTS = 40

private fun scoreKnob(knob: SettingsKnob, tokens: List<String>, text: (Int) -> String): Int {
    val label = text(knob.label)
    val section = text(knob.section)
    val subtitle = if (knob.subtitle == 0) "" else text(knob.subtitle)
    var total = 0
    for (t in tokens) {
        val best = maxOf(
            fieldScore(label, t, whole = 100, prefix = 82, word = 70, contains = 56),
            knob.synonyms.maxOfOrNull { fieldScore(it, t, whole = 66, prefix = 52, word = 48, contains = 40) } ?: 0,
            fieldScore(section, t, whole = 34, prefix = 30, word = 28, contains = 24),
            fieldScore(subtitle, t, whole = 20, prefix = 18, word = 17, contains = 14),
        )
        // AND across tokens.
        if (best == 0) return 0
        total += best
    }
    return total
}

private fun fieldScore(field: String, token: String, whole: Int, prefix: Int, word: Int, contains: Int): Int {
    if (field.isEmpty()) return 0
    val f = field.lowercase()
    return when {
        f == token -> whole
        f.startsWith(token) -> prefix
        hasWordStartingWith(f, token) -> word
        f.contains(token) -> contains
        else -> 0
    }
}

private fun hasWordStartingWith(field: String, token: String): Boolean {
    var i = field.indexOf(token)
    while (i >= 0) {
        if (i == 0 || !field[i - 1].isLetterOrDigit()) return true
        i = field.indexOf(token, i + 1)
    }
    return false
}
