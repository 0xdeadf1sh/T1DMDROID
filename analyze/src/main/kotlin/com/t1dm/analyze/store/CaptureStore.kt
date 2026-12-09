package com.t1dm.analyze.store

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import com.t1dm.analyze.face.CaptureDate
import com.t1dm.analyze.pipeline.ImageLoad
import com.t1dm.analyze.pipeline.Photo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId

/** What a capture was taken for: the model it goes to and, for a specialist, its modality. */
enum class CaptureKind(val id: String, val model: String, val modality: String) {
    FACE("face", "face", ""),
    EYE("eye", "eye", "external"),
    SKIN("skin", "skin", "clinical"),
    ;

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }
    }
}

/** A decrypted output and the job record it decodes with. */
class StoredResult(val job: PendingJob, val y: DoubleArray, val at: Long)

/** [rotation] turns the stored JPEG upright. */
data class Capture(
    val id: String,
    val kind: CaptureKind,
    val takenAt: Long,
    val rotation: Int,
    val vitals: Map<String, Double>,
    val results: List<StoredResult>,
) {
    fun captureDate(zone: ZoneId = ZoneId.systemDefault()): CaptureDate {
        val d = Instant.ofEpochMilli(takenAt).atZone(zone).toLocalDate()
        return CaptureDate(d.year, d.monthValue, d.dayOfMonth)
    }
}

