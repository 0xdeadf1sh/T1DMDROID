package com.polyphemus.feature.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.rememberPolyphemusHaptics
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** mg/dL, stepped by 5. [smoothingWindow] filters the model's input channel, not just drawing. */
@Composable
fun GraphSettingsScreen(
    minMgdl: Int,
    maxMgdl: Int,
    windowHours: Int,
    windowPresets: List<Int>,
    onChange: (Int, Int) -> Unit,
    onSetWindow: (Int) -> Unit,
    smoothingWindow: Int,
    smoothingStops: List<Int>,
    onSetSmoothing: (Int) -> Unit,
    smoothingPreviewMgdl: DoubleArray = DoubleArray(0),
    smoothMgdl: ((DoubleArray, Int) -> DoubleArray)? = null,
) {
    SettingsScaffold(SettingsScreenKey.GRAPH) {
        SettingsSectionHeader(graphFloor.section)
        SettingsNote(R.string.settings_graph_note_axis)

        SettingsAnchor(graphFloor) {
            Stepper(
                label = stringResource(graphFloor.label),
                value = minMgdl,
                onDown = { onChange((minMgdl - 5).coerceAtLeast(0), maxMgdl) },
                onUp = { onChange((minMgdl + 5).coerceAtMost(maxMgdl - 5), maxMgdl) },
            )
        }
        SettingsAnchor(graphCeiling) {
            Stepper(
                label = stringResource(graphCeiling.label),
                value = maxMgdl,
                onDown = { onChange(minMgdl, (maxMgdl - 5).coerceAtLeast(minMgdl + 5)) },
                onUp = { onChange(minMgdl, maxMgdl + 5) },
            )
        }

        SettingsSectionHeader(graphWindow.section)
        SettingsAnchor(graphWindow) {
            val haptics = rememberPolyphemusHaptics()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                windowPresets.forEach { h ->
                    FilterChip(
                        selected = h == windowHours,
                        onClick = { haptics.perform(HapticEvent.SegmentTick); onSetWindow(h) },
                        label = { Text(stringResource(R.string.settings_graph_window_hours, h)) },
                    )
                }
            }
        }

        SettingsSectionHeader(graphSmoothing.section)
        SettingsAnchor(graphSmoothing) {
            SmoothingSection(
                window = smoothingWindow,
                stops = smoothingStops,
                onSet = onSetSmoothing,
                previewMgdl = smoothingPreviewMgdl,
                smoothMgdl = smoothMgdl,
            )
        }
    }
}

@Composable
private fun SmoothingSection(
    window: Int,
    stops: List<Int>,
    onSet: (Int) -> Unit,
    previewMgdl: DoubleArray,
    smoothMgdl: ((DoubleArray, Int) -> DoubleArray)?,
) {
    val haptics = rememberPolyphemusHaptics()
    Text(
        stringResource(R.string.settings_graph_smoothing_explain),
        style = MaterialTheme.typography.bodyMedium,
    )
    // Keyed on window: unkeyed remember seeds the thumb from placeholder, never persisted.
    val startIdx = stops.indexOf(window).coerceAtLeast(0)
    var sliderPos by remember(window) { mutableFloatStateOf(startIdx.toFloat()) }
    var lastIdx by remember(window) { mutableIntStateOf(startIdx) }
    Column {
        Slider(
            value = sliderPos,
            onValueChange = { raw ->
                sliderPos = raw
                val i = raw.roundToInt().coerceIn(0, stops.lastIndex)
                if (i != lastIdx) {
                    lastIdx = i
                    haptics.perform(HapticEvent.SegmentTick)
                    onSet(stops[i])
                }
            },
            valueRange = 0f..stops.lastIndex.toFloat(),
            steps = (stops.size - 2).coerceAtLeast(0),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                stringResource(R.string.settings_graph_smoothing_off),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            )
            Text(
                stringResource(R.string.settings_graph_smoothing_heavy),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            )
        }
    }

    if (smoothMgdl != null && previewMgdl.size >= 2) {
        // The smooth is a JNI hop; keep it off the composition thread.
        val smoothed by produceState<DoubleArray?>(null, previewMgdl, window) {
            value = withContext(Dispatchers.Default) {
                runCatching { smoothMgdl(previewMgdl, window) }.getOrNull()?.takeIf { it.size == previewMgdl.size }
            }
        }
        SmoothingPreview(previewMgdl, smoothed)
        Text(
            stringResource(R.string.settings_graph_smoothing_preview),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
        )
    }
}

