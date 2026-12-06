package com.t1dm.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/** Hours, each from the preceding landmark. Display-only: no §3.6 rail or gate reads them. */
@Composable
fun DeathClockSettingsScreen(
    dkaAfterIobZeroH: Double,
    comaAfterDkaH: Double,
    deathAfterComaH: Double,
    onSetDka: (Double) -> Unit,
    onSetComa: (Double) -> Unit,
    onSetDeath: (Double) -> Unit,
) {
    val h = stringResource(R.string.settings_unit_h)
    SettingsScaffold(SettingsScreenKey.DEATH_CLOCK) {
        SettingsNote(R.string.settings_death_clock_note)
        DoubleStepper(deathClockDka, dkaAfterIobZeroH, h, step = 0.5, min = 0.0) { onSetDka(it) }
        DoubleStepper(deathClockComa, comaAfterDkaH, h, step = 0.5, min = 0.0) { onSetComa(it) }
        DoubleStepper(deathClockDeath, deathAfterComaH, h, step = 0.5, min = 0.0) { onSetDeath(it) }
    }
}

private val DEATH_CLOCK_SECTION = R.string.settings_death_clock_sec

private val deathClockDka = SettingsKnob(
    id = "death_clock.dka",
    screen = SettingsScreenKey.DEATH_CLOCK,
    section = DEATH_CLOCK_SECTION,
    label = R.string.settings_death_clock_dka_label,
    subtitle = R.string.settings_death_clock_dka_sub,
    synonyms = listOf(
        "dka", "ketoacidosis", "ketones", "death clock", "countdown", "circadian", "projection",
        "iob zero", "insulin exhaustion", "hours", "morbid",
    ),
)

private val deathClockComa = SettingsKnob(
    id = "death_clock.coma",
    screen = SettingsScreenKey.DEATH_CLOCK,
    section = DEATH_CLOCK_SECTION,
    label = R.string.settings_death_clock_coma_label,
    subtitle = R.string.settings_death_clock_coma_sub,
    synonyms = listOf("coma", "unconscious", "dka", "death clock", "countdown", "circadian", "projection", "hours"),
)

private val deathClockDeath = SettingsKnob(
    id = "death_clock.death",
    screen = SettingsScreenKey.DEATH_CLOCK,
    section = DEATH_CLOCK_SECTION,
    label = R.string.settings_death_clock_death_label,
    subtitle = R.string.settings_death_clock_death_sub,
    synonyms = listOf("death", "die", "dying", "coma", "death clock", "countdown", "circadian", "projection", "hours"),
)

internal val settingsDeathClockKnobs = listOf(deathClockDka, deathClockComa, deathClockDeath)