/** Photos and their results, each file sealed by [BlobCrypt]; [items] is null until [load]. */
class CaptureStore(
    private val dir: File,
    sealer: Sealer,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val crypt = BlobCrypt(File(dir, "key"), sealer)
    private val lock = Mutex()
    private val _items = MutableStateFlow<List<Capture>?>(null)
    val items: StateFlow<List<Capture>?> = _items.asStateFlow()

    suspend fun load() {
        if (_items.value != null) return
        lock.withLock {
            if (_items.value != null) return
            _items.value = withContext(io) { readAll() }
        }
    }

    /** A JPEG as CameraX gave it, or a frame to encode; the thumbnail is made upright. */
    suspend fun add(kind: CaptureKind, jpeg: ByteArray?, bitmap: Bitmap?, rotation: Int, vitals: Map<String, Double>): Capture {
        load()
        return lock.withLock {
            withContext(io) {
                val bytes = jpeg ?: encode(bitmap ?: error("no image"), FULL_QUALITY)
                val c = Capture(newId(), kind, clock(), rotation, vitals, emptyList())
                write("${c.id}.img", bytes)
                write("${c.id}.thumb", thumbnail(bytes, rotation))
                writeMeta(c)
                _items.update { listOf(c) + it.orEmpty() }
                c
            }
        }
    }

    suspend fun thumb(id: String): Bitmap? = withContext(io) {
        runCatching { decode(read("$id.thumb"), Int.MAX_VALUE, 0) }.onFailure { Timber.w(it, "thumb") }.getOrNull()
    }

    /** Upright, longer side at most [maxSide]. */
    suspend fun image(c: Capture, maxSide: Int): Bitmap? = withContext(io) {
        runCatching { decode(read("${c.id}.img"), maxSide, c.rotation) }.onFailure { Timber.w(it, "image") }.getOrNull()
    }

    suspend fun photo(c: Capture): Photo = withContext(io) {
        ImageLoad.fromCameraJpeg(read("${c.id}.img"), c.rotation, c.captureDate())
    }

    /** A result for a capture since deleted is dropped. */
    suspend fun addResult(job: PendingJob, y: DoubleArray) {
        if (job.capture.isEmpty()) return
        load()
        lock.withLock {
            withContext(io) {
                val c = _items.value?.firstOrNull { it.id == job.capture } ?: return@withContext
                val next = c.copy(results = c.results + StoredResult(job, y, clock()))
                writeMeta(next)
                _items.update { list -> list?.map { if (it.id == c.id) next else it } }
            }
        }
    }

    suspend fun delete(ids: Set<String>) {
        load()
        lock.withLock {
            withContext(io) {
                ids.forEach(::deleteFiles)
                _items.update { list -> list?.filterNot { it.id in ids } }
            }
        }
    }

    suspend fun wipe() = lock.withLock {
        withContext(io) {
            dir.listFiles()?.forEach { it.delete() }
            crypt.destroy()
            _items.value = emptyList()
        }
    }

    private fun readAll(): List<Capture> {
        val metas = dir.listFiles { f -> f.name.endsWith(".meta") }.orEmpty()
        return metas.mapNotNull { f ->
            val id = f.name.removeSuffix(".meta")
            try {
                parseMeta(id, String(crypt.open(f.name, f.readBytes())))
            } catch (e: KeyLostException) {
                Timber.w("capture $id unreadable: ${e.message}")
                deleteFiles(id)
                null
            } catch (e: Exception) {
                Timber.w(e, "capture $id skipped")
                null
            }
        }.sortedByDescending { it.takenAt }
    }

    private fun write(name: String, plain: ByteArray) = BlobCrypt.writeAtomic(File(dir, name), crypt.seal(name, plain))

    private fun read(name: String): ByteArray = crypt.open(name, File(dir, name).readBytes())

    private fun deleteFiles(id: String) {
        listOf("img", "thumb", "meta").forEach { File(dir, "$id.$it").delete() }
    }

    private fun writeMeta(c: Capture) {
        val o = JsonObject(
            mapOf(
                "kind" to JsonPrimitive(c.kind.id),
                "taken" to JsonPrimitive(c.takenAt),
                "rot" to JsonPrimitive(c.rotation),
                "vitals" to JsonObject(c.vitals.mapValues { JsonPrimitive(it.value) }),
                "results" to JsonArray(
                    c.results.map { r ->
                        JsonObject(
                            mapOf(
                                "job" to JsonPrimitive(r.job.toJson()),
                                "y" to JsonArray(r.y.map { JsonPrimitive(it) }),
                                "at" to JsonPrimitive(r.at),
                            ),
                        )
                    },
                ),
            ),
        )
        write("${c.id}.meta", o.toString().toByteArray())
    }

    private fun parseMeta(id: String, text: String): Capture {
        val o = Json.parseToJsonElement(text).jsonObject
        return Capture(
            id = id,
            kind = CaptureKind.of(o.getValue("kind").jsonPrimitive.content) ?: error("kind"),
            takenAt = o.getValue("taken").jsonPrimitive.long,
            rotation = o.getValue("rot").jsonPrimitive.int,
            vitals = o["vitals"]?.jsonObject?.mapValues { it.value.jsonPrimitive.double }.orEmpty(),
            results = o["results"]?.jsonArray?.map { e ->
                val r = e.jsonObject
                StoredResult(
                    PendingJob.parse(r.getValue("job").jsonPrimitive.content),
                    r.getValue("y").jsonArray.map { it.jsonPrimitive.double }.toDoubleArray(),
                    r.getValue("at").jsonPrimitive.long,
                )
            }.orEmpty(),
        )
    }

    private companion object {
        const val FULL_QUALITY = 95
        const val THUMB_QUALITY = 80
        const val THUMB_SIDE = 384

        fun newId(): String = ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

        fun encode(b: Bitmap, quality: Int): ByteArray =
            ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

        fun thumbnail(jpeg: ByteArray, rotation: Int): ByteArray {
            val b = decode(jpeg, THUMB_SIDE, rotation)
            return try {
                encode(b, THUMB_QUALITY)
            } finally {
                b.recycle()
            }
        }

        /** Power-of-two subsample to at least [maxSide], exact scale down, then [rotation]. */
        fun decode(jpeg: ByteArray, maxSide: Int, rotation: Int): Bitmap {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "not a decodable image" }
            val longer = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (longer / (sample * 2) >= maxSide) sample *= 2
            val raw = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: error("not a decodable image")
            val f = minOf(1f, maxSide.toFloat() / maxOf(raw.width, raw.height))
            if (f == 1f && rotation % 360 == 0) return raw
            val m = Matrix().apply {
                postScale(f, f)
                postRotate(rotation.toFloat())
            }
            return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
        }
    }
}
