package com.polyphemus.feature.game

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Degrees of arc, opening downward. */
private const val SWEEP_DEG = 225f
private const val START_DEG = 157.5f

/** Numbered ticks: speed every 30 m/s to the full scale, revs every thousand. */
private val SPEED_LABELS = arrayOf("0", "30", "60", "90", "120")
private val RPM_LABELS = arrayOf("0", "1", "2", "3", "4")

/** Minor ticks between two numbered ones. */
private const val MINOR = 4

/** Not composables: CarFrame reads in draw; a 60Hz needle invalidates draw, recomposes none. */
internal fun DrawScope.drawGauges(
    f: CarFrame,
    centreX: Float,
    bottomY: Float,
    radius: Float,
    measurer: TextMeasurer,
    skin: GameSkin,
) {
    val gap = radius * 2.5f
    val label = TextStyle(fontSize = (radius * 0.2f / density).sp, fontWeight = FontWeight.Medium)
    val readout = TextStyle(fontSize = (radius * 0.34f / density).sp, fontWeight = FontWeight.Light)
    val speed = f.speedMs.coerceAtLeast(0f)
    drawDial(
        centre = Offset(centreX - gap * 0.5f, bottomY - radius),
        radius = radius,
        frac = speed / SPEED_FULL_SCALE_MS,
        labels = SPEED_LABELS,
        // Full scale, not a hazard: the limiter has no redline.
        redlineFrom = 1.1f,
        lit = if (f.boosting) skin.nitro else skin.pedalLit,
        readout = speed.roundToInt().toString(),
        measurer = measurer, label = label, readoutStyle = readout, skin = skin,
    )
    drawDial(
        centre = Offset(centreX + gap * 0.5f, bottomY - radius),
        radius = radius,
        frac = f.rpm / RPM_FULL_SCALE,
        labels = RPM_LABELS,
        redlineFrom = TOP_RPM / RPM_FULL_SCALE,
        lit = skin.pedalLit,
        readout = null,
        measurer = measurer, label = label, readoutStyle = readout, skin = skin,
    )
}

/** Spans plot's width (x=time, matches track); measured from the seat, see CarFrame.progress. */
internal fun DrawScope.drawProgress(
    progress: Float,
    left: Float,
    right: Float,
    top: Float,
    thickness: Float,
    ink: Color,
    accent: Color,
) {
    val w = right - left
    if (w <= 1f || thickness <= 0f) return
    val p = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
    val radius = CornerRadius(thickness * 0.5f)
    drawRoundRect(
        ink.copy(alpha = 0.18f),
        topLeft = Offset(left, top),
        size = Size(w, thickness),
        cornerRadius = radius,
    )
    if (p > 0f) {
        drawRoundRect(
            accent,
            topLeft = Offset(left, top),
            // Never thinner than tall: a rounded rect narrower than its corner radius pinches.
            size = Size((w * p).coerceAtLeast(thickness), thickness),
            cornerRadius = radius,
        )
    }
}

private fun angleOf(frac: Float): Float = (START_DEG + SWEEP_DEG * frac) * PI.toFloat() / 180f

private fun DrawScope.drawDial(
    centre: Offset,
    radius: Float,
    frac: Float,
    labels: Array<String>,
    redlineFrom: Float,
    lit: Color,
    readout: String?,
    measurer: TextMeasurer,
    label: TextStyle,
    readoutStyle: TextStyle,
    skin: GameSkin,
) {
    val f = frac.coerceIn(0f, 1f)
    val ink = skin.ink
    val hair = (radius * 0.03f).coerceAtLeast(1f)
    val box = Size(radius * 2f, radius * 2f)
    val topLeft = Offset(centre.x - radius, centre.y - radius)

    drawCircle(skin.gaugeFace, radius * 1.08f, centre)
    drawCircle(ink, radius * 1.08f, centre, alpha = 0.25f, style = Stroke(hair))

    if (redlineFrom < 1f) {
        drawArc(
            skin.signHigh, START_DEG + SWEEP_DEG * redlineFrom, SWEEP_DEG * (1f - redlineFrom), false,
            Offset(centre.x - radius * 0.94f, centre.y - radius * 0.94f), Size(radius * 1.88f, radius * 1.88f),
            alpha = 0.85f, style = Stroke(width = radius * 0.1f),
        )
    }
    // Lit sweep just inside the rim, so the ticks stay readable over it.
    drawArc(
        lit, START_DEG, SWEEP_DEG * f, false, topLeft, box,
        style = Stroke(width = hair * 3f, cap = StrokeCap.Round),
    )

    val majors = labels.size - 1
    val steps = majors * MINOR
    for (k in 0..steps) {
        val major = k % MINOR == 0
        val a = angleOf(k.toFloat() / steps)
        val (c, s) = cos(a) to sin(a)
        val inner = radius * (if (major) 0.74f else 0.82f)
        val red = k.toFloat() / steps >= redlineFrom
        drawLine(
            if (red) skin.signHigh else ink,
            Offset(centre.x + c * inner, centre.y + s * inner),
            Offset(centre.x + c * radius * 0.92f, centre.y + s * radius * 0.92f),
            strokeWidth = if (major) hair * 1.6f else hair,
            alpha = if (major) 0.9f else 0.5f,
        )
        if (major) {
            val t = measurer.measure(labels[k / MINOR], label)
            val lr = radius * 0.56f
            drawText(
                t, ink,
                Offset(centre.x + c * lr - t.size.width * 0.5f, centre.y + s * lr - t.size.height * 0.5f),
                alpha = 0.8f,
            )
        }
    }

    if (readout != null) {
        val t = measurer.measure(readout, readoutStyle)
        drawText(t, ink, Offset(centre.x - t.size.width * 0.5f, centre.y + radius * 0.38f))
    }

    val na = angleOf(f)
    val nc = cos(na)
    val ns = sin(na)
    val needle = if (f >= redlineFrom) skin.signHigh else lit
    drawLine(
        needle,
        Offset(centre.x - nc * radius * 0.16f, centre.y - ns * radius * 0.16f),
        Offset(centre.x + nc * radius * 0.86f, centre.y + ns * radius * 0.86f),
        strokeWidth = hair * 2.4f,
        cap = StrokeCap.Round,
    )
    drawCircle(skin.pedalPlateDeep, hair * 4.2f, centre)
    drawCircle(needle, hair * 2.4f, centre)
}
