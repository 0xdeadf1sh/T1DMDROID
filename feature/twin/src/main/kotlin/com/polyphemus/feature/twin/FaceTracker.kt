package com.polyphemus.feature.twin

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import com.google.mediapipe.tasks.components.containers.Connection
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.hypot
import kotlin.math.sqrt

/** [points] x,y,z per landmark, normalized to the upright [width]×[height]; [issue] latched. */
internal class FaceFrame(
    val points: FloatArray,
    val width: Int,
    val height: Int,
    val metrics: FaceMetrics? = null,
    val eyesShutS: Float = 0f,
    val matrix: FloatArray? = null,
    val issue: FaceIssue? = null,
) {
    val count: Int get() = points.size / 3
    fun x(i: Int) = points[i * 3]
    fun y(i: Int) = points[i * 3 + 1]

    /** Face width as a fraction of the frame width. */
    fun widthFraction(): Float = span(CHEEK_L, CHEEK_R) / width

    private fun span(a: Int, b: Int): Float {
        val dx = (x(a) - x(b)) * width
        val dy = (y(a) - y(b)) * height
        return sqrt(dx * dx + dy * dy)
    }

    companion object {
        const val NOSE = 1
        const val FOREHEAD = 10
        const val CHIN = 152
        const val CHEEK_L = 234
        const val CHEEK_R = 454
    }
}

/** Mesh edges as flat start,end pairs, built once from MediaPipe's connection sets. */
internal object FaceMesh {
    val tesselation: IntArray by lazy { pairs(FaceLandmarker.FACE_LANDMARKS_TESSELATION) }
    val contours: IntArray by lazy {
        pairs(
            FaceLandmarker.FACE_LANDMARKS_FACE_OVAL +
                FaceLandmarker.FACE_LANDMARKS_LIPS +
                FaceLandmarker.FACE_LANDMARKS_LEFT_EYE +
                FaceLandmarker.FACE_LANDMARKS_RIGHT_EYE +
                FaceLandmarker.FACE_LANDMARKS_LEFT_EYE_BROW +
                FaceLandmarker.FACE_LANDMARKS_RIGHT_EYE_BROW,
        )
    }

    private fun pairs(set: Set<Connection>): IntArray = set.flatMap { listOf(it.start(), it.end()) }.toIntArray()
}

