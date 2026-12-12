package com.polyphemus.feature.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.ColorPicker
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.argbWithAlpha
import com.polyphemus.core.design.rememberHapticDetent
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.model.PaintTool
import kotlin.math.roundToInt

/** Decoration only: no stroke is read back by a calculator, a model channel, or an alarm. */
@Composable
internal fun PaintPalette(
    tool: PaintTool,
    erasing: Boolean,
    colorArgb: Int,
    canUndo: Boolean,
    canRedo: Boolean,
    onSelectTool: (PaintTool) -> Unit,
    onSelectEraser: () -> Unit,
    onOpenStyle: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
) {
    val haptics = rememberPolyphemusHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PaintTool.entries.forEach { t ->
            FilterChip(
                selected = !erasing && tool == t,
                onClick = { haptics.perform(HapticEvent.Tap); onSelectTool(t) },
                label = { Text(stringResource(paintToolRes(t))) },
            )
        }
        FilterChip(
            selected = erasing,
            onClick = { haptics.perform(HapticEvent.Tap); onSelectEraser() },
            label = { Text(stringResource(R.string.dashboard_paint_eraser)) },
        )
        // Full opacity deliberately: a highlighter's own alpha reads as the chip behind it.
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color(argbWithAlpha(colorArgb, 1f))),
            )
        }
        TextButton(onClick = { haptics.perform(HapticEvent.Tap); onOpenStyle() }) {
            Text(stringResource(R.string.dashboard_paint_colour))
        }
        TextButton(onClick = onUndo, enabled = canUndo) { Text(stringResource(R.string.dashboard_undo)) }
        TextButton(onClick = onRedo, enabled = canRedo) { Text(stringResource(R.string.dashboard_redo)) }
    }
}

@StringRes
private fun paintToolRes(tool: PaintTool): Int = when (tool) {
    PaintTool.FINE -> R.string.dashboard_paint_fine
    PaintTool.MARKER -> R.string.dashboard_paint_marker
    PaintTool.CHALK -> R.string.dashboard_paint_chalk
    PaintTool.HIGHLIGHTER -> R.string.dashboard_paint_highlighter
    PaintTool.BROAD -> R.string.dashboard_paint_broad
}

/** Width lives here not in the palette row: a slider inside a scrolling row is a gesture fight. */
@Composable
internal fun PaintStyleDialog(
    colorArgb: Int,
    widthDp: Float,
    onColorChange: (Int) -> Unit,
    onWidthChange: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = rememberPolyphemusHaptics()
    // No Warn/Reject unlike log confirmations: every edit already landed live; detent is whole dp.
    val widthDetent = rememberHapticDetent(HapticEvent.ScrubTick)
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { haptics.perform(HapticEvent.Tap); onDismiss() }) {
                Text(stringResource(R.string.dashboard_done))
            }
        },
        title = { Text(stringResource(R.string.dashboard_paint_style_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ColorPicker(colorArgb = colorArgb, onColorChange = onColorChange)
                Spacer(Modifier.height(14.dp))
                Text(
                    stringResource(R.string.dashboard_paint_width, "%.0f".format(widthDp)),
                    style = MaterialTheme.typography.labelLarge,
                )
                Slider(
                    value = widthDp,
                    onValueChange = { widthDetent.at(it.roundToInt()); onWidthChange(it) },
                    valueRange = PAINT_WIDTH_MIN_DP..PAINT_WIDTH_MAX_DP,
                )
            }
        },
    )
}

internal const val PAINT_WIDTH_MIN_DP = 1f

/** Plot box 164-178dp tall: past 120dp the cap radius exceeds half-height, dabs the whole panel. */
internal const val PAINT_WIDTH_MAX_DP = 120f

internal fun seedInk(tool: PaintTool, colorArgb: Int): Int = argbWithAlpha(colorArgb, tool.defaultAlpha)
