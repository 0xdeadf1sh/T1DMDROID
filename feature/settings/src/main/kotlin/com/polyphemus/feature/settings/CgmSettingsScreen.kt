package com.polyphemus.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.SignalBars
import com.polyphemus.core.design.rememberHapticDetent
import com.polyphemus.core.model.CgmSourceDescriptor
import kotlin.math.roundToInt

@Composable
fun CgmSettingsScreen(
    activeSourceName: String?,
    activeStatus: String?,
    activeRssi: Int? = null,
    /** Null with no sensor on record. */
    warmupMin: Int? = null,
    onSetWarmupMin: (Int) -> Unit = {},
) {
    SettingsScaffold(SettingsScreenKey.CGM) {
        Text(stringResource(R.string.settings_cgm_active_source), style = MaterialTheme.typography.labelMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = activeSourceName?.let { "$it${activeStatus?.let { s -> " | $s" } ?: ""}" }
                    ?: stringResource(R.string.settings_cgm_none_yet),
                style = MaterialTheme.typography.bodyLarge,
            )
            activeRssi?.let { SignalBars(it) }
        }

        Text(
            stringResource(R.string.settings_cgm_controls_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
            modifier = Modifier.padding(top = 16.dp),
        )

        // Absent, not defaulted: with no sensor on record the slider would edit nothing.
        warmupMin?.let { SettingsAnchor(cgmWarmup) { SensorWarmupSection(it, onSetWarmupMin) } }
    }
}

/** Minutes. Governs only readings that arrive without a sensor-reported window. */
@Composable
private fun SensorWarmupSection(warmupMin: Int, onSet: (Int) -> Unit) {
    Text(stringResource(cgmWarmup.label), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 16.dp))
    Text(
        stringResource(R.string.settings_cgm_warmup_override),
        style = MaterialTheme.typography.bodySmall,
        color = LocalContentColor.current.copy(alpha = 0.7f),
    )
    Text(
        if (warmupMin == 0) stringResource(R.string.settings_cgm_warmup_off) else stringResource(R.string.settings_cgm_warmup_min, warmupMin),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
    )
    val minuteDetent = rememberHapticDetent()
    val range = CgmSourceDescriptor.WARMUP_WINDOW_RANGE
    Slider(
        value = warmupMin.toFloat(),
        onValueChange = {
            val minutes = (it / WARMUP_STEP_MIN).roundToInt() * WARMUP_STEP_MIN
            val clamped = minutes.coerceIn(range)
            minuteDetent.at(clamped)
            onSet(clamped)
        },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = (range.last - range.first) / WARMUP_STEP_MIN - 1,
    )
}

/** The 5-minute CGM grid quantum. */
private const val WARMUP_STEP_MIN = 5

private val cgmSource = SettingsKnob(
    id = "cgm.source",
    screen = SettingsScreenKey.CGM,
    section = R.string.settings_cgm_sec,
    label = R.string.settings_cgm_source_label,
    subtitle = R.string.settings_cgm_source_sub,
    synonyms = listOf(
        "cgm", "sensor", "aidex", "glucose sensor", "transmitter", "source", "connect", "pair",
        "activate", "reset sensor", "bluetooth", "gatt", "signal", "rssi", "device",
    ),
    anchored = false,
)

private val cgmWarmup = SettingsKnob(
    id = "cgm.warmup",
    screen = SettingsScreenKey.CGM,
    section = R.string.settings_cgm_sec,
    label = R.string.settings_cgm_warmup_label,
    subtitle = R.string.settings_cgm_warmup_sub,
    synonyms = listOf(
        "warm-up", "warmup", "warm up", "settling", "startup", "first readings", "grace",
    ),
)

internal val settingsCgmKnobs = listOf(cgmSource, cgmWarmup)
