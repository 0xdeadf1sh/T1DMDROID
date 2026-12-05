package com.t1dm.feature.twin

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.sqrt

/** What blocks a capture, in the order the scan asks for it. */
internal enum class FaceIssue(val prompt: String, val group: Group) {
    FAR("Too far | move closer", Group.DISTANCE),
    NEAR("Too close | move back", Group.DISTANCE),
    OFF_FRAME("Off frame | center your face", Group.FRAME),
    TURNED("Head turned | face the camera", Group.ANGLE),
    DARK("Too dark | find more light", Group.LIGHT),
    BACKLIT("Light behind you | turn to face it", Group.LIGHT),
    BRIGHT("Too bright | step out of direct light", Group.LIGHT),
    UNEVEN("Light on one side | face the light", Group.LIGHT),
    GLASSES("Glasses | take them off", Group.VIEW),
    COVERED("Mouth covered | remove mask", Group.VIEW),
    FOREHEAD("Forehead covered | push back hat or hair", Group.VIEW),
    BLUR("Blurry | hold still", Group.FOCUS),
    ;

    enum class Group { DISTANCE, FRAME, ANGLE, LIGHT, VIEW, FOCUS }
}

/** [value] on 0..[max]; it passes on the [higherIsBetter] side of [limit]. */
internal class Meter(val value: Float, val limit: Float, val max: Float, val higherIsBetter: Boolean) {
    val passes: Boolean get() = if (higherIsBetter) value >= limit else value <= limit
}

