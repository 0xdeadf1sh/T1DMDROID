package com.t1dm.analyze.pipeline

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import com.t1dm.analyze.face.CaptureDate
import com.t1dm.analyze.image.Img
import java.io.ByteArrayOutputStream

/** A decoded, upright photo and what its EXIF says about when it was taken. */
class Photo(val img: Img, val capture: CaptureDate)

object ImageLoad {
    /** Longer side above this is decoded at a power-of-two subsample, to bound memory. */
    const val MAX_SIDE = 4096

    fun fromUri(resolver: ContentResolver, uri: Uri): Photo {
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("cannot open the photo")
        return fromBytes(bytes)
    }

    fun fromBytes(bytes: ByteArray): Photo {
        val raw = decodeCapped(bytes)
        val exif = runCatching { ExifInterface(bytes.inputStream()) }.getOrNull()
        val oriented = orient(raw, exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
        return Photo(consume(oriented), captureDate(exif))
    }

    /** A CameraX JPEG, turned upright by CameraX's [rotationDegrees] (not EXIF); taken now. */
    fun fromCameraJpeg(bytes: ByteArray, rotationDegrees: Int, capture: CaptureDate): Photo =
        Photo(consume(rotate(decodeCapped(bytes), rotationDegrees)), capture)

    /** A non-JPEG camera frame; scaled to [MAX_SIDE] like a picked photo, then turned upright. */
    fun fromCamera(bitmap: Bitmap, rotationDegrees: Int, capture: CaptureDate): Photo {
        val longer = maxOf(bitmap.width, bitmap.height)
        val capped = if (longer <= MAX_SIDE) {
            bitmap
        } else {
            val f = MAX_SIDE.toDouble() / longer
            Bitmap.createScaledBitmap(bitmap, maxOf(1, (bitmap.width * f).toInt()), maxOf(1, (bitmap.height * f).toInt()), true)
                .also { bitmap.recycle() }
        }
        return Photo(consume(rotate(capped, rotationDegrees)), capture)
    }

    /** Power-of-two subsample so the longer side is at most [MAX_SIDE]. */
    private fun decodeCapped(bytes: ByteArray): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "not a decodable image" }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: error("not a decodable image")
    }

    private fun rotate(src: Bitmap, degrees: Int): Bitmap {
        if (degrees % 360 == 0) return src
        val m = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true).also { if (it !== src) src.recycle() }
    }

    /** [toImg], then frees the bitmap, so at most one bitmap and one pixel array are alive. */
    private fun consume(b: Bitmap): Img = toImg(b).also { b.recycle() }

    fun orient(src: Bitmap, orientation: Int?): Bitmap {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.setRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> m.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.setRotate(-90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> m.setRotate(-90f)
            else -> return src
        }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true).also { if (it !== src) src.recycle() }
    }

    /** Alpha is composited onto opaque black (contract_specialists.md §3 step 1). */
    fun toImg(b: Bitmap): Img {
        val opaque = if (b.hasAlpha()) {
            Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { o ->
                Canvas(o).apply { drawColor(Color.BLACK); drawBitmap(b, 0f, 0f, null) }
            }
        } else {
            b
        }
        val w = opaque.width
        val h = opaque.height
        val px = IntArray(w * h)
        opaque.getPixels(px, 0, w, 0, 0, w, h)
        if (opaque !== b) opaque.recycle()
        return Img(w, h, px)
    }

    fun toBitmap(img: Img): Bitmap = Bitmap.createBitmap(img.px, img.w, img.h, Bitmap.Config.ARGB_8888)

    /** Encode at quality 95 and decode again, as the training crops were stored. */
    fun jpegRoundTrip(img: Img): Img {
        val out = ByteArrayOutputStream()
        check(toBitmap(img).compress(Bitmap.CompressFormat.JPEG, 95, out)) { "JPEG encode failed" }
        val bytes = out.toByteArray()
        val back = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("JPEG decode failed")
        return toImg(back)
    }

    private fun captureDate(exif: ExifInterface?): CaptureDate {
        val s = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: exif?.getAttribute(ExifInterface.TAG_DATETIME) ?: return CaptureDate()
        val m = Regex("""^(\d{4}):(\d{2}):(\d{2})""").find(s.trim()) ?: return CaptureDate()
        val (y, mo, d) = m.destructured
        val year = y.toInt().takeIf { it in 1826..2200 } ?: return CaptureDate()
        val month = mo.toInt().takeIf { it in 1..12 } ?: return CaptureDate(year)
        val day = d.toInt().takeIf { it in 1..31 } ?: return CaptureDate(year, month)
        return CaptureDate(year, month, day)
    }
}
