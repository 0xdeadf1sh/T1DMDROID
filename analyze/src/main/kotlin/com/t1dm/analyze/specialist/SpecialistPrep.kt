package com.t1dm.analyze.specialist

import com.t1dm.analyze.image.Img
import com.t1dm.analyze.image.Resample
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** contract_specialists.md §3 steps 2-3 and 5-6, and the §4 views, on decoded pixels. */
object SpecialistPrep {
    val ROTATABLE = setOf("dermoscopic", "clinical", "overview", "tbp")

    /** cv2 COLOR_RGB2GRAY in its 14-bit fixed point. */
    fun grey(img: Img): IntArray = IntArray(img.w * img.h) {
        (img.r(it) * 4899 + img.g(it) * 9617 + img.b(it) * 1868 + 8192) shr 14
    }

    /** numpy.percentile with linear interpolation. */
    fun percentile(v: IntArray, q: Double): Double {
        val s = v.sorted()
        val pos = (s.size - 1) * q / 100.0
        val lo = floor(pos).toInt()
        val hi = min(lo + 1, s.size - 1)
        return s[lo] + (s[hi] - s[lo]) * (pos - lo)
    }

    data class Box(val x: Int, val y: Int, val w: Int, val h: Int, val area: Int)

    /** Largest 8-connected component of [mask], as cv2.connectedComponentsWithStats has it. */
    fun largestComponent(mask: BooleanArray, w: Int, h: Int): Box? {
        val seen = BooleanArray(mask.size)
        val stack = IntArray(mask.size)
        var best: Box? = null
        for (start in mask.indices) {
            if (!mask[start] || seen[start]) continue
            var sp = 0
            stack[sp++] = start
            seen[start] = true
            var x0 = w; var y0 = h; var x1 = -1; var y1 = -1; var n = 0
            while (sp > 0) {
                val p = stack[--sp]
                val px = p % w
                val py = p / w
                n++
                x0 = min(x0, px); y0 = min(y0, py); x1 = max(x1, px); y1 = max(y1, py)
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = px + dx
                    val ny = py + dy
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                    val q = ny * w + nx
                    if (mask[q] && !seen[q]) { seen[q] = true; stack[sp++] = q }
                }
            }
            if (best == null || n > best.area) best = Box(x0, y0, x1 - x0 + 1, y1 - y0 + 1, n)
        }
        return best
    }

    /** Longer side to 256: INTER_AREA on a shrink, bilinear (cv2's fallback) on growth. */
    fun toLonger256(g: IntArray, w: Int, h: Int): Triple<IntArray, Int, Int> {
        val f = 256.0 / max(w, h)
        val nw = max(1, (w * f).roundToInt())
        val nh = max(1, (h * f).roundToInt())
        val img = Img(w, h, IntArray(w * h) { (0xFF shl 24) or (g[it] shl 16) or (g[it] shl 8) or g[it] })
        val out = if (f < 1) {
            Resample.resizeArea(img, nw, nh)
        } else {
            Resample.resize(img, nw, nh, linearTaps(w, nw), linearTaps(h, nh))
        }
        return Triple(IntArray(nw * nh) { out.b(it) }, nw, nh)
    }

    fun linearTaps(inSize: Int, outSize: Int): Resample.Taps {
        val scale = inSize.toDouble() / outSize
        val starts = IntArray(outSize)
        val weights = Array(outSize) { d ->
            val f = (d + 0.5) * scale - 0.5
            val s = floor(f).toInt()
            starts[d] = s
            doubleArrayOf(1 - (f - s), f - s)
        }
        return Resample.Taps(starts, weights)
    }

    fun crop(img: Img, x0: Int, y0: Int, x1: Int, y1: Int): Img {
        val w = x1 - x0
        val h = y1 - y0
        return Img(w, h, IntArray(w * h) { img.px[(y0 + it / w) * img.w + x0 + it % w] })
    }

    fun fundusCrop(img: Img): Img {
        val (g, w, h) = toLonger256(grey(img), img.w, img.h)
        val t = max(10.0, 0.08 * percentile(g, 99.0))
        val box = largestComponent(BooleanArray(g.size) { g[it] > t }, w, h) ?: return img
        val s = max(img.w, img.h) / 256.0
        val x0 = floor(box.x * s).toInt().coerceIn(0, img.w - 1)
        val y0 = floor(box.y * s).toInt().coerceIn(0, img.h - 1)
        val x1 = ceil((box.x + box.w) * s).toInt().coerceIn(x0 + 1, img.w)
        val y1 = ceil((box.y + box.h) * s).toInt().coerceIn(y0 + 1, img.h)
        val c = crop(img, x0, y0, x1, y1)
        val side = max(c.w, c.h)
        val oy = (side - c.h) / 2
        val ox = (side - c.w) / 2
        val out = Img(side, side, IntArray(side * side) { 0xFF shl 24 })
        for (y in 0 until c.h) for (x in 0 until c.w) out.px[(y + oy) * side + x + ox] = c.px[y * c.w + x]
        return out
    }

    fun dermoscopicCrop(img: Img): Img {
        val g0 = grey(img)
        val b = max(2, floor(0.03 * min(img.w, img.h)).toInt())
        var dark = 0
        var total = 0
        for (y in 0 until img.h) for (x in 0 until img.w) {
            val strips = (if (y < b || y >= img.h - b) 1 else 0) + (if (x < b || x >= img.w - b) 1 else 0)
            if (strips == 0) continue
            total += strips
            if (g0[y * img.w + x] < 25) dark += strips
        }
        if (dark < 0.6 * total) return img
        val (g, w, h) = toLonger256(g0, img.w, img.h)
        val t = max(25.0, 0.15 * percentile(g, 99.0))
        val box = largestComponent(BooleanArray(g.size) { g[it] > t }, w, h) ?: return img
        val s = 256.0 / max(img.w, img.h)
        val x0 = floor(box.x / s).toInt().coerceIn(0, img.w - 1)
        val y0 = floor(box.y / s).toInt().coerceIn(0, img.h - 1)
        val x1 = min(img.w, ceil((box.x + box.w) / s).toInt())
        val y1 = min(img.h, ceil((box.y + box.h) / s).toInt())
        if (x1 <= x0 || y1 <= y0) return img
        val coverage = (x1 - x0).toDouble() * (y1 - y0) / (img.w.toDouble() * img.h)
        val ratio = (x1 - x0).toDouble() / (y1 - y0)
        val fill = box.area.toDouble() / (box.w * box.h)
        return if (coverage >= 0.2 && ratio in 0.9..1.1 && fill in 0.7..0.9) crop(img, x0, y0, x1, y1) else img
    }

    /** Tongue framing: the centred square of the shorter side, the camera guide's frame. */
    fun centerSquare(img: Img): Img {
        val side = min(img.w, img.h)
        val x0 = (img.w - side) / 2
        val y0 = (img.h - side) / 2
        return if (img.w == img.h) img else crop(img, x0, y0, x0 + side, y0 + side)
    }

    /** Step 3: INTER_AREA so the reference side (fundus: longer, else shorter) is at most 512. */
    fun sizeCap(img: Img, fundus: Boolean): Img {
        val ref = if (fundus) max(img.w, img.h) else min(img.w, img.h)
        if (ref <= 512) return img
        val f = 512.0 / ref
        return Resample.resizeArea(img, max(1, (img.w * f).roundToInt()), max(1, (img.h * f).roundToInt()))
    }

    /** Step 5: Pillow bicubic to [res] x [res], aspect not kept. */
    fun resize(img: Img, res: Int): Img = Resample.resizePilBicubic(img, res, res)

    /** §4 test-time views of the step-5 image: four entries, non-rotatable ones repeat two. */
    fun views(img: Img, modality: String, tta: Boolean): List<Img> {
        if (!tta) return listOf(img)
        val h = img.flipH()
        return if (modality in ROTATABLE) listOf(img, h, img.flipV(), h.flipV()) else listOf(img, h, img, h)
    }

    /** Step 6: v / 127.5 - 1, which equals (v / 255 - 0.5) / 0.5. */
    fun chw(img: Img): FloatArray = img.toChw(0.5f, 0.5f)
}
