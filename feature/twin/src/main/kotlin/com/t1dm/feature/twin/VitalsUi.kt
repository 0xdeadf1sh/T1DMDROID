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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.t1dm.core.design.LocalT1dmSemantics
import com.t1dm.core.design.iconStyleForTheme
import com.t1dm.core.design.vitalIcon
import com.t1dm.core.model.TwinVital

/** One icon per vital: a ring fills with its window, then the value shows below, or "--". */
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
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    if (!reading.full) {
                        val track = cs.onSurfaceVariant.copy(alpha = 0.3f)
                        val fill = cs.primary
                        val share = (reading.haveS / reading.needS).coerceIn(0f, 1f)
                        Canvas(Modifier.fillMaxSize()) {
                            val w = 2.dp.toPx()
                            val o = Offset(w / 2, w / 2)
                            val s = Size(size.width - w, size.height - w)
                            drawArc(track, 0f, 360f, false, o, s, style = Stroke(w))
                            drawArc(fill, -90f, 360f * share, false, o, s, style = Stroke(w, cap = StrokeCap.Round))
                        }
                    }
                    Icon(
                        icons.getValue(v),
                        contentDescription = v.label,
                        tint = when {
                            value != null -> cs.primary
                            reading.full -> cs.error
                            else -> cs.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    when {
                        value != null -> formatVital(v, value)
                        reading.full -> "--"
                        else -> ""
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (value != null) cs.onSurface else cs.error,
                    maxLines = 1,
                )
            }
        }
    }
}
