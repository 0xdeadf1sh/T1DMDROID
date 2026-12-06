package com.t1dm.inference.meal

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.SystemClock
import com.t1dm.core.model.DishGuess
import com.t1dm.core.model.MealModelInfo
import com.t1dm.core.model.MealModelKind
import com.t1dm.core.model.MealPhotoRefusal
import com.t1dm.core.model.MealPhotoResult
import com.t1dm.core.model.UiText
import com.t1dm.inference.ModelImport
import com.t1dm.inference.R
import com.t1dm.inference.extractFlatZip
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.pytorch.executorch.EValue
import org.pytorch.executorch.Module
import org.pytorch.executorch.Tensor
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

data class DishLabel(val name: String, val carbsPer100g: Double, val gi: Double?, val servingG: Double)

class MealDescriptor(
    val id: String,
    val kind: MealModelKind,
    val artifact: String,
    val size: Int,
    val resize: Int,
    val mean: FloatArray,
    val std: FloatArray,
    val labels: List<DishLabel>,
    val maxG: Double,
    val paramCount: Long?,
    val metric: String?,
    val license: String?,
) {
    companion object {
        const val SUFFIX = ".meal.json"

        /** Throws [IllegalArgumentException] naming the first bad field. */
        fun parse(o: JSONObject): MealDescriptor {
            require(o.optInt("format") == 1) { "format must be 1" }
            val id = o.optString("id").also { require(ID.matches(it)) { "bad id" } }
            val kind = when (o.optString("kind")) {
                "dish" -> MealModelKind.DISH
                "carbs" -> MealModelKind.CARBS
                else -> throw IllegalArgumentException("kind must be dish or carbs")
            }
            val artifact = o.optString("artifact")
            require(artifact.endsWith(".pte") && '/' !in artifact) { "bad artifact" }
            val input = o.getJSONObject("input")
            val size = input.getInt("size").also { require(it in 64..640) { "bad input size" } }
            val resize = input.optInt("resize", size).also { require(it in size..1024) { "bad resize" } }
            fun triple(k: String) = input.getJSONArray(k).let { a ->
                require(a.length() == 3) { "$k needs 3 values" }
                FloatArray(3) { a.getDouble(it).toFloat() }
            }
            val mean = triple("mean")
            val std = triple("std").also { s -> require(s.all { it > 0f }) { "std must be > 0" } }
            val labels = if (kind == MealModelKind.DISH) {
                val a = o.getJSONArray("labels")
                require(a.length() >= 2) { "labels missing" }
                List(a.length()) { i ->
                    val l = a.getJSONObject(i)
                    val gi = if (l.isNull("gi")) null else l.getDouble("gi")
                    DishLabel(
                        name = l.getString("name"),
                        carbsPer100g = l.getDouble("carbs_per_100g").also { require(it in 0.0..100.0) { "label $i carbs" } },
                        gi = gi?.also { require(it in 0.0..100.0) { "label $i gi" } },
                        servingG = l.getDouble("serving_g").also { require(it > 0.0 && it <= 2000.0) { "label $i serving" } },
                    )
                }
            } else emptyList()
            val maxG = o.optJSONObject("output")?.optDouble("max_g", 300.0) ?: 300.0
            require(maxG > 0.0 && maxG <= 1000.0) { "bad max_g" }
            return MealDescriptor(
                id, kind, artifact, size, resize, mean, std, labels, maxG,
                paramCount = if (o.has("params")) o.optLong("params") else null,
                metric = o.optString("metric").ifBlank { null },
                license = o.optString("license").ifBlank { null },
            )
        }

        private val ID = Regex("[A-Za-z0-9._-]{1,64}")
    }
}

/** Photo models in their own dir, apart from forecast models; one selection per kind. */
class MealVision(private val dir: File, private val io: CoroutineDispatcher) {
    private val _models = MutableStateFlow<List<MealModelInfo>>(emptyList())
    val models: StateFlow<List<MealModelInfo>> = _models

    private val lock = Mutex()
    private var installed: List<MealDescriptor> = emptyList()
    private val loaded = HashMap<String, Module>()

    suspend fun refresh() = withContext(io) { lock.withLock { rescanLocked() } }

    suspend fun select(id: String) = withContext(io) {
        lock.withLock {
            val d = installed.firstOrNull { it.id == id } ?: return@withLock
            writeSelection(readSelection() + (d.kind to id))
            rescanLocked()
        }
    }

    suspend fun delete(id: String) = withContext(io) {
        lock.withLock {
            releaseLocked()
            for (f in descriptorFiles()) {
                val o = runCatching { JSONObject(f.readText()) }.getOrNull() ?: continue
                if (o.optString("id") != id) continue
                o.optString("artifact").takeIf { it.isNotBlank() && '/' !in it }?.let { File(dir, it).delete() }
                f.delete()
            }
            rescanLocked()
        }
    }

