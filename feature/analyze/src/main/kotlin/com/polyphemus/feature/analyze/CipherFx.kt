package com.polyphemus.feature.analyze

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.polyphemus.analyze.Step
import com.polyphemus.core.design.PolyphemusEye
import kotlin.math.abs

/** Key generation rains hex, transfers stream packets into a segmented bar, waits spin rings. */
@Composable
internal fun CipherFx(step: Step?, fraction: Float?, modifier: Modifier = Modifier) {
    val t by produceState(0f) {
        val start = withFrameNanos { it }
        while (true) withFrameNanos { value = (it - start) / 1e9f }
    }
    val cs = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val glyphs = remember(cs.primary) {
        val style = TextStyle(color = cs.primary, fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        HEX.map { measurer.measure(it.toString(), style) }
    }
    val transfer = step == Step.UPLOAD || step == Step.DOWNLOAD
    val rings = step != Step.KEYGEN && !transfer
    Box(modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxWidth().height(180.dp)) {
            val glitch = (t % GLITCH_PERIOD_S) < GLITCH_S
            val jitter = if (glitch) (hash(t.toInt(), 7) - 0.5f) * 12f else 0f
            translate(left = jitter) {
                when {
                    step == Step.KEYGEN -> hexRain(glyphs, t, cs.primary)
                    transfer -> transfer(t, fraction, up = step == Step.UPLOAD, cs.primary, cs.secondary)
                    else -> rings(t, cs.primary, cs.secondary)
                }
            }
            if (glitch) drawRect(cs.secondary.copy(alpha = 0.25f), Offset(0f, size.height * hash(t.toInt(), 3)), Size(size.width, 3f))
            scanlines(t, cs.primary)
        }
        if (rings) PolyphemusEye(56.dp)
    }
}

private fun DrawScope.scanlines(t: Float, c: Color) {
    var y = 0f
    while (y < size.height) {
        drawRect(c.copy(alpha = 0.05f), Offset(0f, y), Size(size.width, 1f))
        y += 4f
    }
    drawRect(c.copy(alpha = 0.12f), Offset(0f, (t * 0.6f % 1f) * size.height), Size(size.width, 10f))
}

private fun DrawScope.hexRain(glyphs: List<TextLayoutResult>, t: Float, c: Color) {
    val cw = 22f
    val ch = 24f
    val cols = (size.width / cw).toInt()
    val rows = (size.height / ch).toInt()
    for (x in 0 until cols) {
        val speed = 3f + hash(x, 1) * 9f
        val head = (t * speed + hash(x, 2) * rows) % (rows + TRAIL)
        for (y in 0 until rows) {
            val behind = head - y
            if (behind < 0f || behind > TRAIL) continue
            val g = glyphs[(hash(x * 31 + y, (t * 10).toInt()) * glyphs.size).toInt().coerceIn(0, glyphs.size - 1)]
            drawText(g, topLeft = Offset(x * cw + 4f, y * ch), alpha = (1f - behind / TRAIL).coerceIn(0.08f, 1f))
        }
    }
    drawRect(c.copy(alpha = 0.6f), Offset(0f, size.height - 2f), Size(size.width * ((t * 0.37f) % 1f), 2f))
}

private fun DrawScope.transfer(t: Float, fraction: Float?, up: Boolean, c: Color, accent: Color) {
    val segs = 32
    val gap = 3f
    val barH = 18f
    val top = size.height / 2f - barH / 2f
    val w = (size.width - gap * (segs - 1)) / segs
    val lit = ((fraction ?: ((t * 0.25f) % 1f)) * segs).toInt()
    for (i in 0 until segs) {
        val color = when {
            i < lit -> c
            i == lit -> if ((t * 8).toInt() % 2 == 0) accent else c.copy(alpha = 0.4f)
            else -> c.copy(alpha = 0.12f)
        }
        drawRect(color, Offset(i * (w + gap), top), Size(w, barH))
    }
    repeat(18) { k ->
        val phase = (t * (0.5f + hash(k, 6)) + hash(k, 8)) % 1f
        val py = if (up) size.height * (1f - phase) else size.height * phase
        if (abs(py - size.height / 2f) < barH) return@repeat
        drawRect(if (k % 3 == 0) accent else c, Offset(hash(k, 5) * size.width, py), Size(3f, 9f), alpha = 0.3f + 0.7f * (1f - phase))
    }
}

private fun DrawScope.rings(t: Float, c: Color, accent: Color) {
    val center = Offset(size.width / 2f, size.height / 2f)
    listOf(46f to 40f, 62f to -24f, 78f to 15f).forEachIndexed { i, (r, deg) ->
        rotate(t * deg, center) {
            drawCircle(
                if (i == 1) accent else c,
                r,
                center,
                alpha = 0.7f - i * 0.15f,
                style = Stroke(2f + i, pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f + i * 8f, 10f + i * 6f))),
            )
        }
    }
}

/** Deterministic 0..1 per (a, b), so glyphs change on a beat rather than every frame. */
internal fun hash(a: Int, b: Int): Float {
    var h = a * 374761393 + b * 668265263
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)) and 0xFFFFFF) / 16777215f
}

private const val HEX = "0123456789abcdef"
private const val TRAIL = 6f
private const val GLITCH_PERIOD_S = 1.7f
private const val GLITCH_S = 0.08f
