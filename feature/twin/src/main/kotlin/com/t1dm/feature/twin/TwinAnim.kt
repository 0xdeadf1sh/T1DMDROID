package com.t1dm.feature.twin

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sqrt

/** One baked clip; [data] holds a pose per frame, laid out as [TwinAnim.pose] describes. */
internal class AnimClip(val fps: Float, val frames: Int, val loops: Boolean, private val data: FloatArray) {
    private val stride = data.size / frames
    val seconds: Float get() = (if (loops) frames else frames - 1) / fps

    /** The pose at [t] seconds into [out]; a loop wraps, a one-shot holds its last frame. */
    fun sample(t: Float, out: FloatArray) {
        val f = t * fps
        val at = if (loops) f - floor(f / frames) * frames else f.coerceIn(0f, (frames - 1).toFloat())
        val a = min(at.toInt(), frames - 1)
        val b = if (loops) (a + 1) % frames else min(a + 1, frames - 1)
        TwinAnim.mix(data, a * stride, data, b * stride, at - a, out)
    }
}

/** Clips retargeted onto the body's bones by `tools/twin-anim/bake.py`. */
internal class TwinAnim(val boneNames: List<String>, private val clips: Map<String, AnimClip>) {
    fun clip(name: String): AnimClip = requireNotNull(clips[name]) { "no clip named $name" }

    companion object {
        /** A pose: the root's shift in hip heights (xyz), then a parent-relative xyzw per bone. */
        fun pose(bones: Int) = FloatArray(3 + bones * 4).also { rest(it) }

        fun rest(out: FloatArray) {
            out.fill(0f)
            for (i in 6 until out.size step 4) out[i] = 1f
        }

        /** [a] towards [b] by [w], each quaternion the short way round; [out] may be either. */
        fun mix(a: FloatArray, ao: Int, b: FloatArray, bo: Int, w: Float, out: FloatArray) {
            for (k in 0 until 3) out[k] = a[ao + k] + (b[bo + k] - a[ao + k]) * w
            for (q in 3 until out.size step 4) {
                var dot = 0f
                for (k in 0 until 4) dot += a[ao + q + k] * b[bo + q + k]
                val wb = if (dot < 0f) -w else w
                var n = 0f
                for (k in 0 until 4) {
                    val v = a[ao + q + k] * (1f - w) + b[bo + q + k] * wb
                    out[q + k] = v
                    n += v * v
                }
                val inv = 1f / sqrt(n)
                for (k in 0 until 4) out[q + k] *= inv
            }
        }

        fun mix(a: FloatArray, b: FloatArray, w: Float, out: FloatArray) = mix(a, 0, b, 0, w, out)

        fun parse(bytes: ByteArray): TwinAnim {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4).also { b.get(it) }
            require(magic.contentEquals("TWA1".toByteArray())) { "not a twin animation" }
            val nb = b.int
            val nc = b.int
            val bones = List(nb) { b.name() }
            val clips = LinkedHashMap<String, AnimClip>()
            repeat(nc) {
                val name = b.name()
                val fps = b.float
                val frames = b.int
                val loops = b.get().toInt() != 0
                require(frames > 0 && fps > 0f) { "empty clip $name" }
                val data = FloatArray(frames * (3 + nb * 4))
                b.asFloatBuffer().get(data)
                b.position(b.position() + data.size * 4)
                clips[name] = AnimClip(fps, frames, loops, data)
            }
            require(!b.hasRemaining()) { "trailing bytes in twin animation" }
            return TwinAnim(bones, clips)
        }

        private fun ByteBuffer.name(): String = String(ByteArray(get().toInt() and 0xFF).also { get(it) })
    }
}
