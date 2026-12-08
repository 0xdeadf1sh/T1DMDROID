package com.t1dm.analyze.specialist

import com.t1dm.analyze.face.FaceDecode
import com.t1dm.analyze.face.MetaException
import com.t1dm.analyze.face.Sex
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

data class SpecialistTask(
    val name: String,
    val start: Int,
    val end: Int,
    val kind: String,
    val classes: List<String>,
    val mean: Double,
    val sd: Double,
)

/** A specialist `heads_packed.json`; key names inferred from §2 and §8 prose (unverified). */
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
    val calibration: JsonObject,
    val masks: Map<String, List<String>>,
) {
    companion object {
        fun parse(text: String): SpecialistMeta = try {
            from(Json.parseToJsonElement(text).jsonObject)
        } catch (e: MetaException) {
            throw e
        } catch (e: Exception) {
            throw MetaException("specialist heads_packed.json: ${e.message}")
        }

        private fun from(o: JsonObject): SpecialistMeta {
            fun int(k: String) = (o[k] as? JsonPrimitive)?.intOrNull ?: throw MetaException("$k missing")
            val tasks = when (val t = o["outputs"]) {
                is JsonObject -> t.map { (name, v) -> task(name, v.jsonObject) }
                is JsonArray -> t.map { v ->
                    val e = v.jsonObject
                    task(e.str("name") ?: e.str("task") ?: throw MetaException("output without a name"), e)
                }
                else -> throw MetaException("outputs missing")
            }
            val masks = (o["output_masks"] as? JsonObject)?.mapValues { (_, v) ->
                (v as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            }.orEmpty()
            val meta = SpecialistMeta(
                d = int("D"),
                o = int("O"),
                k = int("d_embed"),
                dCov = int("d_cov"),
                res = int("res"),
                tta = ((o["tta"] as? JsonObject)?.get("use") as? JsonPrimitive)?.booleanOrNull ?: false,
                embedderSha16 = o.str("embedder_pte_sha256_16")?.lowercase() ?: throw MetaException("embedder hash missing"),
                projSha16 = ((o["projection"] as? JsonObject)?.str("sha256_16"))?.lowercase()
                    ?: throw MetaException("projection hash missing"),
                tasks = tasks,
                calibration = ((o["calibration"] as? JsonObject)?.get("params") as? JsonObject) ?: JsonObject(emptyMap()),
                masks = masks,
            )
            if (meta.k + meta.dCov != meta.d) throw MetaException("d_embed + d_cov != D")
            if (meta.tasks.any { it.start < 0 || it.end > meta.o || it.end <= it.start }) {
                throw MetaException("task slice outside O")
            }
            return meta
        }

        private fun task(name: String, e: JsonObject): SpecialistTask {
            val slice = (e["slice"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
            val start = slice?.getOrNull(0) ?: (e["start"] as? JsonPrimitive)?.intOrNull
                ?: throw MetaException("$name: no slice")
            val end = slice?.getOrNull(1) ?: (e["end"] as? JsonPrimitive)?.intOrNull
                ?: throw MetaException("$name: no slice")
            return SpecialistTask(
                name = name,
                start = start,
                end = end,
                kind = e.str("kind") ?: throw MetaException("$name: no kind"),
                classes = (e["classes"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                mean = (e["mean"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
                sd = (e["sd"] as? JsonPrimitive)?.doubleOrNull ?: 1.0,
            )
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
    }
}

data class TaskResult(val task: String, val kind: String, val values: List<Pair<String, Double>>, val expected: Double?)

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
            val base = slot!! + model.modalities.size
            s.age?.let { x[base] = ((it - 55.0) / 16.0).coerceIn(-3.0, 3.0); x[base + 1] = 1.0 }
            if (s.sex == Sex.MALE) x[base + 2] = 1.0
            if (s.sex == Sex.FEMALE) x[base + 3] = 1.0
            s.site?.let { site -> SkinMeta.SITES.indexOf(site).takeIf { it >= 0 }?.let { x[base + 4 + it] = 1.0 } }
        }
        return x
    }

    /** §8 steps 1-4 for the tasks [token]'s mask shows; calibration: token, `all`, identity. */
    fun decode(meta: SpecialistMeta, y: DoubleArray, token: String): List<TaskResult> {
        val shown = meta.masks[token] ?: meta.masks["all"] ?: meta.tasks.map { it.name }
        return meta.tasks.filter { it.name in shown }.map { t ->
            val logits = (t.start until t.end).map { y[it] }
            val cal = calParams(meta.calibration, t.name, token)
            when (t.kind) {
                "categorical" -> {
                    val temp = cal.firstOrNull()?.firstOrNull() ?: 1.0
                    val p = FaceDecode.softmax(logits.map { it / temp })
                    TaskResult(t.name, t.kind, t.classes.ifEmpty { logits.indices.map { "$it" } }.zip(p), null)
                }
                "regression" -> TaskResult(t.name, t.kind, listOf(t.name to logits[0] * t.sd + t.mean), null)
                else -> {
                    val p = logits.mapIndexed { i, l ->
                        val pair = cal.getOrNull(i)
                        FaceDecode.sigmoid((pair?.getOrNull(0) ?: 1.0) * l + (pair?.getOrNull(1) ?: 0.0))
                    }.toMutableList()
                    val ordinal = t.kind == "ordinal"
                    if (ordinal) for (i in 1 until p.size) p[i] = min(p[i], p[i - 1])
                    TaskResult(
                        t.name,
                        t.kind,
                        p.mapIndexed { i, v -> (if (ordinal) ">=${i + 1}" else t.name) to v },
                        if (ordinal) p.sum() else null,
                    )
                }
            }
        }
    }

    private fun calParams(all: JsonObject, task: String, token: String): List<List<Double>> {
        val byToken = all[task] as? JsonObject ?: return emptyList()
        return flatten(byToken[token] ?: byToken["all"] ?: return emptyList())
    }

    private fun flatten(e: JsonElement): List<List<Double>> = when (e) {
        is JsonPrimitive -> listOfNotNull(e.doubleOrNull?.let { listOf(it) })
        is JsonArray -> if (e.all { it is JsonPrimitive }) {
            listOf(e.mapNotNull { (it as JsonPrimitive).doubleOrNull })
        } else {
            e.flatMap { flatten(it) }
        }
        is JsonObject -> listOf(listOfNotNull(e["a"] ?: e["T"], e["b"]).mapNotNull { (it as? JsonPrimitive)?.doubleOrNull })
    }
}
