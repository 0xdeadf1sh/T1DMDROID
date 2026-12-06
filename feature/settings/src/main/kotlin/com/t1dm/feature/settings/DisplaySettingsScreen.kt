package com.t1dm.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.t1dm.core.model.TempUnit
import com.t1dm.core.model.UnitSpace

/** Theme/font/haptic ids are opaque strings: no design/alerts type crosses this signature. */
@Composable
fun DisplaySettingsScreen(
    diabeticMode: Boolean,
    onSetDiabeticMode: (Boolean) -> Unit,
    languageOptions: List<Pair<String, String>>,
    selectedLanguage: String,
    onSelectLanguage: (String) -> Unit,
    unitSpace: UnitSpace,
    targetLow: Int,
    targetHigh: Int,
    animationsEnabled: Boolean,
    volumeNavEnabled: Boolean,
    showSensorNames: Boolean,
    backgroundAlphaPct: Int,
    themeOptions: List<Pair<String, String>>,
    selectedThemeId: String,
    fontOptions: List<Pair<String, String>>,
    selectedFontId: String,
    temperatureUnit: TempUnit,
    hapticOptions: List<Pair<String, String>>,
    selectedHaptic: String,
    onSetUnitSpace: (UnitSpace) -> Unit,
    onSetTargetRange: (low: Int, high: Int) -> Unit,
    onSetAnimationsEnabled: (Boolean) -> Unit,
    onSetVolumeNavEnabled: (Boolean) -> Unit,
    onSetShowSensorNames: (Boolean) -> Unit,
    onSetBackgroundAlpha: (Int) -> Unit,
    onSelectTheme: (String) -> Unit,
    onSelectFont: (String) -> Unit,
    onSetTemperatureUnit: (TempUnit) -> Unit,
    onSelectHaptic: (String) -> Unit,
    onPreviewHaptic: (String) -> Unit = {},
) {
    SettingsScaffold(SettingsScreenKey.DISPLAY) {
        SettingsSectionHeader(displayMode.section)
        ChipPicker(
            displayMode,
            listOf(
                false to stringResource(R.string.settings_display_mode_general),
                true to stringResource(R.string.settings_display_mode_diabetic),
            ),
            diabeticMode,
        ) { onSetDiabeticMode(it) }

        SettingsSectionHeader(displayLanguage.section)
        DropdownPicker(displayLanguage, languageOptions, selectedLanguage) { onSelectLanguage(it) }

        SettingsSectionHeader(displayTheme.section)
        ChipPicker(displayTheme, themeOptions, selectedThemeId) { onSelectTheme(it) }

        SettingsSectionHeader(displayBackgroundOpacity.section)
        SettingsNote(R.string.settings_display_note_background)
        IntStepper(displayBackgroundOpacity, backgroundAlphaPct, "%", step = 5, min = 0, max = 100) { onSetBackgroundAlpha(it) }

        SettingsSectionHeader(displayFont.section)
        ChipPicker(displayFont, fontOptions, selectedFontId) { onSelectFont(it) }

        SettingsSectionHeader(displayGlucoseUnit.section)
        ChipPicker(
            displayGlucoseUnit,
            listOf(
                UnitSpace.MgDl to "mg/dL",
                UnitSpace.MmolL to "mmol/L",
                UnitSpace.Kovatchev to stringResource(R.string.settings_display_unit_kovatchev),
            ),
            unitSpace,
        ) { onSetUnitSpace(it) }

        SettingsSectionHeader(displayTargetLow.section)
        SettingsNote(R.string.settings_display_note_target)
        IntStepper(displayTargetLow, targetLow, "mg/dL", step = 5, min = 0) { onSetTargetRange(it, targetHigh) }
        IntStepper(displayTargetHigh, targetHigh, "mg/dL", step = 5, min = 0) { onSetTargetRange(targetLow, it) }

        SettingsSectionHeader(displayTemperatureUnit.section)
        SettingsNote(R.string.settings_display_note_temperature)
        ChipPicker(
            displayTemperatureUnit,
            listOf(
                TempUnit.CELSIUS to stringResource(R.string.settings_display_temp_celsius),
                TempUnit.FAHRENHEIT to stringResource(R.string.settings_display_temp_fahrenheit),
                TempUnit.KELVIN to stringResource(R.string.settings_display_temp_kelvin),
            ),
            temperatureUnit,
        ) { onSetTemperatureUnit(it) }

        SettingsSectionHeader(displaySensorNames.section)
        ToggleRow(displaySensorNames, showSensorNames) { onSetShowSensorNames(it) }

        SettingsSectionHeader(displayAnimations.section)
        ToggleRow(displayAnimations, animationsEnabled) { onSetAnimationsEnabled(it) }

        SettingsSectionHeader(displayVolumeNav.section)
        SettingsNote(R.string.settings_display_note_volume)
        ToggleRow(displayVolumeNav, volumeNavEnabled) { onSetVolumeNavEnabled(it) }

        SettingsSectionHeader(displayHaptics.section)
        SettingsNote(R.string.settings_display_note_haptics)
        // The preview is this picker's feedback; a detent would tick at the level being replaced.
        ChipPicker(displayHaptics, hapticOptions, selectedHaptic, tickOnSelect = false) {
            onPreviewHaptic(it)
            onSelectHaptic(it)
        }
    }
}

