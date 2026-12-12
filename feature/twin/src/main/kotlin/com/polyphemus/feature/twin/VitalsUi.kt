package com.polyphemus.feature.twin

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.LocalPolyphemusSemantics
import com.polyphemus.core.design.iconStyleForTheme
import com.polyphemus.core.design.labelRes
import com.polyphemus.core.design.vitalIcon
import com.polyphemus.core.model.TwinVital

internal val OVERLAY_TEXT = Color(0xFFF5F5F5)
private val HALO = Shadow(Color.Black, Offset.Zero, blurRadius = 8f)

/** Bold, with a black halo: text drawn over the camera feed has no fixed background. */
internal fun TextStyle.onCamera(): TextStyle = copy(fontWeight = FontWeight.Bold, shadow = HALO)

/** [icon] inside a ring whose arc is [confidence], 0..1; a bare ring when [icon] is null. */
@Composable
internal fun ConfidenceIcon(
    icon: ImageVector?,
    label: String,
    confidence: Float,
    tint: Color,
    size: Dp,
    modifier: Modifier = Modifier,
    onCamera: Boolean = false,
) {
    val track = if (onCamera) Color.Black.copy(alpha = 0.55f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
    val arc = MaterialTheme.colorScheme.primary
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = (this.size.minDimension / (if (onCamera) 12 else 18)).coerceAtLeast(1.dp.toPx())
            val o = Offset(w / 2, w / 2)
            val s = Size(this.size.width - w, this.size.height - w)
            drawArc(track, 0f, 360f, false, o, s, style = Stroke(w))
            if (confidence > 0f) drawArc(arc, -90f, 360f * confidence.coerceIn(0f, 1f), false, o, s, style = Stroke(w, cap = StrokeCap.Round))
        }
        if (icon != null) {
            val glyph = Modifier.size(size * 0.56f)
            if (onCamera) {
                for ((dx, dy) in HALO_OFFSETS) Icon(icon, null, glyph.offset(dx.dp, dy.dp), tint = Color.Black)
            }
            Icon(icon, contentDescription = label, tint = tint, modifier = glyph)
        }
    }
}

private val HALO_OFFSETS = listOf(1f to 1f, -1f to 1f, 1f to -1f, -1f to -1f)

/** One icon per vital over the camera; the ring alone is confidence, "--" once withheld. */
@Composable
internal fun VitalsStrip(readings: () -> Map<TwinVital, Reading>, tick: LongState, modifier: Modifier = Modifier) {
    tick.longValue
    val r = readings()
    val style = iconStyleForTheme(LocalPolyphemusSemantics.current.id)
    val icons = remember(style) { TwinVital.entries.associateWith { vitalIcon(it, style) } }
    val cs = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth()) {
        TwinVital.entries.forEach { v ->
            val reading = r[v] ?: return@forEach
            val value = reading.value
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                ConfidenceIcon(
                    icons.getValue(v),
                    androidx.compose.ui.res.stringResource(v.labelRes()),
                    reading.confidence,
                    if (reading.withheld) cs.error else cs.primary,
                    40.dp,
                    onCamera = true,
                )
                Text(
                    when {
                        value != null -> formatVital(v, value)
                        reading.withheld -> "--"
                        else -> ""
                    },
                    style = MaterialTheme.typography.labelMedium.onCamera(),
                    color = if (value != null) OVERLAY_TEXT else cs.error,
                    maxLines = 1,
                )
            }
        }
    }
}
