package com.polyphemus.analyze.pipeline

import android.content.Context
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.polyphemus.analyze.face.FivePoints
import com.polyphemus.analyze.face.P2
import com.polyphemus.analyze.image.Img
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Five keypoints from MediaPipe's face mesh, standing in for SCRFD (docs/ANALYZE.md, Face). */
class Landmarks(context: Context) : Closeable {
    private val landmarker: FaceLandmarker = run {
        val bytes = context.assets.open(ASSET).use { it.readBytes() }
        val model = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).apply { rewind() }
        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(model).build())
            .setRunningMode(RunningMode.IMAGE)
            .setNumFaces(1)
            .build()
        FaceLandmarker.createFromOptions(context, options)
    }

    /** Null when no face is found. */
    fun detect(img: Img): FivePoints? {
        val bmp = ImageLoad.toBitmap(img)
        val lm = landmarker.detect(BitmapImageBuilder(bmp).build()).faceLandmarks().firstOrNull() ?: return null
        fun p(i: Int) = P2(lm[i].x().toDouble() * img.w, lm[i].y().toDouble() * img.h)
        fun mid(a: Int, b: Int) = P2((p(a).x + p(b).x) / 2, (p(a).y + p(b).y) / 2)
        val (eyeA, eyeB) = if (lm.size > IRIS_B) p(IRIS_A) to p(IRIS_B) else mid(33, 133) to mid(362, 263)
        return FivePoints.of(eyeA, eyeB, p(NOSE_TIP), p(MOUTH_A), p(MOUTH_B))
    }

    override fun close() = landmarker.close()

    companion object {
        /** Shipped in :feature:twin's assets, merged into the APK. */
        const val ASSET = "face_landmarker.task"
        const val IRIS_A = 468
        const val IRIS_B = 473
        const val NOSE_TIP = 1
        const val MOUTH_A = 61
        const val MOUTH_B = 291
    }
}
