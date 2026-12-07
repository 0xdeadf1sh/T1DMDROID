package com.t1dm.feature.meals

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Marks a value the meal model set; [stop] when the user takes it over. */
@Stable
internal class ModelGlow(private val scope: CoroutineScope) {
    val level = Animatable(0f)

    fun fire() {
        scope.launch {
            level.snapTo(0f)
            repeat(PULSES) {
                level.animateTo(1f, tween(PULSE_MS))
                level.animateTo(0.3f, tween(PULSE_MS))
            }
            level.animateTo(0f, tween(PULSE_MS * 2))
        }
    }

    fun stop() {
        if (level.value > 0f) scope.launch { level.snapTo(0f) }
    }

    private companion object {
        const val PULSES = 3
        const val PULSE_MS = 450
    }
}

@Composable
internal fun rememberModelGlow(): ModelGlow {
    val scope = rememberCoroutineScope()
    return remember { ModelGlow(scope) }
}

@Composable
internal fun Modifier.modelGlow(glow: ModelGlow): Modifier {
    val color = MaterialTheme.colorScheme.primary
    return drawBehind {
        val a = glow.level.value
        if (a <= 0f) return@drawBehind
        val pad = 4.dp.toPx()
        val r = CornerRadius(12.dp.toPx())
        val topLeft = Offset(-pad, -pad)
        val size = Size(size.width + 2 * pad, size.height + 2 * pad)
        drawRoundRect(color.copy(alpha = 0.18f * a), topLeft, size, r)
        drawRoundRect(color.copy(alpha = 0.8f * a), topLeft, size, r, style = Stroke(2.dp.toPx()))
    }
}
