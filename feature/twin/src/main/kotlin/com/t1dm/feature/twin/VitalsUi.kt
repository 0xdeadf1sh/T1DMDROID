package com.t1dm.feature.twin

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.t1dm.core.design.LocalT1dmSemantics
import com.t1dm.core.design.iconStyleForTheme
import com.t1dm.core.design.vitalIcon
import com.t1dm.core.model.TwinVital

/** [icon] inside a ring whose arc is [confidence], 0..1; a bare ring when [icon] is null. */
@Composable
internal fun ConfidenceIcon(icon: ImageVector?, label: String, confidence: Float, tint: Color, size: Dp, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
    val arc = MaterialTheme.colorScheme.primary
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = (this.size.minDimension / 18).coerceAtLeast(1.dp.toPx())
            val o = Offset(w / 2, w / 2)
            val s = Size(this.size.width - w, this.size.height - w)
            drawArc(track, 0f, 360f, false, o, s, style = Stroke(w))
            if (confidence > 0f) drawArc(arc, -90f, 360f * confidence.coerceIn(0f, 1f), false, o, s, style = Stroke(w, cap = StrokeCap.Round))
        }
        if (icon != null) Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(size * 0.56f))
    }
}

/** One icon per vital; the ring is confidence, the value dims with it, "--" once withheld. */
@Composable
internal fun VitalsStrip(readings: () -> Map<TwinVital, Reading>, tick: LongState, modifier: Modifier = Modifier) {
    tick.longValue
    val r = readings()
    val style = iconStyleForTheme(LocalT1dmSemantics.current.id)
    val icons = remember(style) { TwinVital.entries.associateWith { vitalIcon(it, style) } }
    val cs = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth()) {
        TwinVital.entries.forEach { v ->
            val reading = r[v] ?: return@forEach
            val value = reading.value
            val fade = 0.4f + 0.6f * reading.confidence
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                ConfidenceIcon(
                    icons.getValue(v),
                    v.label,
                    reading.confidence,
                    when {
                        value != null -> cs.primary.copy(alpha = fade)
                        reading.withheld -> cs.error
                        else -> cs.onSurfaceVariant
                    },
                    36.dp,
                )
                Text(
                    when {
                        value != null -> formatVital(v, value)
                        reading.withheld -> "--"
                        else -> ""
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (value != null) cs.onSurface.copy(alpha = fade) else cs.error,
                    maxLines = 1,
                )
            }
        }
    }
}