/** Luma 0-255, ratios vs the cheeks; contrasts per face-width tap; [margin] in face widths. */
internal data class FaceMetrics(
    val luma: Float,
    val clipped: Float,
    val frameLuma: Float,
    val sideBalance: Float,
    val sharpness: Float,
    val bridgeEdges: Float,
    val lowerChroma: Float,
    val lowerShade: Float,
    val foreChroma: Float,
    val foreShade: Float,
    val widthFrac: Float,
    val margin: Float,
    val yaw: Float,
    val pitch: Float,
    val roll: Float,
) {
    /** Largest head angle in degrees; NaN when the pose is unknown. */
    val tilt: Float
        get() = if (yaw.isNaN() || pitch.isNaN() || roll.isNaN()) Float.NaN else maxOf(abs(yaw), abs(pitch), abs(roll))

    /** The first issue past its entry limit, with no history. */
    fun issue(): FaceIssue? = FaceIssue.entries.firstOrNull { bad(it, held = false) }

    /** Past the entry limit, or, once [held], not yet back past the release limit. */
    fun bad(i: FaceIssue, held: Boolean): Boolean {
        fun over(v: Float, limit: Float) = v > if (held) limit * (1 - HYSTERESIS) else limit
        fun under(v: Float, limit: Float) = v < if (held) limit * (1 + HYSTERESIS) else limit
        return when (i) {
            FaceIssue.FAR -> under(widthFrac, MIN_WIDTH)
            FaceIssue.NEAR -> over(widthFrac, MAX_WIDTH)
            FaceIssue.OFF_FRAME -> under(margin, MIN_MARGIN)
            FaceIssue.TURNED -> tilt.isNaN() || over(tilt, MAX_TILT)
            FaceIssue.DARK -> under(luma, MIN_LUMA)
            FaceIssue.BACKLIT -> over(frameLuma - luma, MAX_BACKLIGHT) && under(luma, BACKLIT_LUMA)
            FaceIssue.BRIGHT -> over(clipped, MAX_CLIPPED)
            FaceIssue.UNEVEN -> over(abs(sideBalance), MAX_SIDE)
            FaceIssue.GLASSES -> over(bridgeEdges, MAX_BRIDGE)
            // Dark coverings pass: a beard reads the same, so only light ones (masks) block.
            FaceIssue.COVERED -> over(lowerChroma, MAX_CHROMA) && over(lowerShade, LIGHT_COVER)
            FaceIssue.FOREHEAD -> over(foreChroma, MAX_CHROMA) && over(foreShade, LIGHT_COVER)
            FaceIssue.BLUR -> under(sharpness, MIN_SHARP)
        }
    }

    /** The forehead matches the cheeks well enough to pool for the pulse; [was] holds it. */
    fun foreheadIsSkin(was: Boolean): Boolean {
        val k = if (was) HYSTERESIS else 0f
        return foreChroma <= MAX_SKIN_CHROMA * (1 + k) &&
            foreShade in MIN_SKIN_SHADE * (1 - k)..MAX_SKIN_SHADE * (1 + k)
    }

    /** The metric behind a raised [issue] against its release limit, for the on-screen meter. */
    fun meter(issue: FaceIssue): Meter? {
        val up = 1 + HYSTERESIS
        val down = 1 - HYSTERESIS
        return when (issue) {
            FaceIssue.FAR -> Meter(widthFrac, MIN_WIDTH * up, 1f, higherIsBetter = true)
            FaceIssue.NEAR -> Meter(widthFrac, MAX_WIDTH * down, 1f, higherIsBetter = false)
            FaceIssue.OFF_FRAME -> Meter(margin, MIN_MARGIN * up, 0.2f, higherIsBetter = true)
            FaceIssue.TURNED -> if (tilt.isNaN()) null else Meter(tilt, MAX_TILT * down, 45f, higherIsBetter = false)
            FaceIssue.DARK -> Meter(luma, MIN_LUMA * up, 255f, higherIsBetter = true)
            FaceIssue.BACKLIT -> Meter(frameLuma - luma, MAX_BACKLIGHT * down, 150f, higherIsBetter = false)
            FaceIssue.BRIGHT -> Meter(clipped, MAX_CLIPPED * down, 0.5f, higherIsBetter = false)
            FaceIssue.UNEVEN -> Meter(abs(sideBalance), MAX_SIDE * down, 0.6f, higherIsBetter = false)
            FaceIssue.GLASSES -> Meter(bridgeEdges, MAX_BRIDGE * down, 0.5f, higherIsBetter = false)
            FaceIssue.COVERED -> Meter(lowerChroma, MAX_CHROMA * down, 0.2f, higherIsBetter = false)
            FaceIssue.FOREHEAD -> Meter(foreChroma, MAX_CHROMA * down, 0.2f, higherIsBetter = false)
            FaceIssue.BLUR -> Meter(sharpness, MIN_SHARP * up, 0.3f, higherIsBetter = true)
        }
    }

    /** Untuned; the tracker logs every metric so these can be set from real frames. */
    companion object {
        const val HYSTERESIS = 0.1f
        const val MIN_WIDTH = 0.28f
        const val MAX_WIDTH = 0.7f
        const val MIN_MARGIN = 0.02f
        const val MAX_TILT = 15f
        const val MIN_LUMA = 60f
        const val MAX_BACKLIGHT = 50f
        const val BACKLIT_LUMA = 110f
        const val MAX_CLIPPED = 0.15f
        const val MAX_SIDE = 0.25f
        const val MAX_BRIDGE = 0.08f
        const val MAX_CHROMA = 0.07f
        const val LIGHT_COVER = 0.6f
        const val MIN_SHARP = 0.03f
        const val MAX_SKIN_CHROMA = 0.04f
        const val MIN_SKIN_SHADE = 0.75f
        const val MAX_SKIN_SHADE = 1.3f
    }

    /** Exponential smoothing; [k] weighs [next]. An unknown value restarts from [next]. */
    fun blend(next: FaceMetrics, k: Float): FaceMetrics {
        fun m(a: Float, b: Float) = if (a.isNaN() || b.isNaN()) b else a + (b - a) * k
        return FaceMetrics(
            m(luma, next.luma), m(clipped, next.clipped), m(frameLuma, next.frameLuma),
            m(sideBalance, next.sideBalance), m(sharpness, next.sharpness), m(bridgeEdges, next.bridgeEdges),
            m(lowerChroma, next.lowerChroma), m(lowerShade, next.lowerShade),
            m(foreChroma, next.foreChroma), m(foreShade, next.foreShade),
            m(widthFrac, next.widthFrac), m(margin, next.margin),
            m(yaw, next.yaw), m(pitch, next.pitch), m(roll, next.roll),
        )
    }
}

