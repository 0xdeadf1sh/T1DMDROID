package com.t1dm.inference

import com.t1dm.core.common.NativeCore
import com.t1dm.core.model.ModelDescriptor
import com.t1dm.core.model.ModelMeta
import com.t1dm.core.model.ReferenceMetrics
import com.t1dm.core.model.UiText
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

data class ModelBundle(
    val id: String,
    val descriptor: ModelDescriptor,
    val pte: File,
    /** Null when the export shipped none, or it is missing. */
    val head: File? = null,
    val descriptorJson: String,
    /** Display only; never decode-critical. */
    val meta: ModelMeta,
)

/** A descriptor the crate would not decode: model files are present, so say which and why. */
data class RefusedDescriptor(val file: String, val reason: UiText)

/** Loads .pte + descriptor.json from getExternalFilesDir; descriptor is sole pre/post source. */
class ModelStore(
    private val modelsDir: File,
    private val native: NativeCore,
) {
    fun ensureDir(): File = modelsDir.apply { if (!exists()) mkdirs() }

    /** Artifact-less still bundles; unparseable is skipped, into [refusedDescriptors]. */
    fun discover(): List<ModelBundle> {
        refusedEngines.clear()
        refusedDescriptorList.clear()
        val dir = ensureDir()
        val descriptors = dir.listFiles { f ->
            f.isFile && (f.name == "descriptor.json" || f.name.endsWith(".descriptor.json"))
        }?.sortedBy { it.name } ?: emptyList()
        if (descriptors.isEmpty()) {
            Timber.tag(TAG).i("no descriptors in %s (import a model zip)", dir.absolutePath)
            return emptyList()
        }
        return descriptors.mapNotNull { bundleOf(it, dir) }
    }

    /** Engines the last discover refused, so the caller can say why, not that none is installed. */
    val refused: List<String> get() = refusedEngines.toList()

    /** Descriptors the last discover refused, read like [refused]: name one, not "none". */
    val refusedDescriptors: List<RefusedDescriptor> get() = refusedDescriptorList.toList()

    private val refusedEngines = mutableListOf<String>()

    private val refusedDescriptorList = mutableListOf<RefusedDescriptor>()

    private fun bundleOf(descriptorFile: File, dir: File): ModelBundle? {
        val json = runCatching { descriptorFile.readText() }.getOrElse {
            Timber.tag(TAG).w(it, "unreadable descriptor %s", descriptorFile.name)
            return refuse(descriptorFile, UiText.res(R.string.inference_descriptor_unreadable))
        }
        val obj = runCatching { JSONObject(json) }.getOrElse {
            Timber.tag(TAG).w(it, "descriptor %s is not valid JSON", descriptorFile.name)
            return refuse(descriptorFile, UiText.res(R.string.inference_descriptor_not_json))
        }
        if (ZooDescriptor.claims(obj)) return null
        val id = resolveId(descriptorFile, obj)
        // No projection step: a second transcription drops keys until a bad decode surfaces.
        val parsed = native.parseDescriptorOrRefusal(json)
        val desc = parsed.descriptor
        if (desc == null) {
            Timber.tag(TAG).w("descriptor %s refused: %s", descriptorFile.name, parsed.reason)
            return refuse(descriptorFile, firstClause(parsed.reason))
        }
        val artifact = obj.optString("artifact").ifBlank { "$id.xnnpack.pte" }
        // Pushed separately from the descriptor, may be absent; controller routes to StubBackend.
        val pte = File(dir, artifact)
        if (!pte.exists()) {
            Timber.tag(TAG).w("artifact %s for model %s absent; StubBackend will stand in", artifact, id)
        }
        // Absent, the model still forecasts from the graph's own head_raw; just takes no adapter.
        val head = desc.head?.let { File(dir, it.file) }?.takeIf { it.exists() }
        if (desc.head != null && head == null) {
            Timber.tag(TAG).w("head file %s for model %s absent; no adapter can attach", desc.head?.file, id)
        }
        val engine = obj.optString("engine", "executorch_xnnpack_fp32")
        if (!isXnnpack(engine)) {
            refusedEngines += engine
            Timber.tag(TAG).w(
                "descriptor %s declares engine %s; this build runs the XNNPACK CPU delegate only, " +
                    "and its runtime registers no other. Skipping rather than loading an artifact " +
                    "no delegate here can execute.",
                descriptorFile.name, engine,
            )
            return null
        }
        return ModelBundle(
            id = id,
            descriptor = desc,
            pte = pte,
            head = head,
            descriptorJson = json,
            meta = metaOf(id, obj, pte, desc),
        )
    }

    private fun refuse(descriptorFile: File, reason: UiText): ModelBundle? {
        refusedDescriptorList += RefusedDescriptor(descriptorFile.name, reason)
        return null
    }

    /** The crate states the fault first and explains after; the note has room for the fault. */
    private fun firstClause(reason: String?): UiText =
        reason?.substringBefore(';')?.substringBefore(" at line ")?.trim()?.ifBlank { null }?.let(UiText::raw)
            ?: UiText.res(R.string.inference_descriptor_refused)

    /** Sole source of truth, so discover and delete agree on which artifact an id names. */
    private fun resolveId(descriptorFile: File, obj: JSONObject): String =
        obj.optString("id").ifBlank { descriptorFile.name.removeSuffix(".descriptor.json").ifBlank { "model" } }

    /** All-or-nothing; the descriptor moves last so [discover] never sees it artifact-less. */
    fun importZip(input: InputStream): ModelImport {
        val dir = ensureDir()
        // A dot-dir: discover lists top-level files only, so a half-extracted zip is never seen.
        val staging = File(dir, ".import-${System.nanoTime()}").apply { mkdirs() }
        try {
            extract(input, staging)?.let { return importRefused(it) }
            val files = staging.listFiles()?.filter { it.isFile }.orEmpty()
            val descriptors = files.filter { it.name == "descriptor.json" || it.name.endsWith(".descriptor.json") }
            val descriptorFile = descriptors.singleOrNull()
                ?: return importRefused(UiText.plural(R.plurals.inference_import_descriptor_count, descriptors.size))
            val json = descriptorFile.readText()
            val obj = runCatching { JSONObject(json) }
                .getOrElse { return importRefused(UiText.res(R.string.inference_import_descriptor_not_json)) }
            val id: String
            val artifact: String
            val headName: String?
            if (ZooDescriptor.claims(obj)) {
                val zoo = runCatching { ZooDescriptor.parse(obj) }
                    .getOrElse { return importRefused(rawOr(it.message, R.string.inference_import_zoo_refused)) }
                id = zoo.id
                artifact = zoo.artifact
                headName = null
            } else {
                val parsed = native.parseDescriptorOrRefusal(json)
                val desc = parsed.descriptor ?: return importRefused(firstClause(parsed.reason))
                val engine = obj.optString("engine", "executorch_xnnpack_fp32")
                if (!isXnnpack(engine)) return importRefused(UiText.res(R.string.inference_import_engine, engine))
                id = resolveId(descriptorFile, obj)
                artifact = obj.optString("artifact").ifBlank { "$id.xnnpack.pte" }
                headName = desc.head?.file
            }
            if (!File(staging, artifact).isFile) return importRefused(UiText.res(R.string.inference_import_missing, artifact))
            if (headName != null && !File(staging, headName).isFile) {
                return importRefused(UiText.res(R.string.inference_import_missing, headName))
            }
            if (id in installedIds()) return importRefused(UiText.res(R.string.inference_import_installed, id))
            val wanted = listOfNotNull(artifact, headName, descriptorFile.name)
            wanted.firstOrNull { File(dir, it).exists() }
                ?.let { return importRefused(UiText.res(R.string.inference_import_present, it)) }
            for (name in wanted) {
                if (!File(staging, name).renameTo(File(dir, name))) {
                    wanted.forEach { File(dir, it).delete() }
                    return importRefused(UiText.res(R.string.inference_import_move_failed, name))
                }
            }
            return ModelImport.Imported(id)
        } catch (e: IOException) {
            Timber.tag(TAG).w(e, "model import failed")
            return importRefused(rawOr(e.message, R.string.inference_import_unreadable))
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Null on success, else the refusal. Entries flatten to base names, so none escapes [into]. */
    private fun importRefused(why: UiText) = ModelImport.Refused(why)

    private fun rawOr(message: String?, fallback: Int): UiText = message?.let(UiText::raw) ?: UiText.res(fallback)

    private fun extract(input: InputStream, into: File): UiText? {
        var total = 0L
        var count = 0
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val name = entry.name.substringAfterLast('/').substringAfterLast('\\')
                if (name.isEmpty() || name.startsWith(".")) continue
                if (++count > MAX_ZIP_ENTRIES) return UiText.plural(R.plurals.inference_import_too_many, MAX_ZIP_ENTRIES)
                val out = File(into, name)
                if (out.exists()) return UiText.res(R.string.inference_import_twice, name)
                out.outputStream().use { sink ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_ZIP_BYTES) {
                            return UiText.res(R.string.inference_import_too_big, (MAX_ZIP_BYTES shr 20).toInt())
                        }
                        sink.write(buf, 0, n)
                    }
                }
            }
        }
        return if (count == 0) UiText.res(R.string.inference_import_empty) else null
    }

    /** Ids of every descriptor on disk, either kind, loadable or not. */
    private fun installedIds(): Set<String> =
        ensureDir().listFiles { f -> f.isFile && (f.name == "descriptor.json" || f.name.endsWith(".descriptor.json")) }
            .orEmpty()
            .mapNotNull { f -> runCatching { resolveId(f, JSONObject(f.readText())) }.getOrNull() }
            .toSet()

    /** Every pair sharing modelId, head file included. */
    fun delete(modelId: String): Boolean {
        val dir = ensureDir()
        val descriptors = dir.listFiles { f ->
            f.isFile && (f.name == "descriptor.json" || f.name.endsWith(".descriptor.json"))
        }.orEmpty()
        var removed = false
        for (descriptorFile in descriptors) {
            val parsed = runCatching { JSONObject(descriptorFile.readText()) }
            val obj = parsed.getOrNull()
            if (obj == null) {
                Timber.tag(TAG).w(parsed.exceptionOrNull(), "descriptor %s unreadable/invalid during delete; skipping", descriptorFile.name)
                continue
            }
            if (resolveId(descriptorFile, obj) != modelId) continue
            val artifact = obj.optString("artifact").ifBlank { "$modelId.xnnpack.pte" }
            if (File(dir, artifact).takeIf { it.exists() }?.delete() == true) removed = true
            // An orphaned head would be paired with whatever next takes the id.
            val headName = runCatching { obj.getJSONObject("head").optString("file") }.getOrNull()
            if (!headName.isNullOrBlank() && File(dir, headName).takeIf { it.exists() }?.delete() == true) {
                removed = true
            }
            if (descriptorFile.delete()) removed = true
        }
        return removed
    }

    /** Display only: outside the Rust pre/post contract, so every absent field degrades to null. */
    private fun metaOf(
        id: String,
        obj: JSONObject,
        pte: File,
        desc: ModelDescriptor,
    ): ModelMeta {
        val geo = obj.optJSONObject("geometry")
        val card = obj.optJSONObject("model_card")
        val ref = card?.optJSONObject("reference_metrics")
        return ModelMeta(
            modelId = id,
            paramCount = card?.optLongOrNull("param_count"),
            diskBytes = if (pte.exists()) pte.length() else null,
            dModel = geo?.optIntOrNull("D_MODEL"),
            nLayers = geo?.optIntOrNull("N_LAYERS"),
            nHeads = geo?.optIntOrNull("N_HEADS"),
            patchDim = geo?.optIntOrNull("PATCH_DIM"),
            minContextPatches = geo?.optIntOrNull("MIN_CONTEXT_PATCHES"),
            maxContextPatches = geo?.optIntOrNull("MAX_CONTEXT_PATCHES"),
            predictionHorizonHours = obj.optJSONObject("constants")?.optIntOrNull("PREDICTION_HORIZON_HOURS"),
            archVersion = obj.optStringOrNull("arch_version"),
            executorchVersion = obj.optStringOrNull("executorch_version"),
            valStep = card?.optIntOrNull("val_step"),
            reference = ref?.let {
                ReferenceMetrics(
                    horizonsMin = it.optJSONArray("horizons_min").toIntList(),
                    rmseMgdl = it.optJSONArray("rmse_mgdl").toDoubleNullList(),
                    mardPct = it.optJSONArray("mard_pct").toDoubleNullList(),
                    clarkeAPct = it.optJSONArray("clarke_a_pct").toDoubleNullList(),
                    coverage90 = it.optJSONArray("coverage90").toDoubleNullList(),
                    clarkeAbPct = it.optDoubleOrNull("clarke_ab_pct"),
                    todMaeH = it.optDoubleOrNull("tod_mae_h"),
                    todMaeHiconfH = it.optDoubleOrNull("tod_mae_hiconf_h"),
                )
            },
            bgClampMinMgdl = desc.kovatchev.bgClampMin,
        )
    }

    /** The one engine this build can execute; an unrecognised string is refused, never assumed. */
    private fun isXnnpack(engine: String): Boolean =
        engine.lowercase() in setOf("executorch_xnnpack_fp32", "executorch_xnnpack")

    private companion object {
        const val TAG = "ModelStore"
        const val MAX_ZIP_ENTRIES = 16
        const val MAX_ZIP_BYTES = 1L shl 30
    }
}

sealed interface ModelImport {
    data class Imported(val id: String) : ModelImport
    data class Refused(val reason: UiText) : ModelImport
}

private fun JSONObject.optLongOrNull(key: String): Long? = if (has(key) && !isNull(key)) optLong(key) else null
private fun JSONObject.optIntOrNull(key: String): Int? = if (has(key) && !isNull(key)) optInt(key) else null
private fun JSONObject.optDoubleOrNull(key: String): Double? =
    if (has(key) && !isNull(key)) optDouble(key).takeIf { it.isFinite() } else null
private fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) optString(key).ifBlank { null } else null

private fun JSONArray?.toIntList(): List<Int> =
    if (this == null) emptyList() else (0 until length()).map { optInt(it) }

private fun JSONArray?.toDoubleNullList(): List<Double?> =
    if (this == null) emptyList() else (0 until length()).map {
        if (isNull(it)) null else optDouble(it).takeIf { d -> d.isFinite() }
    }
