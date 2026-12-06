package com.t1dm.feature.settings

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.LocalAnimationsEnabled
import com.t1dm.core.design.LocalT1dmSemantics
import com.t1dm.core.design.rememberT1dmHaptics
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** [DangerBanner] is suppressed while biohacker mode is on, so the on state draws its own line. */
@Composable
fun BiohackerModeScreen(active: Boolean, onActivate: () -> Unit, onDeactivate: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberT1dmHaptics()
    SettingsScaffold(SettingsScreenKey.BIOHACKER_MODE) {
        Crossfade(active, label = "biohackerHelix") { on -> BiohackerHelix(on, Modifier.fillMaxWidth()) }
        BiohackerDisclaimer()
        if (active) {
            Text(
                stringResource(R.string.settings_biohacker_active),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = cs.error,
            )
            OutlinedButton(onClick = { haptics.perform(HapticEvent.Commit); onDeactivate() }) {
                Text(stringResource(R.string.settings_biohacker_disable))
            }
        } else {
            var accepted by remember { mutableStateOf(false) }
            DangerBanner(stringResource(R.string.settings_biohacker_warning))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = accepted, onCheckedChange = { accepted = it })
                Text(stringResource(R.string.settings_biohacker_ack), style = MaterialTheme.typography.bodyLarge)
            }
            Button(
                onClick = { haptics.perform(HapticEvent.Warn); onActivate() },
                enabled = accepted,
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.error,
                    contentColor = if (LocalT1dmSemantics.current.dark) Color.Black else Color.White,
                ),
            ) {
                Text(stringResource(R.string.settings_biohacker_enable), fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** Plain-language account of the override; drawn in both states, unlike [DangerBanner]. */
@Composable
private fun BiohackerDisclaimer() {
    val ink = MaterialTheme.colorScheme.onSurface
    Column {
        stringArrayResource(R.array.settings_biohacker_disclaimer).forEach { line ->
            Row {
                Text("•", style = MaterialTheme.typography.bodyMedium, color = ink.copy(alpha = 0.7f))
                Spacer(Modifier.width(8.dp))
                Text(line, style = MaterialTheme.typography.bodyMedium, color = ink)
            }
        }
    }
}

/** Off: a slow, calm double helix. On: a fast red one that glitches, splits and is swept. */
@Composable
private fun BiohackerHelix(active: Boolean, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val motion = LocalAnimationsEnabled.current
    val loop = rememberInfiniteTransition(label = "helixLoop")
    val spin by loop.animateFloat(
        0f, 1f, infiniteRepeatable(tween(if (active) SPIN_ON_MS else SPIN_OFF_MS, easing = LinearEasing)),
        label = "helixSpin",
    )
    val sweep by loop.animateFloat(
        0f, 1f, infiniteRepeatable(tween(if (active) SWEEP_ON_MS else SWEEP_OFF_MS, easing = LinearEasing)),
        label = "helixSweep",
    )
    val phase = if (motion) spin else 0.2f
    val strandA = if (active) cs.error else cs.primary.copy(alpha = 0.75f)
    val strandB = if (active) cs.error.copy(alpha = 0.8f) else cs.onSurface.copy(alpha = 0.45f)
    val surface = cs.surface
    Canvas(modifier.height(HELIX_HEIGHT)) {
        if (!active) {
            // Breathing amplitude, so the calm loop is alive without drawing the eye.
            val breathe = if (motion) 0.9f + 0.1f * sin(2f * PI.toFloat() * sweep) else 1f
            helix(phase, breathe, strandA, strandB, broken = null)
            return@Canvas
        }
        val seed = if (motion) (spin * GLITCH_FRAMES_PER_SPIN).toInt() else 0
        val split = 2.dp.toPx() * (if (motion) 1f + 2f * hash(seed, 7) else 1f)
        translate(left = -split) { helix(phase, 1f, CYAN.copy(alpha = 0.45f), CYAN.copy(alpha = 0.35f), seed) }
        translate(left = split) { helix(phase, 1f, strandA.copy(alpha = 0.5f), strandB.copy(alpha = 0.4f), seed) }
        helix(phase, 1f, strandA, strandB, seed)
        if (motion) glitchBands(seed, phase, strandA, strandB, surface)
        scanlines(strandA, if (motion) sweep else 0.5f)
    }
}

private fun DrawScope.helix(phase: Float, ampScale: Float, a: Color, b: Color, broken: Int?) {
    val w = size.width
    val cy = size.height / 2f
    val amp = size.height * 0.34f * ampScale
    val tau = 2f * PI.toFloat()
    fun theta(x: Float) = tau * (TURNS * x / w + phase)
    for (i in 0 until RUNGS) {
        val x = (i + 0.5f) / RUNGS * w
        val t = theta(x)
        val y1 = cy + amp * sin(t)
        val y2 = cy - amp * sin(t)
        val depth = abs(cos(t))
        val rung = a.copy(alpha = a.alpha * (0.2f + 0.5f * depth))
        if (broken != null && hash(broken, i) < BREAK_CHANCE) {
            val mid = (y1 + y2) / 2f
            val gap = 4.dp.toPx()
            drawLine(rung, Offset(x, y1), Offset(x, mid - gap), 2.dp.toPx(), StrokeCap.Round)
            drawLine(rung, Offset(x, mid + gap), Offset(x, y2), 2.dp.toPx(), StrokeCap.Round)
        } else {
            drawLine(rung, Offset(x, y1), Offset(x, y2), 2.dp.toPx(), StrokeCap.Round)
        }
    }
    val pa = Path()
    val pb = Path()
    val step = 3.dp.toPx()
    var x = 0f
    while (x <= w) {
        val t = theta(x)
        val ya = cy + amp * sin(t)
        val yb = cy - amp * sin(t)
        if (x == 0f) { pa.moveTo(x, ya); pb.moveTo(x, yb) } else { pa.lineTo(x, ya); pb.lineTo(x, yb) }
        x += step
    }
    drawPath(pb, b, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
    drawPath(pa, a, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
    for (i in 0 until RUNGS) {
        val xi = (i + 0.5f) / RUNGS * w
        val t = theta(xi)
        val r = (2f + 2f * (sin(t) + 1f) / 2f).dp.toPx()
        drawCircle(a, r, Offset(xi, cy + amp * sin(t)))
        drawCircle(b, (6.dp.toPx() - r), Offset(xi, cy - amp * sin(t)))
    }
}

private fun DrawScope.glitchBands(seed: Int, phase: Float, a: Color, b: Color, surface: Color) {
    repeat(GLITCH_BANDS) { k ->
        if (hash(seed, 100 + k) > GLITCH_CHANCE) return@repeat
        val top = hash(seed, 200 + k) * size.height
        val h = (4f + 14f * hash(seed, 300 + k)).dp.toPx()
        val dx = (hash(seed, 400 + k) - 0.5f) * 40.dp.toPx()
        clipRect(top = top, bottom = top + h) {
            drawRect(surface)
            translate(left = dx) { helix(phase, 1f, a, b, seed) }
        }
    }
}

private fun DrawScope.scanlines(ink: Color, sweep: Float) {
    val gap = 4.dp.toPx()
    var y = 0f
    while (y < size.height) {
        drawLine(Color.Black.copy(alpha = 0.12f), Offset(0f, y), Offset(size.width, y), 1f)
        y += gap
    }
    val band = size.height * 0.25f
    val cy = sweep * (size.height + band) - band / 2f
    drawRect(
        Brush.verticalGradient(listOf(Color.Transparent, ink.copy(alpha = 0.22f), Color.Transparent), cy - band / 2f, cy + band / 2f),
        topLeft = Offset(0f, cy - band / 2f),
        size = androidx.compose.ui.geometry.Size(size.width, band),
    )
}

/** Deterministic noise in [0, 1): the glitch repeats exactly each loop, so it never drifts. */
private fun hash(a: Int, b: Int): Float {
    var x = a * 374_761_393 + b * 668_265_263
    x = (x xor (x ushr 13)) * 1_274_126_177
    return ((x xor (x ushr 16)) and 0xFFFF) / 65_536f
}

private val HELIX_HEIGHT = 132.dp
private val CYAN = Color(0xFF00E5FF)
private const val TURNS = 2.2f
private const val RUNGS = 26
private const val SPIN_OFF_MS = 7_000
private const val SPIN_ON_MS = 1_500
private const val SWEEP_OFF_MS = 4_000
private const val SWEEP_ON_MS = 1_800
private const val GLITCH_FRAMES_PER_SPIN = 14
private const val GLITCH_BANDS = 3
private const val GLITCH_CHANCE = 0.45f
private const val BREAK_CHANCE = 0.18f

// Withheld in public flavor by SettingsIndex.visible; the override is compiled out there.

private val biohackerModeToggle = SettingsKnob(
    id = "biohacker_mode.toggle",
    screen = SettingsScreenKey.BIOHACKER_MODE,
    section = R.string.settings_biohacker_sec,
    label = R.string.settings_biohacker_label,
    subtitle = R.string.settings_biohacker_sub,
    synonyms = listOf(
        "biohacker", "biohacking", "fail open", "silence", "mute all", "disable alarms",
        "disable safety", "rails off", "override", "danger", "no warnings", "suppress",
    ),
    anchored = false,
)

internal val settingsBiohackerModeKnobs = listOf(biohackerModeToggle)