private val displayMode = SettingsKnob(
    id = "display.mode",
    screen = SettingsScreenKey.DISPLAY,
    section = R.string.settings_display_sec_mode,
    label = R.string.settings_display_mode_label,
    subtitle = R.string.settings_display_mode_sub,
    synonyms = listOf(
        "mode", "general", "diabetic", "diabetes", "t1d", "cgm", "bg", "glucose", "twin",
        "start page", "home", "default", "bar", "sensor panel",
    ),
)

private val displayLanguage = SettingsKnob(
    id = "display.language",
    screen = SettingsScreenKey.DISPLAY,
    section = R.string.settings_display_sec_language,
    label = R.string.settings_display_language_label,
    subtitle = R.string.settings_display_language_sub,
    synonyms = listOf(
        "language", "lang", "locale", "translation", "translate", "english", "german", "deutsch",
        "sprache", "french", "francais", "langue", "turkish", "turkce", "dil",
    ),
)

private val displayTheme = SettingsKnob(
    id = "display.theme",
    screen = SettingsScreenKey.DISPLAY,
    section = R.string.settings_display_sec_theme,
    label = R.string.settings_display_theme_label,
    subtitle = R.string.settings_display_theme_sub,
    synonyms = listOf(
        "theme", "colour", "color", "colours", "colors", "palette", "skin", "appearance", "look",
        "dark", "light", "polyphemus", "night", "tron", "umbrella", "hello kitty", "accent", "style", "recolour",
    ),
)

private val displayBackgroundOpacity = SettingsKnob(
    id = "display.background_opacity",
    screen = SettingsScreenKey.DISPLAY,
    section = R.string.settings_display_sec_background,
    label = R.string.settings_display_background_label,
    subtitle = R.string.settings_display_background_sub,
    synonyms = listOf(
        "background", "backdrop", "wallpaper", "motif", "image", "picture", "opacity", "alpha",
        "transparency", "faint", "dim", "grid", "watermark",
    ),
)

private val displayFont = SettingsKnob(
    id = "display.font",
    screen = SettingsScreenKey.DISPLAY,
    section = R.string.settings_display_sec_font,
    label = R.string.settings_display_font_label,
    subtitle = R.string.settings_display_font_sub,
    synonyms = listOf("font", "typeface", "type", "text", "lettering", "monospace", "mono", "ofl", "typography"),
)

private val displayGlucoseUnit = SettingsKnob(
    id = "display.glucose_unit",
    screen = SettingsScreenKey.DISPLAY,
    section = R.string.settings_display_sec_glucose_unit,
    label = R.string.settings_display_glucose_unit_label,
    subtitle = R.string.settings_display_glucose_unit_sub,
    synonyms = listOf(
        "unit", "units", "mgdl", "mg/dl", "milligrams", "mmol", "mmoll", "mmol/l", "millimoles",
        "si", "kovatchev", "risk", "risk space", "glucose unit", "measurement",
    ),
)

