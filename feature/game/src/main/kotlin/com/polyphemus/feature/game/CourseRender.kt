package com.polyphemus.feature.game

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/** A warning sign stands this far before an excursion's start: the banner's first warning. */
private const val SIGN_LEAD_M = 110f

/** Sign post height and the diamond's half-diagonal, world metres. */
private const val SIGN_POST_M = 12f
private const val SIGN_HALF_M = 4.2f

/** Widest a prop reaches past its x, for culling. */
private const val CULL_M = 12f

/** Rocks, logs and pads where the solver stands their boxes; then each excursion's sign. */
internal fun DrawScope.drawCourse(
    course: DriveCourse,
    skin: GameSkin,
    path: Path,
    camLeft: Float,
    camWidth: Float,
    pxX: Float,
    pxY: Float,
    floorPx: Float,
    dpPx: Float,
) {
    val obs = course.obstacles
    val track = course.track
    val right = camLeft + camWidth + CULL_M
    var lo = 0
    var hi = obs.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (obs[mid].x < camLeft - CULL_M) lo = mid + 1 else hi = mid
    }
    var i = lo
    while (i < obs.size && obs[i].x <= right) {
        val o = obs[i]
        val g = track.groundAt(o.x)
        if (g.isFinite()) {
            val sx = (o.x - camLeft) * pxX
            val sy = floorPx - g * pxY
            val hw = o.halfW * pxX
            val h = o.h * pxY
            when (course.kinds[i]) {
                CourseProp.Rock.ordinal -> drawRock(skin, path, sx, sy, hw, h, o.x)
                CourseProp.Log.ordinal -> drawLog(skin, sx, sy, hw, h)
                else -> drawPad(skin, sx, sy, hw, h, dpPx)
            }
        }
        i++
    }

    var a = firstAtOrAfter(course.alertXs, camLeft + SIGN_LEAD_M - CULL_M)
    while (a < course.alertXs.size && course.alertXs[a] - SIGN_LEAD_M <= right) {
        val x = course.alertXs[a] - SIGN_LEAD_M
        val g = track.groundAt(x)
        if (g.isFinite()) {
            drawWarning(skin, path, (x - camLeft) * pxX, floorPx - g * pxY, pxX, pxY, course.alertLow[a], dpPx)
        }
        a++
    }
}

/** A lumpy boulder over its box; the seed bends the outline so no two match. */
private fun DrawScope.drawRock(skin: GameSkin, path: Path, cx: Float, base: Float, hw: Float, h: Float, seed: Float) {
    val j = hash01(seed.toInt() * 7 + 3) * 0.25f
    path.rewind()
    path.moveTo(cx - hw * 1.15f, base + 1f)
    path.lineTo(cx - hw * (1.05f - j), base - h * 0.55f)
    path.lineTo(cx - hw * 0.45f, base - h * (1f - j * 0.4f))
    path.lineTo(cx + hw * (0.35f + j), base - h * 1.02f)
    path.lineTo(cx + hw * 1.0f, base - h * (0.5f + j))
    path.lineTo(cx + hw * 1.18f, base + 1f)
    path.close()
    drawPath(path, skin.rockDeep)
    // The lit face, up and to the left.
    path.rewind()
    path.moveTo(cx - hw * 0.95f, base - h * 0.45f)
    path.lineTo(cx - hw * 0.45f, base - h * (0.92f - j * 0.4f))
    path.lineTo(cx + hw * (0.3f + j), base - h * 0.94f)
    path.lineTo(cx + hw * 0.1f, base - h * 0.35f)
    path.close()
    drawPath(path, skin.rock)
}

