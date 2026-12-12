package com.polyphemus.analyze.face

import com.polyphemus.analyze.image.Img
import com.polyphemus.analyze.image.Resample

/** contract.md §3 steps 3-5 on decoded pixels; the JPEG round trip is the platform's. */
object FaceCrop {
    const val SIZE = 224

    /** Training's cv2.warpPerspective(INTER_AREA) runs as INTER_LINEAR, so a shrink is bilinear. */
    fun warp(src: Img, a: Alignment): Img {
        val inv = FaceAlign.inverseMap(a)
        return if (a.shrinks) Resample.warpLinear(src, inv, a.s) else Resample.warpCubic(src, inv, a.s)
    }

    fun resize(crop: Img): Img =
        if (crop.w > SIZE) Resample.resizeArea(crop, SIZE, SIZE) else Resample.resizeCvCubic(crop, SIZE, SIZE)

    fun tensor(img224: Img): FloatArray {
        require(img224.w == SIZE && img224.h == SIZE)
        return img224.toChw(0.5f, 0.5f)
    }
}