private val displayTargetLow = SettingsKnob(
    id = "display.target_low",
    screen = SettingsScreenKey.DISPLAY,
    section = R.string.settings_display_sec_target,
    label = R.string.settings_display_target_low_label,
    subtitle = R.string.settings_display_target_low_sub,
    synonyms = listOf(
        "target", "target range", "in range", "in-range", "time in range", "tir", "band", "goal",
        "stats", "a1c", "hba1c", "gmi", "green band", "low",
    ),
)

private val displayTargetHigh = SettingsKnob(
    id = "display.target_high",
    screen = SettingsScreenKey.DISPLAY,
    section = R.string.settings_display_sec_target,
    label = R.string.settings_display_target_high_label,
    subtitle = R.string.settings_display_target_high_sub,
    synonyms = listOf(
        "target", "target range", "in range", "in-range", "time in range", "tir", "band", "goal",
        "stats", "a1c", "hba1c", "gmi", "green band", "high",
    ),
)

private val displayTemperatureUnit = SettingsKnob(
    id = "display.temperature_unit",
    screen = SettingsScreenKey.DISPLAY,
    section = R.string.settings_display_sec_temperature,
    label = R.string.settings_display_temperature_label,
    subtitle = R.string.settings_display_temperature_sub,
    synonyms = listOf(
        "temperature", "temp", "celsius", "centigrade", "fahrenheit", "kelvin", "degrees",
        "thermometer", "heat", "unit",
    ),
)

private val displaySensorNames = SettingsKnob(
    id = "display.sensor_names",
    screen = SettingsScreenKey.DISPLAY,
    section = R.string.settings_display_sec_privacy,
    label = R.string.settings_display_sensor_names_label,
    subtitle = R.string.settings_display_sensor_names_sub,
    synonyms = listOf(
        "sensor name", "sensor names", "serial", "serial number", "privacy", "hide", "anonymise",
        "anonymize", "redact", "screenshot", "identifier", "device name", "mask",
    ),
)

private val displayAnimations = SettingsKnob(
    id = "display.animations",
    screen = SettingsScreenKey.DISPLAY,
    section = R.string.settings_display_sec_motion,
    label = R.string.settings_display_animations_label,
    subtitle = R.string.settings_display_animations_sub,
    synonyms = listOf(
        "animation", "animations", "motion", "movement", "static", "still", "reduce motion",
        "transitions", "crossfade", "effects", "accessibility",
    ),
)

private val displayVolumeNav = SettingsKnob(
    id = "display.volume_nav",
    screen = SettingsScreenKey.DISPLAY,
    section = R.string.settings_display_sec_hardware_keys,
    label = R.string.settings_display_volume_nav_label,
    subtitle = R.string.settings_display_volume_nav_sub,
    synonyms = listOf(
        "volume", "volume key", "volume keys", "volume button", "volume buttons", "hardware key",
        "hardware keys", "button", "buttons", "shortcut", "shortcuts", "jump", "navigate",
        "navigation", "meals", "insulin", "up", "down", "physical",
    ),
)

private val displayHaptics = SettingsKnob(
    id = "display.haptics",
    screen = SettingsScreenKey.DISPLAY,
    section = R.string.settings_display_sec_haptics,
    label = R.string.settings_display_haptics_label,
    subtitle = R.string.settings_display_haptics_sub,
    synonyms = listOf(
        "haptic", "haptics", "buzz", "rumble", "vibrate", "vibration", "touch feedback", "taptic",
        "feel", "force feedback", "intensity", "strength", "silent",
    ),
)

internal val settingsDisplayKnobs = listOf(
    displayMode,
    displayLanguage,
    displayTheme,
    displayBackgroundOpacity,
    displayFont,
    displayGlucoseUnit,
    displayTargetLow,
    displayTargetHigh,
    displayTemperatureUnit,
    displaySensorNames,
    displayAnimations,
    displayVolumeNav,
    displayHaptics,
)