/** A log seen end-on: bark, the cut face, its rings. */
private fun DrawScope.drawLog(skin: GameSkin, cx: Float, base: Float, hw: Float, h: Float) {
    val c = Offset(cx, base - h * 0.5f)
    drawOval(skin.bark, Offset(c.x - hw, c.y - h * 0.5f), Size(hw * 2f, h))
    drawOval(skin.wood, Offset(c.x - hw * 0.78f, c.y - h * 0.39f), Size(hw * 1.56f, h * 0.78f))
    val ring = Stroke(width = (hw * 0.08f).coerceAtLeast(1f))
    drawOval(skin.bark, Offset(c.x - hw * 0.5f, c.y - h * 0.25f), Size(hw, h * 0.5f), alpha = 0.55f, style = ring)
    drawOval(skin.bark, Offset(c.x - hw * 0.22f, c.y - h * 0.11f), Size(hw * 0.44f, h * 0.22f), alpha = 0.55f, style = ring)
}

/** A trampoline: a frame on two feet, springs, and the mat across the top. */
private fun DrawScope.drawPad(skin: GameSkin, cx: Float, base: Float, hw: Float, h: Float, dpPx: Float) {
    val top = base - h * 0.62f
    val leg = (hw * 0.06f).coerceAtLeast(1.5f * dpPx)
    drawLine(skin.padFrame, Offset(cx - hw * 0.85f, base), Offset(cx - hw, top), leg * 2f, StrokeCap.Round)
    drawLine(skin.padFrame, Offset(cx + hw * 0.85f, base), Offset(cx + hw, top), leg * 2f, StrokeCap.Round)
    val springs = 5
    for (k in 0 until springs) {
        val x = cx - hw * 0.8f + hw * 1.6f * k / (springs - 1)
        val zig = hw * 0.07f
        var y = top
        val step = (base - top) / 6f
        for (s in 0 until 5) {
            val nx = x + if (s % 2 == 0) zig else -zig
            drawLine(skin.padFrame, Offset(x + if (s % 2 == 0) -zig else zig, y), Offset(nx, y + step), leg)
            y += step
        }
    }
    drawRoundRect(
        skin.padMat, Offset(cx - hw * 1.05f, base - h * 1.05f), Size(hw * 2.1f, h * 0.45f),
        CornerRadius(h * 0.22f),
    )
    // Chevrons on the mat: it throws you on, not just up.
    val my = base - h * 0.83f
    for (k in -1..1) {
        val x = cx + k * hw * 0.5f
        drawLine(skin.signText, Offset(x - hw * 0.1f, my - h * 0.12f), Offset(x + hw * 0.05f, my), leg)
        drawLine(skin.signText, Offset(x - hw * 0.1f, my + h * 0.12f), Offset(x + hw * 0.05f, my), leg)
    }
}

/** A diamond on a post, an arrow down into a low or up into a high. */
private fun DrawScope.drawWarning(
    skin: GameSkin,
    path: Path,
    sx: Float,
    base: Float,
    pxX: Float,
    pxY: Float,
    low: Boolean,
    dpPx: Float,
) {
    val top = base - SIGN_POST_M * pxY
    val s = (SIGN_HALF_M * pxX).coerceAtLeast(7f * dpPx)
    drawLine(skin.marker, Offset(sx, base), Offset(sx, top + s), (s * 0.12f).coerceAtLeast(1.5f * dpPx))
    val fill = if (low) skin.signLow else skin.signHigh
    path.rewind()
    path.moveTo(sx, top - s)
    path.lineTo(sx + s, top)
    path.lineTo(sx, top + s)
    path.lineTo(sx - s, top)
    path.close()
    drawPath(path, fill)
    drawPath(path, skin.signText, style = Stroke(width = s * 0.08f))
    val dir = if (low) 1f else -1f
    val a = s * 0.45f
    val w = s * 0.14f
    drawLine(skin.signText, Offset(sx, top - a * dir), Offset(sx, top + a * dir), w, StrokeCap.Round)
    drawLine(skin.signText, Offset(sx - a * 0.6f, top + a * 0.25f * dir), Offset(sx, top + a * dir), w, StrokeCap.Round)
    drawLine(skin.signText, Offset(sx + a * 0.6f, top + a * 0.25f * dir), Offset(sx, top + a * dir), w, StrokeCap.Round)
}
