package com.polyphemus.feature.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import com.polyphemus.ui.game.BIRD_SPEED_MS
import com.polyphemus.ui.game.CLOUD_DRIFT_MS
import com.polyphemus.ui.game.CLOUD_PARALLAX
import com.polyphemus.ui.game.PropField
import com.polyphemus.ui.game.PropKind
import com.polyphemus.ui.game.PropSet
import com.polyphemus.ui.game.propH
import com.polyphemus.ui.game.propHalfW
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Units either side of the plot a glyph may reach into it; a long cloud is 44 wide. */
private const val REACH_DP = 48f

private const val TAU = (2.0 * PI).toFloat()

/** Glyph unit in dp: clouds and birds are sized in it, never by the zoom. */
private const val UNIT_DP = 2.6f

/** Culling margin for the ground layer: a cabin's eaves reach 1.1 × its 17 m half-width. */
private const val GROUND_REACH_M = 20f

/** Reused draw state: a path, the sign labels laid out once, and the unit every size is in. */
class PropArt(
    private val measurer: TextMeasurer,
    private val labelStyle: TextStyle,
    /** Pixels per dp: sky glyphs never track the zoom, like the golfer. */
    dpPx: Float,
) {
    val unitPx = dpPx * UNIT_DP
    val path = Path()

    /** Hoisted: a `Stroke(...)` in the draw is an allocation at 60 Hz, and [unitPx] never moves. */
    val thin = Stroke(width = 1.2f * unitPx)
    private val labels = HashMap<Int, TextLayoutResult>()

    /** Sign [i]'s label, measured once; a handful per trace. */
    fun label(i: Int, text: String): TextLayoutResult =
        labels[i] ?: measurer.measure(text, labelStyle).also { labels[i] = it }
}

/** Clouds and birds: behind the ground, in front of the hills. */
internal fun DrawScope.drawSkyProps(
    props: PropSet,
    art: PropArt,
    skin: GameSkin,
    trackLength: Float,
    camLeft: Float,
    camWidth: Float,
    pxX: Float,
    pxY: Float,
    floorPx: Float,
    tS: Float,
) {
    val u = art.unitPx
    val reach = REACH_DP * u / pxX
    // Clouds: half the camera's pace, and a slow drift downwind.
    val cloudLeft = CLOUD_PARALLAX * camLeft
    props.clouds.drifting(CLOUD_DRIFT_MS * tS, trackLength, cloudLeft - reach, cloudLeft + camWidth + reach) { i, xw ->
        drawCloud(skin, u, (xw - cloudLeft) * pxX, floorPx - props.clouds.ys[i] * pxY, props.clouds.seeds[i])
    }
    props.birds.drifting(-BIRD_SPEED_MS * tS, trackLength, camLeft - reach, camLeft + camWidth + reach) { i, xw ->
        val seed = props.birds.seeds[i]
        val bob = 3f * u * sin(tS * 0.9f + seed * TAU)
        drawFlock(skin, u, (xw - camLeft) * pxX, floorPx - props.birds.ys[i] * pxY + bob, seed, tS)
    }
}

/** Pines, trees, rocks, a cabin, a windmill: WORLD-sized, so each fills the box its collider is. */
internal fun DrawScope.drawGroundProps(
    props: PropSet,
    art: PropArt,
    skin: GameSkin,
    camLeft: Float,
    camWidth: Float,
    pxX: Float,
    pxY: Float,
    floorPx: Float,
    tS: Float,
) {
    val u = art.unitPx
    val f = props.ground
    f.visible(camLeft - GROUND_REACH_M, camLeft + camWidth + GROUND_REACH_M) { i ->
        val sx = (f.xs[i] - camLeft) * pxX
        val sy = floorPx - f.ys[i] * pxY
        val seed = f.seeds[i]
        val kind = f.kindAt(i)
        val w = 2f * propHalfW(kind, seed) * pxX
        val h = propH(kind, seed) * pxY
        // One tone each, a step off the ground's by the seed: a stand reads as trees, not a wall.
        val ink = mix(skin.ground, skin.ridge(3), 0.35f * seed)
        when (kind) {
            PropKind.Pine -> drawPine(ink, art.path, sx, sy, w, h)
            PropKind.Tree -> drawTree(ink, sx, sy, w, h)
            PropKind.Rock -> drawRock(ink, art.path, sx, sy, w, h, seed)
            PropKind.Cabin -> drawCabin(skin, ink, art.path, u, sx, sy, w, h, tS)
            PropKind.Windmill -> drawWindmill(ink, art.path, u, sx, sy, w, h, seed, tS)
            else -> Unit
        }
    }
}