/** A raised issue clears only past its release limit, so a metric near a limit cannot flicker. */
internal class IssueLatch {
    private val held = BooleanArray(FaceIssue.entries.size)

    fun reset() = held.fill(false)

    /** Updates every issue against [m]; the first one raised, in scan order. */
    fun update(m: FaceMetrics): FaceIssue? {
        var first: FaceIssue? = null
        for (i in FaceIssue.entries) {
            held[i.ordinal] = m.bad(i, held[i.ordinal])
            if (first == null && held[i.ordinal]) first = i
        }
        return first
    }
}

/** Rotation row [i], column [j] of MediaPipe's 4x4 face pose [m], scale removed; either packing. */
private fun rot(m: FloatArray, i: Int, j: Int): Float {
    // Bottom row is 0 0 0 1 and the face sits well down -z, so the translation names the packing.
    val colMajor = abs(m[14]) >= abs(m[11])
    fun at(r: Int, c: Int) = if (colMajor) m[c * 4 + r] else m[r * 4 + c]
    val norm = sqrt(at(0, j) * at(0, j) + at(1, j) * at(1, j) + at(2, j) * at(2, j))
    return if (norm > 0f) at(i, j) / norm else 0f
}

private fun deg(rad: Float) = Math.toDegrees(rad.toDouble()).toFloat()

private fun FloatArray?.isPose() = this != null && size >= 16

/** Head angles in degrees from the face pose matrix, read as R = Ry Rx Rz; NaN without one. */
internal fun yawDeg(m: FloatArray?): Float = if (!m.isPose()) Float.NaN else deg(atan2(rot(m!!, 0, 2), rot(m, 2, 2)))
internal fun pitchDeg(m: FloatArray?): Float = if (!m.isPose()) Float.NaN else deg(asin(-rot(m!!, 1, 2).coerceIn(-1f, 1f)))
internal fun rollDeg(m: FloatArray?): Float = if (!m.isPose()) Float.NaN else deg(atan2(rot(m!!, 1, 0), rot(m, 1, 1)))

/** Image checks on [px] (ARGB, row-major, upright [w]x[h]) around the landmarks of [f]. */
internal class FaceQuality(private val px: IntArray, private val w: Int, private val h: Int, private val f: FaceFrame) {
    private val faceW = hypot((f.x(CHEEK_L) - f.x(CHEEK_R)) * w, (f.y(CHEEK_L) - f.y(CHEEK_R)) * h)
    // Fractional: a whole-pixel tap would step the contrast metrics as the face changes size.
    private val reach = (faceW * TAP).coerceIn(1f, ((minOf(w, h) - 1) / 2).toFloat().coerceAtLeast(1f))
    private val tap = ceil(reach).toInt()
    private var edge = Float.MAX_VALUE

    private class Stats(val r: Float, val g: Float, val b: Float, val luma: Float, val clipped: Float, val ridge: Float) {
        val chromaR get() = r / maxOf(r + g + b, 1f)
        val chromaG get() = g / maxOf(r + g + b, 1f)
    }

    fun measure(): FaceMetrics {
        edge = Float.MAX_VALUE
        val face = box(intArrayOf(CHEEK_L, CHEEK_R, FOREHEAD_TOP, CHIN), shrink = 0.15f, step = 2)
        val frame = stats(1, 1, w - 2, h - 2, step = 8, note = false)
        val cheekL = patch(CHEEK_IN_L, 0.08f)
        val cheekR = patch(CHEEK_IN_R, 0.08f)
        val skin = Stats(
            (cheekL.r + cheekR.r) / 2, (cheekL.g + cheekR.g) / 2, (cheekL.b + cheekR.b) / 2,
            (cheekL.luma + cheekR.luma) / 2, 0f, 0f,
        )
        val fore = patch(FOREHEAD, 0.06f)
        val bridge = patch(BRIDGE, 0.07f, 0.035f)
        val lower = patch(LIP_LOW, CHIN, 0.05f)
        val sharp = sharpness()
        noteAround(px(FOREHEAD), py(FOREHEAD), SKIN_FORE)
        noteAround(px(CHEEK_IN_L), py(CHEEK_IN_L), SKIN_CHEEK)
        noteAround(px(CHEEK_IN_R), py(CHEEK_IN_R), SKIN_CHEEK)
        val skinL = maxOf(skin.luma, 1f)
        val m = f.matrix
        return FaceMetrics(
            luma = face.luma,
            clipped = face.clipped,
            frameLuma = frame.luma,
            sideBalance = (cheekL.luma - cheekR.luma) / maxOf(cheekL.luma + cheekR.luma, 1f),
            sharpness = sharp,
            // The smoothest skin patch is the floor: hair or stubble on one patch cannot raise it.
            bridgeEdges = bridge.ridge - minOf(fore.ridge, cheekL.ridge, cheekR.ridge),
            lowerChroma = chroma(lower, skin),
            lowerShade = lower.luma / skinL,
            foreChroma = chroma(fore, skin),
            foreShade = fore.luma / skinL,
            widthFrac = faceW / w,
            margin = if (faceW > 0f) edge / faceW else -1f,
            yaw = yawDeg(m),
            pitch = pitchDeg(m),
            roll = rollDeg(m),
        )
    }