/** Landmarks and checks CameraX frames; the newest result lands in [latest], null when no face. */
internal class FaceTracker(
    context: Context,
    private val latest: AtomicReference<FaceFrame?>,
    private val pulse: PulseTrack,
    private val blink: BlinkTrack,
    private val armed: AtomicBoolean,
) : Closeable {
    private var lastTs = 0L
    private var lastLogTs = 0L
    private var upright: Bitmap? = null
    private var pixels = IntArray(0)
    private var smoothed: FaceMetrics? = null
    private var noseX = Float.NaN
    private var noseY = 0f
    private var noseNs = 0L
    private var motion = 0f
    private var shutSinceNs = 0L
    private val latch = IssueLatch()
    private var foreSkin = false
    private var blinkL = -1
    private var blinkR = -1

    private val landmarker: FaceLandmarker = run {
        val bytes = context.assets.open("face_landmarker.task").use { it.readBytes() }
        val model = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).apply { rewind() }
        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(model).build())
            .setRunningMode(RunningMode.VIDEO)
            .setNumFaces(1)
            .setOutputFaceBlendshapes(true)
            .setOutputFacialTransformationMatrixes(true)
            .build()
        FaceLandmarker.createFromOptions(context, options)
    }

    /** Analyzer thread only. Always closes [proxy]. */
    fun analyze(proxy: ImageProxy) {
        proxy.use {
            val frame = uprightOf(it.toBitmap(), it.imageInfo.rotationDegrees)
            val ts = maxOf(SystemClock.uptimeMillis(), lastTs + 1)
            lastTs = ts
            val result = runCatching { landmarker.detectForVideo(BitmapImageBuilder(frame).build(), ts) }
                .onFailure { e -> Log.w(TAG, "landmarker error", e) }
                .getOrNull()
            val tNs = it.imageInfo.timestamp
            val lm = result?.faceLandmarks()?.firstOrNull()
            if (result == null || lm == null) {
                smoothed = null
                latch.reset()
                noseX = Float.NaN
                shutSinceNs = 0L
                latest.set(null)
                pulse.add(tNs, 0f, 0f, 0f, usable = false)
                blink.add(tNs, 0f, usable = false)
                return
            }
            val pts = FloatArray(lm.size * 3)
            lm.forEachIndexed { i, p ->
                pts[i * 3] = p.x()
                pts[i * 3 + 1] = p.y()
                pts[i * 3 + 2] = p.z()
            }
            val pose = result.facialTransformationMatrixes().orElse(null)?.firstOrNull()
            val w = frame.width
            val h = frame.height
            if (pixels.size != w * h) pixels = IntArray(w * h)
            frame.getPixels(pixels, 0, w, 0, 0, w, h)
            val quality = FaceQuality(pixels, w, h, FaceFrame(pts, w, h, matrix = pose))
            val now = quality.measure()
            val m = smoothed?.blend(now, SMOOTHING) ?: now
            smoothed = m
            val issue = latch.update(m)
            val raw = eyesShut(result)
            val shut = raw?.let { s -> blink.closure(s) }
            if (shut == null || shut < SHUT) shutSinceNs = 0L else if (shutSinceNs == 0L) shutSinceNs = tNs
            val shutS = if (shutSinceNs == 0L) 0f else (tNs - shutSinceNs) / 1e9f
            val face = FaceFrame(pts, w, h, m, shutS, pose, issue)
            trackMotion(face, tNs)
            val fore = m.foreheadIsSkin(foreSkin)
            // Pooling a patch in or out steps the skin mean, which the pulse would read as a beat.
            if (fore != foreSkin) pulse.reset()
            foreSkin = fore
            if (ts - lastLogTs > 1_000) {
                lastLogTs = ts
                Log.d(TAG, "quality $m -> $issue motion=$motion shut=$raw/$shut fore=$fore")
            }
            latest.set(face)
            val skin = quality.skin(fore)
            pulse.add(tNs, skin[0], skin[1], skin[2], usable = faceReady(face) && armed.get() && motion < MAX_MOTION)
            // Eyes may close here: long closures are what PERCLOS counts.
            blink.add(tNs, raw ?: 0f, usable = raw != null && faceReady(face, eyes = false))
        }
    }

    /** Smoothed nose speed in face widths per second; landmark jitter alone reads about 0.1. */
    private fun trackMotion(f: FaceFrame, tNs: Long) {
        val fw = f.widthFraction() * f.width
        val x = f.x(FaceFrame.NOSE) * f.width
        val y = f.y(FaceFrame.NOSE) * f.height
        if (!noseX.isNaN() && tNs > noseNs && fw > 0f) {
            val v = hypot(x - noseX, y - noseY) / fw / ((tNs - noseNs) / 1e9f)
            motion += (v - motion) * MOTION_SMOOTHING
        } else {
            motion = 0f
        }
        noseX = x
        noseY = y
        noseNs = tNs
    }

    /** Mean of eyeBlinkLeft and eyeBlinkRight, 0 open .. 1 shut; null without blendshapes. */
    private fun eyesShut(result: FaceLandmarkerResult): Float? {
        val shapes = result.faceBlendshapes().orElse(null)?.firstOrNull() ?: return null
        if (blinkL < 0) {
            blinkL = shapes.indexOfFirst { it.categoryName() == "eyeBlinkLeft" }
            blinkR = shapes.indexOfFirst { it.categoryName() == "eyeBlinkRight" }
        }
        if (blinkL !in shapes.indices || blinkR !in shapes.indices) return null
        return (shapes[blinkL].score() + shapes[blinkR].score()) / 2
    }

    /** [src] rotated upright into one reused bitmap, so landmarks and pixels share axes. */
    private fun uprightOf(src: Bitmap, degrees: Int): Bitmap {
        val sideways = degrees % 180 != 0
        val w = if (sideways) src.height else src.width
        val h = if (sideways) src.width else src.height
        val dst = upright?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { upright = it }
        val m = Matrix().apply {
            postRotate(degrees.toFloat(), src.width / 2f, src.height / 2f)
            postTranslate((w - src.width) / 2f, (h - src.height) / 2f)
        }
        Canvas(dst).drawBitmap(src, m, null)
        return dst
    }

    override fun close() = landmarker.close()

    private companion object {
        const val TAG = "FaceTracker"
        const val SMOOTHING = 0.3f
        const val MOTION_SMOOTHING = 0.2f
        const val SHUT = 0.5f

        /** Untuned: face widths per second. */
        const val MAX_MOTION = 0.5f
    }
}