    suspend fun import(input: InputStream): ModelImport = withContext(io) {
        lock.withLock {
            dir.mkdirs()
            val staging = File(dir, ".import-${System.nanoTime()}").apply { mkdirs() }
            try {
                extractFlatZip(input, staging)?.let { return@withLock ModelImport.Refused(it) }
                val descs = staging.listFiles { f -> f.isFile && f.name.endsWith(MealDescriptor.SUFFIX) }.orEmpty()
                val descFile = descs.singleOrNull()
                    ?: return@withLock ModelImport.Refused(UiText.plural(R.plurals.inference_import_descriptor_count, descs.size))
                val d = runCatching { MealDescriptor.parse(JSONObject(descFile.readText())) }
                    .getOrElse { return@withLock ModelImport.Refused(UiText.raw(it.message ?: "bad descriptor")) }
                if (!File(staging, d.artifact).isFile) {
                    return@withLock ModelImport.Refused(UiText.res(R.string.inference_import_missing, d.artifact))
                }
                if (installed.any { it.id == d.id }) {
                    return@withLock ModelImport.Refused(UiText.res(R.string.inference_import_installed, d.id))
                }
                val wanted = listOf(d.artifact, descFile.name)
                wanted.firstOrNull { File(dir, it).exists() }
                    ?.let { return@withLock ModelImport.Refused(UiText.res(R.string.inference_import_present, it)) }
                for (name in wanted) {
                    if (!File(staging, name).renameTo(File(dir, name))) {
                        wanted.forEach { File(dir, it).delete() }
                        return@withLock ModelImport.Refused(UiText.res(R.string.inference_import_move_failed, name))
                    }
                }
                rescanLocked()
                ModelImport.Imported(d.id)
            } catch (e: IOException) {
                Timber.tag(TAG).w(e, "meal model import failed")
                ModelImport.Refused(UiText.res(R.string.inference_import_unreadable))
            } finally {
                staging.deleteRecursively()
            }
        }
    }

    /** Frees the loaded programs; the next [analyze] reloads them. */
    suspend fun release() = withContext(io) { lock.withLock { releaseLocked() } }