@Composable
private fun SmoothingPreview(raw: DoubleArray, smoothed: DoubleArray?) {
    val rawColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
    val smoothColor = MaterialTheme.colorScheme.primary
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(96.dp),
    ) {
        var lo = Double.MAX_VALUE
        var hi = -Double.MAX_VALUE
        for (v in raw) { if (v < lo) lo = v; if (v > hi) hi = v }
        smoothed?.forEach { v -> if (v < lo) lo = v; if (v > hi) hi = v }
        if (!lo.isFinite() || !hi.isFinite()) return@Canvas
        val span = (hi - lo).takeIf { it > 1e-6 } ?: 1.0
        fun path(series: DoubleArray): Path = Path().apply {
            series.forEachIndexed { i, v ->
                val x = size.width * i / (series.size - 1).coerceAtLeast(1)
                val y = size.height * (1.0 - (v - lo) / span).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
        }
        drawPath(path(raw), rawColor, style = Stroke(width = 2f))
        smoothed?.let { drawPath(path(it), smoothColor, style = Stroke(width = 3f)) }
    }
}

@Composable
private fun Stepper(label: String, value: Int, onDown: () -> Unit, onUp: () -> Unit) {
    val haptics = rememberPolyphemusHaptics()
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        // I13 — the value flexes, not the ± buttons.
        OutlinedButton(onClick = { haptics.perform(HapticEvent.SegmentTick); onDown() }) { Text("-5") }
        Text(
            text = "$value mg/dL",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        Button(onClick = { haptics.perform(HapticEvent.SegmentTick); onUp() }) { Text("+5") }
    }
}

private val graphFloor = SettingsKnob(
    id = "graph.floor",
    screen = SettingsScreenKey.GRAPH,
    section = R.string.settings_graph_sec_axis,
    label = R.string.settings_graph_floor_label,
    subtitle = R.string.settings_graph_floor_sub,
    synonyms = listOf(
        "floor", "minimum", "min", "bottom", "lower bound", "y axis", "axis", "scale", "range",
        "graph range", "chart", "zoom",
    ),
)

private val graphCeiling = SettingsKnob(
    id = "graph.ceiling",
    screen = SettingsScreenKey.GRAPH,
    section = R.string.settings_graph_sec_axis,
    label = R.string.settings_graph_ceiling_label,
    subtitle = R.string.settings_graph_ceiling_sub,
    synonyms = listOf(
        "ceiling", "maximum", "max", "top", "upper bound", "y axis", "axis", "scale", "range",
        "graph range", "chart", "clip", "zoom",
    ),
)

private val graphWindow = SettingsKnob(
    id = "graph.window",
    screen = SettingsScreenKey.GRAPH,
    section = R.string.settings_graph_sec_window,
    label = R.string.settings_graph_window_label,
    subtitle = R.string.settings_graph_window_sub,
    synonyms = listOf(
        "window", "time window", "timespan", "span", "hours", "history", "3h", "6h", "12h", "24h",
        "default view", "x axis", "zoom", "period",
    ),
)

private val graphSmoothing = SettingsKnob(
    id = "graph.smoothing",
    screen = SettingsScreenKey.GRAPH,
    section = R.string.settings_graph_sec_smoothing,
    label = R.string.settings_graph_smoothing_label,
    subtitle = R.string.settings_graph_smoothing_sub,
    synonyms = listOf(
        "smoothing", "smooth", "filter", "savgol", "savitzky", "golay", "noise", "denoise",
        "jitter", "spiky", "input filter", "causal", "window", "moving average", "quadratic",
        "anchor", "off", "heavy",
    ),
)

internal val settingsGraphKnobs = listOf(graphFloor, graphCeiling, graphWindow, graphSmoothing)