/** Signs at every hypo nadir and hyper apex, over the ground line so they stand on it. */
internal fun DrawScope.drawSigns(
    props: PropSet,
    art: PropArt,
    skin: GameSkin,
    camLeft: Float,
    camWidth: Float,
    pxX: Float,
    pxY: Float,
    floorPx: Float,
) {
    val u = art.unitPx
    val f = props.signs
    f.visible(camLeft - GROUND_REACH_M, camLeft + camWidth + GROUND_REACH_M) { i ->
        val sx = (f.xs[i] - camLeft) * pxX
        val sy = floorPx - f.ys[i] * pxY
        val low = f.kindAt(i) == PropKind.SignLow
        val label = art.label(i, props.signLabels[i])
        // World-sized like the trees it stands among; the letters are scaled into the face.
        val postH = SIGN_POST_M * pxY
        val w = SIGN_FACE_W_M * pxX
        val h = SIGN_FACE_H_M * pxY
        drawLine(skin.figure, Offset(sx, sy), Offset(sx, sy - postH), 1f * u, StrokeCap.Round)
        val top = sy - postH - h
        val face = if (low) skin.signLow else skin.signHigh
        val textY: Float
        if (low) {
            // A warning triangle sits point-up, so the face is the wide base under the apex.
            art.path.rewind()
            art.path.moveTo(sx, top - h * 0.8f)
            art.path.lineTo(sx + w * 0.7f, top + h)
            art.path.lineTo(sx - w * 0.7f, top + h)
            art.path.close()
            drawPath(art.path, face)
            textY = top + h * 0.55f
        } else {
            drawRect(face, Offset(sx - w * 0.5f, top), Size(w, h))
            textY = top + h * 0.5f
        }
        val kx = w * 0.7f / label.size.width.coerceAtLeast(1)
        val ky = h * 0.7f / label.size.height.coerceAtLeast(1)
        scale(kx, ky, pivot = Offset(sx, textY)) {
            drawText(label, skin.signText, Offset(sx - label.size.width * 0.5f, textY - label.size.height * 0.5f))
        }
    }
}

/** Sign geometry, metres: a post and a face sized against the trees, not the screen. */
private const val SIGN_POST_M = 14f
private const val SIGN_FACE_W_M = 12f
private const val SIGN_FACE_H_M = 6f

/** Ascending scan of the world-x window; the lambda is inlined, so the loop allocates nothing. */
private inline fun PropField.visible(lo: Float, hi: Float, block: (i: Int) -> Unit) {
    var i = firstFrom(lo)
    while (i < size && xs[i] <= hi) {
        block(i)
        i++
    }
}

/** Same window with every x moved by [shift] and wrapped into `[0, length)`: two scans at most. */
private inline fun PropField.drifting(
    shift: Float,
    length: Float,
    lo: Float,
    hi: Float,
    block: (i: Int, xWorld: Float) -> Unit,
) {
    if (size == 0 || length <= 0f) return
    var a = lo - shift
    var b = hi - shift
    val k = floor(a / length)
    a -= k * length
    b -= k * length
    val back = shift + k * length
    visible(a, minOf(b, length)) { block(it, xs[it] + back) }
    if (b > length) visible(0f, b - length) { block(it, xs[it] + back + length) }
}

/** Long flat bars with round ends, stacked off-centre: a cloud as a cut-out, not a puff. */
private fun DrawScope.drawCloud(skin: GameSkin, u: Float, x: Float, y: Float, seed: Float) {
    val s = u * (0.7f + 0.7f * seed)
    val c = skin.cloud.copy(alpha = 0.55f + 0.3f * seed)
    val bars = 2 + (seed * 2.99f).toInt()
    for (k in 0 until bars) {
        val len = (22f - 5f * k) * s
        val off = (if (k % 2 == 0) -1f else 1f) * (3f + 4f * seed) * k * s
        val by = y - k * 3.2f * s
        drawLine(c, Offset(x + off - len, by), Offset(x + off + len, by), 3.4f * s, StrokeCap.Round)
    }
}

private fun DrawScope.drawFlock(skin: GameSkin, u: Float, x: Float, y: Float, seed: Float, tS: Float) {
    val n = 3 + (seed * 3f).toInt()
    val flap = 0.35f + 0.45f * sin(tS * 7f + seed * TAU)
    for (k in 0 until n) {
        // A V: the leader ahead, the rest trailing behind and out on alternate sides.
        val row = (k + 1) / 2
        val side = if (k % 2 == 0) 1f else -1f
        val bx = x + row * 9f * u
        val by = if (k == 0) y else y + side * row * 5f * u
        val wing = 4f * u
        val lift = wing * flap
        drawLine(skin.bird, Offset(bx - wing, by - lift), Offset(bx, by), 1.2f * u, StrokeCap.Round)
        drawLine(skin.bird, Offset(bx, by), Offset(bx + wing, by - lift), 1.2f * u, StrokeCap.Round)
    }
}

