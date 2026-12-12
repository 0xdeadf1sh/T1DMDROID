package com.polyphemus.analyze.store

import kotlinx.coroutines.CancellationException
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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import timber.log.Timber
import java.io.File

/** A decrypted output and its job record; [takenAt] dates the photo, [at] the decryption. */
class Report(
    val id: String,
    val job: PendingJob,
    val y: DoubleArray,
    val at: Long,
    val takenAt: Long,
    /** False for a report held in memory only. */
    val stored: Boolean = true,
) {
    val model: String get() = job.model
    val modality: String get() = job.token
    val capture: String get() = job.capture
}

/** A result an older build kept inside its capture; [id] is the same on every retry. */
class LegacyResult(val id: String, val job: PendingJob, val y: DoubleArray, val at: Long, val takenAt: Long, val thumb: ByteArray?)

/** Sealed `<id>.rep` and `<id>.thumb` per result; [items] is null until [load], newest first. */
class ReportStore(
    private val dir: File,
    sealer: Sealer,
    /** Hands over legacy results, once, before the first read. */
    private val migrate: suspend (suspend (LegacyResult) -> Unit) -> Unit = {},
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val crypt = BlobCrypt(File(dir, "key"), sealer)
    private val lock = Mutex()
    private val _items = MutableStateFlow<List<Report>?>(null)
    val items: StateFlow<List<Report>?> = _items.asStateFlow()

    suspend fun load() {
        if (_items.value != null) return
        lock.withLock {
            if (_items.value != null) return
            try {
                migrate { r -> withContext(io) { writeReport(Report(r.id, r.job, r.y, r.at, r.takenAt), r.thumb) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "legacy results not moved")
            }
            _items.value = withContext(io) { readAll() }
        }
    }

    /** With [persist] false the report lives until the process ends and no file is written. */
    suspend fun add(job: PendingJob, y: DoubleArray, takenAt: Long, thumb: ByteArray?, persist: Boolean): Report {
        load()
        return lock.withLock {
            withContext(io) {
                val r = Report(CaptureStore.newId(), job, y, clock(), takenAt, stored = persist)
                if (persist) writeReport(r, thumb)
                _items.update { (listOf(r) + it.orEmpty()).sortedByDescending(Report::at) }
                r
            }
        }
    }

    /** The JPEG thumbnail stored with a report, or null. */
    suspend fun thumb(id: String): ByteArray? = withContext(io) {
        val name = "$id.thumb"
        if (!File(dir, name).isFile) null else runCatching { read(name) }.onFailure { Timber.w(it, "report thumb") }.getOrNull()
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

    private fun readAll(): List<Report> {
        val files = dir.listFiles { f -> f.name.endsWith(".rep") }.orEmpty()
        return files.mapNotNull { f ->
            val id = f.name.removeSuffix(".rep")
            try {
                parse(id, String(crypt.open(f.name, f.readBytes())))
            } catch (e: KeyLostException) {
                Timber.w("report $id unreadable: ${e.message}")
                deleteFiles(id)
                null
            } catch (e: Exception) {
                Timber.w(e, "report $id skipped")
                null
            }
        }.sortedByDescending(Report::at)
    }

    private fun writeReport(r: Report, thumb: ByteArray?) {
        if (thumb != null) write("${r.id}.thumb", thumb)
        val o = JsonObject(
            mapOf(
                "job" to JsonPrimitive(r.job.toJson()),
                "y" to JsonArray(r.y.map { JsonPrimitive(it) }),
                "at" to JsonPrimitive(r.at),
                "taken" to JsonPrimitive(r.takenAt),
            ),
        )
        write("${r.id}.rep", o.toString().toByteArray())
    }

    private fun parse(id: String, text: String): Report {
        val o = Json.parseToJsonElement(text).jsonObject
        return Report(
            id = id,
            job = PendingJob.parse(o.getValue("job").jsonPrimitive.content),
            y = o.getValue("y").jsonArray.map { it.jsonPrimitive.double }.toDoubleArray(),
            at = o.getValue("at").jsonPrimitive.long,
            takenAt = o.getValue("taken").jsonPrimitive.long,
        )
    }

    private fun write(name: String, plain: ByteArray) = BlobCrypt.writeAtomic(File(dir, name), crypt.seal(name, plain))

    private fun read(name: String): ByteArray = crypt.open(name, File(dir, name).readBytes())

    private fun deleteFiles(id: String) {
        listOf("rep", "thumb").forEach { File(dir, "$id.$it").delete() }
    }
}