    suspend fun analyze(resolver: ContentResolver, uri: Uri): MealPhotoResult = withContext(io) {
        lock.withLock {
            val sel = readSelection()
            val dish = installed.firstOrNull { it.kind == MealModelKind.DISH && it.id == sel[MealModelKind.DISH] }
            val carbs = installed.firstOrNull { it.kind == MealModelKind.CARBS && it.id == sel[MealModelKind.CARBS] }
            if (dish == null && carbs == null) return@withLock MealPhotoResult.Refused(MealPhotoRefusal.NO_MODEL)
            val side = max(dish?.resize ?: 0, carbs?.resize ?: 0)
            val bmp = runCatching { decode(resolver, uri, side) }.getOrElse {
                Timber.tag(TAG).w(it, "photo decode failed")
                return@withLock MealPhotoResult.Refused(MealPhotoRefusal.UNREADABLE)
            }
            try {
                val t0 = SystemClock.elapsedRealtime()
                val guesses = dish?.let { classify(it, bmp) }.orEmpty()
                val grams = carbs?.let { regress(it, bmp) }
                MealPhotoResult.Done(guesses, grams, SystemClock.elapsedRealtime() - t0)
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "meal photo inference failed")
                releaseLocked()
                MealPhotoResult.Refused(MealPhotoRefusal.FAILED)
            } finally {
                bmp.recycle()
            }
        }
    }

    private fun classify(d: MealDescriptor, bmp: Bitmap): List<DishGuess> {
        val logits = forward(d, bmp)
        require(logits.size == d.labels.size) { "${d.id}: ${logits.size} logits for ${d.labels.size} labels" }
        val m = logits.max()
        var sum = 0.0
        val p = DoubleArray(logits.size) { exp((logits[it] - m).toDouble()).also { e -> sum += e } }
        return p.indices.sortedByDescending { p[it] }.take(TOP_K).map { i ->
            val l = d.labels[i]
            DishGuess(l.name, (p[i] / sum).toFloat(), l.carbsPer100g, l.gi, l.servingG)
        }
    }

    private fun regress(d: MealDescriptor, bmp: Bitmap): Double? {
        val g = forward(d, bmp).firstOrNull()?.toDouble() ?: return null
        return g.takeIf { it.isFinite() && it >= 0.0 && it <= d.maxG }
    }

    private fun forward(d: MealDescriptor, bmp: Bitmap): FloatArray {
        val module = loaded.getOrPut(d.id) {
            Module.load(File(dir, d.artifact).absolutePath, Module.LOAD_MODE_MMAP)
        }
        val input = Tensor.fromBlob(pixels(bmp, d), longArrayOf(1, 3, d.size.toLong(), d.size.toLong()))
        val out = module.forward(EValue.from(input))
        require(out.isNotEmpty() && out[0].isTensor) { "${d.id} returned no tensor" }
        return out[0].toTensor().dataAsFloatArray
    }

    private fun rescanLocked() {
        installed = descriptorFiles().mapNotNull { f ->
            runCatching { MealDescriptor.parse(JSONObject(f.readText())) }
                .onFailure { Timber.tag(TAG).w("refused %s: %s", f.name, it.message) }
                .getOrNull()
                ?.takeIf { File(dir, it.artifact).isFile }
        }.distinctBy { it.id }.sortedBy { it.id }
        val sel = readSelection().toMutableMap()
        for (k in MealModelKind.entries) {
            if (installed.none { it.kind == k && it.id == sel[k] }) {
                installed.firstOrNull { it.kind == k }?.let { sel[k] = it.id } ?: sel.remove(k)
            }
        }
        if (sel != readSelection()) writeSelection(sel)
        loaded.keys.filter { id -> installed.none { it.id == id && sel[it.kind] == id } }.forEach {
            runCatching { loaded.remove(it)?.destroy() }
        }
        _models.value = installed.map { d ->
            MealModelInfo(
                id = d.id,
                kind = d.kind,
                selected = sel[d.kind] == d.id,
                diskBytes = File(dir, d.artifact).length(),
                paramCount = d.paramCount,
                metric = d.metric,
                license = d.license,
                classes = d.labels.size,
            )
        }
    }

    private fun releaseLocked() {
        loaded.values.forEach { runCatching { it.destroy() } }
        loaded.clear()
    }

    private fun descriptorFiles(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(MealDescriptor.SUFFIX) }.orEmpty().sortedBy { it.name }

    private fun readSelection(): Map<MealModelKind, String> {
        val f = File(dir, SELECTION)
        if (!f.isFile) return emptyMap()
        return f.readLines().mapNotNull { line ->
            val k = line.substringBefore('=', "")
            val kind = MealModelKind.entries.firstOrNull { it.name == k } ?: return@mapNotNull null
            kind to line.substringAfter('=')
        }.toMap()
    }

    private fun writeSelection(sel: Map<MealModelKind, String>) {
        dir.mkdirs()
        File(dir, SELECTION).writeText(sel.entries.joinToString("\n") { "${it.key.name}=${it.value}" })
    }

    private companion object {
        const val TAG = "MealVision"
        const val SELECTION = "selected.txt"
        const val TOP_K = 3
    }
}

/** Short side scaled to [shortSide] at decode; EXIF rotation is applied by ImageDecoder. */
private fun decode(resolver: ContentResolver, uri: Uri, shortSide: Int): Bitmap {
    val src = ImageDecoder.createSource(resolver, uri)
    val bmp = ImageDecoder.decodeBitmap(src) { dec, info, _ ->
        dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val w = info.size.width
        val h = info.size.height
        val s = shortSide.toFloat() / minOf(w, h)
        if (s < 1f) dec.setTargetSize(max(1, (w * s).roundToInt()), max(1, (h * s).roundToInt()))
    }
    if (bmp.config == Bitmap.Config.ARGB_8888) return bmp
    return bmp.copy(Bitmap.Config.ARGB_8888, false).also { bmp.recycle() }
}

/** Resize-then-centre-crop, as the exporter's eval transform; CHW float, normalised. */
private fun pixels(src: Bitmap, d: MealDescriptor): FloatArray {
    val s = d.resize.toFloat() / minOf(src.width, src.height)
    val w = max(d.size, (src.width * s).roundToInt())
    val h = max(d.size, (src.height * s).roundToInt())
    val scaled = if (w == src.width && h == src.height) src else Bitmap.createScaledBitmap(src, w, h, true)
    val n = d.size
    val px = IntArray(n * n)
    scaled.getPixels(px, 0, n, (w - n) / 2, (h - n) / 2, n, n)
    if (scaled !== src) scaled.recycle()
    val out = FloatArray(3 * n * n)
    val plane = n * n
    val s0 = 1f / (255f * d.std[0]); val s1 = 1f / (255f * d.std[1]); val s2 = 1f / (255f * d.std[2])
    val o0 = d.mean[0] / d.std[0]; val o1 = d.mean[1] / d.std[1]; val o2 = d.mean[2] / d.std[2]
    for (i in 0 until plane) {
        val c = px[i]
        out[i] = ((c shr 16) and 0xFF) * s0 - o0
        out[plane + i] = ((c shr 8) and 0xFF) * s1 - o1
        out[2 * plane + i] = (c and 0xFF) * s2 - o2
    }
    return out
}
