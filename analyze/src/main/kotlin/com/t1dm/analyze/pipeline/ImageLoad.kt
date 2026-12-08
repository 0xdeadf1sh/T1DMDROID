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
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "not a decodable image" }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: error("not a decodable image")
        val exif = runCatching { ExifInterface(bytes.inputStream()) }.getOrNull()
        val oriented = orient(raw, exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
        return Photo(toImg(oriented), captureDate(exif))
    }

    /** A camera frame already rotated upright by the caller; it was taken now. */
    fun fromCamera(bitmap: Bitmap, rotationDegrees: Int, capture: CaptureDate): Photo {
        val m = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
        val up = if (rotationDegrees % 360 == 0) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
        return Photo(toImg(up), capture)
    }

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
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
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
        val px = IntArray(opaque.width * opaque.height)
        opaque.getPixels(px, 0, opaque.width, 0, 0, opaque.width, opaque.height)
        return Img(opaque.width, opaque.height, px)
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