    /** Mean R, G, B of both cheeks, and the forehead if [forehead]; unsmoothed. */
    fun skin(forehead: Boolean): FloatArray {
        val l = patch(CHEEK_IN_L, SKIN_CHEEK, ridge = false)
        val r = patch(CHEEK_IN_R, SKIN_CHEEK, ridge = false)
        if (!forehead) return floatArrayOf((l.r + r.r) / 2, (l.g + r.g) / 2, (l.b + r.b) / 2)
        val c = patch(FOREHEAD, SKIN_FORE, ridge = false)
        return floatArrayOf((c.r + l.r + r.r) / 3, (c.g + l.g + r.g) / 3, (c.b + l.b + r.b) / 3)
    }

    private fun chroma(a: Stats, b: Stats) = hypot(a.chromaR - b.chromaR, a.chromaG - b.chromaG)

    private fun px(i: Int) = f.x(i) * w
    private fun py(i: Int) = f.y(i) * h

    private fun patch(i: Int, rx: Float, ry: Float = rx, ridge: Boolean = true) = around(px(i), py(i), rx, ry, ridge)
    private fun patch(a: Int, b: Int, r: Float) = around((px(a) + px(b)) / 2, (py(a) + py(b)) / 2, r, r, ridge = false)

    private fun around(cx: Float, cy: Float, rx: Float, ry: Float, ridge: Boolean): Stats = stats(
        (cx - rx * faceW).toInt(), (cy - ry * faceW).toInt(), (cx + rx * faceW).toInt(), (cy + ry * faceW).toInt(),
        step = 1, ridge = ridge,
    )

    private fun noteAround(cx: Float, cy: Float, r: Float) =
        note((cx - r * faceW).toInt(), (cy - r * faceW).toInt(), (cx + r * faceW).toInt(), (cy + r * faceW).toInt())

    /** Shrinks [edge] to the pixels between this box, taps included, and the frame border. */
    private fun note(x0: Int, y0: Int, x1: Int, y1: Int) {
        val d = minOf(minOf(x0, y0), minOf(w - 1 - x1, h - 1 - y1)) - tap
        if (d < edge) edge = d.toFloat()
    }

    private fun box(ids: IntArray, shrink: Float, step: Int): Stats {
        val l = ids.minOf { px(it) }
        val r = ids.maxOf { px(it) }
        val t = ids.minOf { py(it) }
        val b = ids.maxOf { py(it) }
        val dx = (r - l) * shrink
        val dy = (b - t) * shrink
        return stats((l + dx).toInt(), (t + dy).toInt(), (r - dx).toInt(), (b - dy).toInt(), step)
    }

    private fun lumaAt(x: Int, y: Int): Float {
        val c = px[y * w + x]
        return 0.299f * (c shr 16 and 0xFF) + 0.587f * (c shr 8 and 0xFF) + 0.114f * (c and 0xFF)
    }

    private fun lumaY(x: Int, y: Float): Float {
        val y0 = y.toInt()
        val a = lumaAt(x, y0)
        val k = y - y0
        return if (k <= 0f) a else a + (lumaAt(x, y0 + 1) - a) * k
    }

