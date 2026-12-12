package com.polyphemus.analyze.specialist

import com.polyphemus.analyze.face.FaceCovariates
import com.polyphemus.analyze.face.FaceDecode
import com.polyphemus.analyze.face.MetaException
import com.polyphemus.analyze.face.Sex
import com.polyphemus.analyze.face.metaId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.sqrt

/** Per-model facts of contract_specialists.md §2 and §5 that the metadata does not restate. */
enum class SpecialistModel(val id: String, val modalities: List<String>, val modalitySlot: Int?) {
    FUNDUS("fundus", listOf("all"), null),
    EYE("eye", listOf("external", "slit_lamp"), 126),
    SKIN("skin", listOf("dermoscopic", "clinical", "tbp"), 115),
    TONGUE("tongue", listOf("all"), null),
    ;

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }
    }
}

/** [calibration]: per token, (a, b) per output or [T] if categorical; none for regression. */
data class SpecialistTask(
    val name: String,
    val start: Int,
    val end: Int,
    val kind: String,
    val classes: List<String>,
    val mean: Double,
    val sd: Double,
    val calibration: Map<String, List<DoubleArray>>,
) {
    val width: Int get() = end - start
}

/** A specialist `heads_packed.json` as `specialists/train/heads.py` writes it; gaps fail. */
data class SpecialistMeta(
    val d: Int,
    val o: Int,
    val k: Int,
    val dCov: Int,
    val res: Int,
    val tta: Boolean,
    val embedderSha16: String,
    val projSha16: String,
    val tasks: List<SpecialistTask>,
    val masks: Map<String, List<String>>,
    /** `tta.rotatable_modalities`: tokens whose §4 views include the vertical flips. */
    val rotatable: Set<String>,
    val views: String,
    /** `inputs`: [start, end) ranges and orders as the metadata restates §5. */
    val embedding: IntRange,
    val modalityRange: IntRange,
    val modalityOrder: List<String>,
    val metadataRange: IntRange,
    val metadataOrder: List<String>,
) {
    companion object {
        val KINDS = setOf("binary", "ordinal", "categorical", "regression")

        fun parse(text: String): SpecialistMeta = try {
            from(Json.parseToJsonElement(text).jsonObject)
        } catch (e: MetaException) {
            throw e
        } catch (e: Exception) {
            throw MetaException("specialist heads_packed.json: ${e.message}")
        }

        private fun from(o: JsonObject): SpecialistMeta {
            fun int(k: String) = (o[k] as? JsonPrimitive)?.intOrNull ?: throw MetaException("$k missing")
            val params = ((o["calibration"] as? JsonObject)?.get("params") as? JsonObject)
                ?: throw MetaException("calibration.params missing")
            val outputs = o["outputs"] as? JsonObject ?: throw MetaException("outputs missing")
            val tasks = outputs.map { (key, v) ->
                val name = metaId(key, "outputs")
                task(name, v as? JsonObject ?: throw MetaException("$name: not an object"), params)
            }
            val maskObj = o["output_masks"] as? JsonObject ?: throw MetaException("output_masks missing")
            val masks = maskObj.entries.associate { (key, v) ->
                val tok = metaId(key, "output_masks")
                tok to strings(v, "output_masks.$tok")
            }
            val ttaObj = o["tta"] as? JsonObject ?: throw MetaException("tta missing")
            val tta = (ttaObj["use"] as? JsonPrimitive)?.booleanOrNull ?: throw MetaException("tta.use missing")
            val rotatable = strings(ttaObj["rotatable_modalities"], "tta.rotatable_modalities").toSet()
            val inputs = o["inputs"] as? JsonObject ?: throw MetaException("inputs missing")
            val modality = inputs["modality_one_hot"] as? JsonObject ?: throw MetaException("inputs.modality_one_hot missing")
            val metadata = inputs["metadata"] as? JsonObject ?: throw MetaException("inputs.metadata missing")
            val meta = SpecialistMeta(
                d = int("D"),
                o = int("O"),
                k = int("d_embed"),
                dCov = int("d_cov"),
                res = int("res"),
                tta = tta,
                embedderSha16 = o.str("embedder_pte_sha256_16")?.lowercase() ?: throw MetaException("embedder hash missing"),
                projSha16 = ((o["projection"] as? JsonObject)?.str("sha256_16"))?.lowercase()
                    ?: throw MetaException("projection hash missing"),
                tasks = tasks,
                masks = masks,
                rotatable = rotatable,
                views = ttaObj.str("views") ?: throw MetaException("tta.views missing"),
                embedding = range(inputs["embedding"], "inputs.embedding"),
                modalityRange = range(modality["range"], "inputs.modality_one_hot.range"),
                modalityOrder = strings(modality["order"], "inputs.modality_one_hot.order"),
                metadataRange = range(metadata["range"], "inputs.metadata.range"),
                metadataOrder = strings(metadata["order"], "inputs.metadata.order"),
            )
            if (meta.k + meta.dCov != meta.d) throw MetaException("d_embed + d_cov != D")
            if (meta.tasks.any { it.start < 0 || it.end > meta.o || it.end <= it.start }) {
                throw MetaException("task slice outside O")
            }
            val unknown = masks.values.flatten().toSet() - meta.tasks.map { it.name }.toSet()
            if (unknown.isNotEmpty()) throw MetaException("output_masks name unknown tasks $unknown")
            return meta
        }

        private fun task(name: String, e: JsonObject, params: JsonObject): SpecialistTask {
            val slice = (e["slice"] as? JsonArray)?.map { (it as? JsonPrimitive)?.intOrNull }
            if (slice == null || slice.size != 2 || slice.any { it == null }) throw MetaException("$name: no slice")
            val start = slice[0]!!
            val end = slice[1]!!
            val kind = e.str("kind") ?: throw MetaException("$name: no kind")
            if (kind !in KINDS) throw MetaException("$name: unknown kind")
            val width = end - start
            val classes = if (kind == "categorical") {
                val c = (e["classes"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull }
                if (c == null || c.any { it == null } || c.size != width) throw MetaException("$name: classes missing")
                c.map { metaId(it!!, "$name.classes") }
            } else {
                emptyList()
            }
            var mean = 0.0
            var sd = 1.0
            if (kind == "regression") {
                mean = (e["mean"] as? JsonPrimitive)?.doubleOrNull ?: throw MetaException("$name: mean missing")
                sd = (e["sd"] as? JsonPrimitive)?.doubleOrNull ?: throw MetaException("$name: sd missing")
            }
            val cal = if (kind == "regression") emptyMap() else calibration(name, kind, width, params[name])
            return SpecialistTask(name, start, end, kind, classes, mean, sd, cal)
        }

        private fun calibration(name: String, kind: String, width: Int, e: JsonElement?): Map<String, List<DoubleArray>> {
            val byToken = e as? JsonObject ?: throw MetaException("$name: calibration missing")
            if (byToken.isEmpty()) throw MetaException("$name: calibration empty")
            return byToken.entries.associate { (key, v) ->
                val tok = metaId(key, "calibration.params.$name")
                tok to calRows(name, tok, kind, width, v)
            }
        }

        private fun calRows(name: String, tok: String, kind: String, width: Int, v: JsonElement): List<DoubleArray> {
            val rows = (v as? JsonArray) ?: throw MetaException("$name.$tok: calibration is not a list")
            if (kind == "categorical") {
                val t = (rows.singleOrNull() as? JsonPrimitive)?.doubleOrNull
                if (t == null || !(t > 0)) throw MetaException("$name.$tok: want [T]")
                return listOf(doubleArrayOf(t))
            }
            if (rows.size != width) throw MetaException("$name.$tok: want $width pairs")
            return rows.map { r ->
                val ab = (r as? JsonArray)?.map { (it as? JsonPrimitive)?.doubleOrNull }
                if (ab == null || ab.size != 2 || ab.any { it == null }) throw MetaException("$name.$tok: want [a, b]")
                doubleArrayOf(ab[0]!!, ab[1]!!)
            }
        }

        private fun strings(e: JsonElement?, what: String): List<String> =
            (e as? JsonArray ?: throw MetaException("$what missing")).map {
                val s = (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: throw MetaException("$what: bad entry")
                metaId(s, what)
            }

        private fun range(e: JsonElement?, what: String): IntRange {
            val r = (e as? JsonArray)?.map { (it as? JsonPrimitive)?.intOrNull }
            if (r == null || r.size != 2 || r.any { it == null }) throw MetaException("$what missing")
            return r[0]!! until r[1]!!
        }

        private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    }
}

/** `proj.bin`: mean (256 float64) then V (256 x k float64, row-major), little-endian. */
class Projection(val mean: DoubleArray, val v: DoubleArray, val k: Int) {
    fun apply(z: FloatArray): DoubleArray {
        require(z.size == mean.size)
        val e = DoubleArray(k)
        for (i in mean.indices) {
            val c = z[i] - mean[i]
            val row = i * k
            for (j in 0 until k) e[j] += c * v[row + j]
        }
        return e
    }

    companion object {
        const val DIM = 256

        fun parse(bytes: ByteArray): Projection {
            val n = bytes.size / 8
            require(bytes.size % 8 == 0 && n > DIM && (n - DIM) % DIM == 0) {
                "proj.bin size ${bytes.size} is not 8 x 256 x (1 + k)"
            }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asDoubleBuffer()
            val all = DoubleArray(n).also { buf.get(it) }
            return Projection(all.copyOfRange(0, DIM), all.copyOfRange(DIM, n), (n - DIM) / DIM)
        }
    }
}

/** Optional skin metadata of §5. */
data class SkinMeta(val age: Double? = null, val sex: Sex? = null, val site: String? = null) {
    companion object {
        val SITES = listOf("acral", "genital_oral", "head_neck", "upper", "lower", "trunk")
        val FIELDS = listOf("age_z", "age_known", "sex_m", "sex_f") + SITES.map { "site_$it" }
    }
}

/** Ordinal values are keyed by level k (P(level >= k)); [calibrated] false = raw head output. */
data class TaskResult(
    val task: String,
    val kind: String,
    val values: List<Pair<String, Double>>,
    val expected: Double?,
    val calibrated: Boolean,
)

object SpecialistMath {
    /** Mean of the view embeddings, rescaled to unit L2 norm (§4). */
    fun aggregate(views: List<FloatArray>): FloatArray {
        val n = views.first().size
        val z = FloatArray(n)
        for (v in views) for (i in 0 until n) z[i] += v[i] / views.size
        val norm = sqrt(z.sumOf { (it * it).toDouble() }).toFloat()
        require(norm > 0f) { "zero embedding" }
        for (i in 0 until n) z[i] /= norm
        return z
    }

    /** contract_specialists §4: the modalities whose views include the vertical flips. */
    val ROTATABLE = setOf("dermoscopic", "clinical", "overview", "tbp")

    /** contract_specialists §4 views, as `tta.views` names them. */
    const val VIEWS = "id,hflip,+rotatable:vflip,rot180;mean;l2"

    /** Throws unless `inputs` is the §5 layout [input] writes and `tta` the §4 views. */
    fun checkLayout(model: SpecialistModel, meta: SpecialistMeta) {
        fun need(ok: Boolean, what: String) {
            if (!ok) throw MetaException("$what disagrees with the ${model.id} layout")
        }
        fun same(r: IntRange, start: Int, end: Int) = r.first == start && r.last == end - 1
        val tokens = if (model.modalitySlot != null) model.modalities else emptyList()
        val fields = if (model == SpecialistModel.SKIN) SkinMeta.FIELDS else emptyList()
        val m0 = model.modalitySlot ?: meta.k
        val d0 = m0 + tokens.size
        need(same(meta.embedding, 0, meta.k) && m0 == meta.k, "inputs.embedding")
        need(meta.modalityOrder == tokens && same(meta.modalityRange, m0, d0), "inputs.modality_one_hot")
        need(meta.metadataOrder == fields && same(meta.metadataRange, d0, d0 + fields.size), "inputs.metadata")
        need(d0 + fields.size == meta.d, "inputs.rest")
        need(meta.rotatable == model.modalities.filter { it in ROTATABLE }.toSet(), "tta.rotatable_modalities")
        need(meta.views == VIEWS, "tta.views")
    }

    fun input(model: SpecialistModel, meta: SpecialistMeta, e: DoubleArray, modality: String, skin: SkinMeta?): DoubleArray {
        require(e.size == meta.k) { "projection gave ${e.size} values, want ${meta.k}" }
        val x = DoubleArray(meta.d)
        e.copyInto(x)
        val slot = model.modalitySlot
        if (slot != null) {
            val m = model.modalities.indexOf(modality)
            require(m >= 0) { "modality $modality not in ${model.modalities}" }
            x[slot + m] = 1.0
        }
        if (model == SpecialistModel.SKIN) {
            val s = skin ?: SkinMeta()
            require(s.age == null || s.age in FaceCovariates.AGE_RANGE) { "age ${s.age} outside ${FaceCovariates.AGE_RANGE}" }
            val base = slot!! + model.modalities.size
            s.age?.let { x[base] = ((it - 55.0) / 16.0).coerceIn(-3.0, 3.0); x[base + 1] = 1.0 }
            if (s.sex == Sex.MALE) x[base + 2] = 1.0
            if (s.sex == Sex.FEMALE) x[base + 3] = 1.0
            s.site?.let { site -> SkinMeta.SITES.indexOf(site).takeIf { it >= 0 }?.let { x[base + 4 + it] = 1.0 } }
        }
        return x
    }

    /** Tasks [token]'s mask shows, with their parameters for [token] or `all`; throws on a gap. */
    fun shown(meta: SpecialistMeta, token: String): List<Pair<SpecialistTask, List<DoubleArray>>> {
        val names = meta.masks[token] ?: throw MetaException("output_masks has no $token")
        return meta.tasks.filter { it.name in names }.map { t ->
            val cal = if (t.kind == "regression") {
                emptyList()
            } else {
                t.calibration[token] ?: t.calibration["all"] ?: throw MetaException("${t.name}: no calibration for $token")
            }
            t to cal
        }
    }

    /** §8 steps 1-4 for the tasks [token]'s mask shows. */
    fun decode(meta: SpecialistMeta, y: DoubleArray, token: String): List<TaskResult> = shown(meta, token).map { (t, cal) ->
        val logits = (t.start until t.end).map { y[it] }
        when (t.kind) {
            "categorical" -> {
                val temp = cal[0][0]
                TaskResult(t.name, t.kind, t.classes.zip(FaceDecode.softmax(logits.map { it / temp })), null, temp != 1.0)
            }
            "regression" -> TaskResult(t.name, t.kind, listOf(t.name to logits[0] * t.sd + t.mean), null, false)
            else -> {
                val p = logits.mapIndexed { i, l -> FaceDecode.sigmoid(cal[i][0] * l + cal[i][1]) }.toMutableList()
                val ordinal = t.kind == "ordinal"
                if (ordinal) for (i in 1 until p.size) p[i] = min(p[i], p[i - 1])
                TaskResult(
                    t.name,
                    t.kind,
                    p.mapIndexed { i, v -> (if (ordinal) "${i + 1}" else t.name) to v },
                    if (ordinal) p.sum() else null,
                    cal.any { it[0] != 1.0 || it[1] != 0.0 },
                )
            }
        }
    }
}
