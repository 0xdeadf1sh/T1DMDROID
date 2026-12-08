package com.t1dm.analyze.face

import com.t1dm.analyze.image.Img
import com.t1dm.analyze.image.Resample
import kotlin.math.ceil

/** contract.md §3 steps 3-5 on decoded pixels; the JPEG round trip is the platform's. */
object FaceCrop {
    const val SIZE = 224

    fun warp(src: Img, a: Alignment): Img {
        val inv = FaceAlign.inverseMap(a)
        return if (a.areaWarp) {
            Resample.warpArea(src, inv, a.s, ceil(a.side / a.s).toInt().coerceAtLeast(2))
        } else {
            Resample.warpCubic(src, inv, a.s)
        }
    }

    fun resize(crop: Img): Img =
        if (crop.w > SIZE) Resample.resizeArea(crop, SIZE, SIZE) else Resample.resizeCvCubic(crop, SIZE, SIZE)

    fun tensor(img224: Img): FloatArray {
        require(img224.w == SIZE && img224.h == SIZE)
        return img224.toChw(0.5f, 0.5f)
    }
}