    private fun lumaX(x: Float, y: Int): Float {
        val x0 = x.toInt()
        val a = lumaAt(x0, y)
        val k = x - x0
        return if (k <= 0f) a else a + (lumaAt(x0 + 1, y) - a) * k
    }

    /** Inclusive box, clamped so the taps stay in bounds; [ridge] adds [ridgeOf]. */
    private fun stats(x0: Int, y0: Int, x1: Int, y1: Int, step: Int, ridge: Boolean = false, note: Boolean = true): Stats {
        if (note) note(x0, y0, x1, y1)
        val e = tap
        var r = 0.0
        var g = 0.0
        var b = 0.0
        var l = 0.0
        var rd = 0.0
        var clip = 0
        var n = 0
        for (y in y0.coerceIn(e, h - 1 - e)..y1.coerceIn(e, h - 1 - e) step step) {
            for (x in x0.coerceIn(1, w - 2)..x1.coerceIn(1, w - 2) step step) {
                val c = px[y * w + x]
                r += c shr 16 and 0xFF
                g += c shr 8 and 0xFF
                b += c and 0xFF
                val v = lumaAt(x, y)
                l += v
                if (v >= 250f) clip++
                if (ridge) rd += abs(2 * v - lumaY(x, y - reach) - lumaY(x, y + reach))
                n++
            }
        }
        if (n == 0) return Stats(0f, 0f, 0f, 0f, 0f, 0f)
        return Stats(
            (r / n).toFloat(), (g / n).toFloat(), (b / n).toFloat(), (l / n).toFloat(), clip.toFloat() / n,
            ridgeOf(rd, l),
        )
    }

    /** Vertical 2nd difference over luma: a frame bar reads; a ramp or lit nose side does not. */
    private fun ridgeOf(sum: Double, luma: Double) = if (luma > 0) (sum / luma).toFloat() else 0f

    /** Laplacian SD over mean luma, eye corners to mouth, taps and stride scaled to face width. */
    private fun sharpness(): Float {
        val d = tap
        val bx0 = minOf(px(EYE_OUT_R), px(EYE_OUT_L)).toInt()
        val bx1 = maxOf(px(EYE_OUT_R), px(EYE_OUT_L)).toInt()
        val by0 = py(EYE_R_TOP).toInt()
        val by1 = py(LIP_UP).toInt()
        note(bx0, by0, bx1, by1)
        var sum = 0.0
        var sq = 0.0
        var luma = 0.0
        var n = 0
        for (y in by0.coerceIn(d, h - 1 - d)..by1.coerceIn(d, h - 1 - d) step d) {
            for (x in bx0.coerceIn(d, w - 1 - d)..bx1.coerceIn(d, w - 1 - d) step d) {
                val c = lumaAt(x, y)
                val lap = 4 * c - lumaX(x - reach, y) - lumaX(x + reach, y) - lumaY(x, y - reach) - lumaY(x, y + reach)
                sum += lap
                sq += lap * lap
                luma += c
                n++
            }
        }
        if (n == 0 || luma <= 0) return 0f
        val mean = sum / n
        return (sqrt(maxOf(0.0, sq / n - mean * mean)) / (luma / n)).toFloat()
    }

    /** MediaPipe face-mesh landmark ids. */
    companion object {
        const val CHEEK_L = FaceFrame.CHEEK_L
        const val CHEEK_R = FaceFrame.CHEEK_R
        const val FOREHEAD_TOP = FaceFrame.FOREHEAD
        const val CHIN = FaceFrame.CHIN
        const val FOREHEAD = 151
        const val BRIDGE = 168
        const val CHEEK_IN_R = 50
        const val CHEEK_IN_L = 280
        const val EYE_R_TOP = 159
        const val EYE_OUT_R = 33
        const val EYE_OUT_L = 263
        const val LIP_UP = 13
        const val LIP_LOW = 14

        /** Tap spacing of the contrast metrics, in face widths. */
        const val TAP = 0.01f
        private const val SKIN_FORE = 0.1f
        private const val SKIN_CHEEK = 0.11f
    }
}