/** A tall narrow spire: three tiers, each overlapping the one under it. */
private fun DrawScope.drawPine(ink: Color, path: Path, x: Float, y: Float, w: Float, h: Float) {
    drawRect(ink, Offset(x - w * 0.05f, y - h * 0.25f), Size(w * 0.10f, h * 0.25f + 1f))
    path.rewind()
    var base = y - h * 0.16f
    var half = w * 0.5f
    for (k in 0 until 3) {
        path.moveTo(x, base - h * 0.46f)
        path.lineTo(x + half, base)
        path.lineTo(x - half, base)
        path.close()
        base -= h * 0.20f
        half *= 0.74f
    }
    drawPath(path, ink)
}

/** A round crown on a thin trunk. */
private fun DrawScope.drawTree(ink: Color, x: Float, y: Float, w: Float, h: Float) {
    drawRect(ink, Offset(x - w * 0.05f, y - h * 0.55f), Size(w * 0.10f, h * 0.55f + 1f))
    drawOval(ink, Offset(x - w * 0.42f, y - h), Size(w * 0.84f, h * 0.56f))
    drawOval(ink, Offset(x - w * 0.5f, y - h * 0.74f), Size(w * 0.56f, h * 0.36f))
    drawOval(ink, Offset(x - w * 0.02f, y - h * 0.70f), Size(w * 0.52f, h * 0.32f))
}

/** A faceted boulder, its high corner set by the seed. */
private fun DrawScope.drawRock(ink: Color, path: Path, x: Float, y: Float, w: Float, h: Float, seed: Float) {
    val peak = (seed - 0.5f) * w * 0.5f
    path.rewind()
    path.moveTo(x - w * 0.5f, y + 1f)
    path.lineTo(x - w * 0.36f, y - h * 0.55f)
    path.lineTo(x + peak, y - h)
    path.lineTo(x + w * 0.38f, y - h * 0.6f)
    path.lineTo(x + w * 0.5f, y + 1f)
    path.close()
    drawPath(path, ink)
}

/** A wall, a steep roof and a chimney; the window is lit after dark. */
private fun DrawScope.drawCabin(
    skin: GameSkin, ink: Color, path: Path, u: Float, x: Float, y: Float, w: Float, h: Float, tS: Float,
) {
    val wall = h * 0.55f
    drawRect(ink, Offset(x - w * 0.5f, y - wall), Size(w, wall + 1f))
    path.rewind()
    path.moveTo(x - w * 0.6f, y - wall)
    path.lineTo(x, y - h)
    path.lineTo(x + w * 0.6f, y - wall)
    path.close()
    drawPath(path, ink)
    drawRect(ink, Offset(x + w * 0.22f, y - h * 0.98f), Size(w * 0.12f, h * 0.3f))
    val lit = 0.25f + 0.75f * skin.night01
    drawRect(skin.window.copy(alpha = lit), Offset(x - w * 0.28f, y - wall * 0.72f), Size(w * 0.18f, wall * 0.32f))
    drawRect(skin.window.copy(alpha = lit), Offset(x + w * 0.10f, y - wall * 0.72f), Size(w * 0.18f, wall * 0.32f))
    // Smoke: three puffs rising on a four-second loop, growing as they thin out.
    for (k in 0 until 3) {
        val t = ((tS + k * 1.33f) % 4f) / 4f
        drawCircle(
            skin.smoke.copy(alpha = (1f - t) * 0.35f),
            (1.5f + 3.5f * t) * u,
            Offset(x + w * 0.28f + w * 0.25f * t, y - h - 2f * u - h * 0.45f * t),
        )
    }
}

/** A tapered tower and four slow sails. */
private fun DrawScope.drawWindmill(
    ink: Color, path: Path, u: Float, x: Float, y: Float, w: Float, h: Float, seed: Float, tS: Float,
) {
    val tower = h * 0.9f
    path.rewind()
    path.moveTo(x - w * 0.5f, y + 1f)
    path.lineTo(x + w * 0.5f, y + 1f)
    path.lineTo(x + w * 0.2f, y - tower)
    path.lineTo(x - w * 0.2f, y - tower)
    path.close()
    drawPath(path, ink)
    val hubY = y - tower
    val spin = tS * (0.3f + 0.3f * seed)
    val blade = h * 0.5f
    for (k in 0 until 4) {
        val a = spin + k * TAU / 4f
        val ex = x + cos(a) * blade
        val ey = hubY + sin(a) * blade
        // Each sail: a thin triangle from the hub, wide at the tip's trailing edge.
        path.rewind()
        path.moveTo(x, hubY)
        path.lineTo(ex, ey)
        path.lineTo(ex - sin(a) * blade * 0.22f - cos(a) * blade * 0.1f, ey + cos(a) * blade * 0.22f - sin(a) * blade * 0.1f)
        path.close()
        drawPath(path, ink)
    }
    drawCircle(ink, 1.4f * u, Offset(x, hubY))
}
