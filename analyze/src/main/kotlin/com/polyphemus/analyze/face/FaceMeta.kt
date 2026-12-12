package com.polyphemus.analyze.face

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A metadata file that does not match the contract; the model is shown unavailable. */
class MetaException(message: String) : IllegalArgumentException(message)

/** Output range [start, end) of one family in the decrypted vector. */
data class Range(val start: Int, val end: Int) {
    val size: Int get() = end - start
}

/** Survival-claim fields read from `claims` (polyphemus-backend docs/contract.md §7). */
data class SurvClaim(val captureYearMax: Double, val minProbabilityAge: Double, val ageUnknownIsProbability: Boolean)

/** The face model's `heads_packed.json`, as far as the client uses it (contract.md §2, §4, §7). */
data class FaceMeta(
    val contract: String,
    val d: Int,
    val o: Int,
    val dEmbed: Int,
    val dCov: Int,
    val yearMax: Double,
    val yearSlot: Int,
    val yearHingeSlot: Int,
    val demo: Range,
    val body: Range,
    val surv: Range,
    val health: Range,
    val spec: Range,
    val groups: List<String>,
    val healthLive: Set<String>,
    val specGroups: List<String>,
    val revealable: Set<String>,
    val race7: List<String>,
    val ageKnots: List<Double>,
    val yearKnots: List<Double>,
    val survEdges: List<Double>,
    val embedderFile: String,
    val embedderSha16: String,
    val gate: String,
    val calibration: List<Double>,
    val calibrationIntervals: List<Int>,
    val claim: SurvClaim,
) {
    val ageSlot: Int get() = dEmbed
    val conditionSlot: Int get() = dEmbed + 5
    val revealSlot: Int get() = conditionSlot + groups.size
    val ageHingeSlot: Int get() = revealSlot + groups.size

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): FaceMeta = try {
            from(json.parseToJsonElement(text).jsonObject)
        } catch (e: MetaException) {
            throw e
        } catch (e: Exception) {
            throw MetaException("face heads_packed.json: ${e.message}")
        }

        private fun from(o: JsonObject): FaceMeta {
            val layout = o.obj("layout")
            fun range(name: String): Range {
                val a = layout.obj(name)["out"]?.jsonArray ?: throw MetaException("layout.$name.out missing")
                return Range(a[0].jsonPrimitive.intOrNull!!, a[1].jsonPrimitive.intOrNull!!)
            }
            val embedder = o.obj("embedder")
            val cal = o["calibration"]?.jsonObject
            val probClaim = o["claims"]?.jsonArray?.map { it.jsonObject }
                ?.firstOrNull { it.str("output") == "surv" && it.str("kind") == "probability" }
            val claim = SurvClaim(
                captureYearMax = probClaim?.get("capture_year_max")?.jsonPrimitive?.doubleOrNull ?: Double.NEGATIVE_INFINITY,
                minProbabilityAge = probClaim?.get("age_bands")?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeWhile { c -> c.isDigit() || c == '.' }?.toDoubleOrNull() }
                    ?.minOrNull() ?: Double.POSITIVE_INFINITY,
                ageUnknownIsProbability = probClaim?.get("age_unknown")?.jsonPrimitive?.contentOrNull == "true",
            )
            val meta = FaceMeta(
                contract = o.str("contract") ?: throw MetaException("contract missing"),
                d = o.int("D"),
                o = o.int("O"),
                dEmbed = o.int("d_embed"),
                dCov = o.int("d_cov"),
                yearMax = o.dbl("year_max"),
                yearSlot = o.int("year_slot"),
                yearHingeSlot = o.int("year_hinge_slot"),
                demo = range("demo"),
                body = range("body"),
                surv = range("surv"),
                health = range("health"),
                spec = range("spec"),
                groups = o.strings("groups"),
                healthLive = o.strings("health_live").toSet(),
                specGroups = o.strings("spec_groups"),
                revealable = o.strings("revealable_groups").toSet(),
                race7 = o.strings("race7"),
                ageKnots = o.doubles("age_knots"),
                yearKnots = o.doubles("year_knots"),
                survEdges = o.doubles("surv_edges"),
                embedderFile = embedder.str("file") ?: throw MetaException("embedder.file missing"),
                embedderSha16 = embedder.str("sha256_16")?.lowercase() ?: throw MetaException("embedder.sha256_16 missing"),
                gate = o.str("gate") ?: "pending",
                calibration = cal?.get("params")?.jsonArray?.map { it.jsonPrimitive.doubleOrNull!! }.orEmpty(),
                calibrationIntervals = cal?.get("intervals")?.jsonArray?.map { it.jsonPrimitive.intOrNull!! }.orEmpty(),
                claim = claim,
            )
            meta.check()
            return meta
        }

        private fun FaceMeta.check() {
            fun need(ok: Boolean, what: String) { if (!ok) throw MetaException(what) }
            need(dEmbed + dCov <= d, "d_embed + d_cov exceeds D")
            need(yearSlot == dEmbed + 4, "year_slot is not d_embed + 4")
            need(ageHingeSlot + ageKnots.size == yearHingeSlot, "year_hinge_slot does not follow the age hinges")
            need(yearHingeSlot + yearKnots.size == dEmbed + dCov, "covariates do not end at d_embed + d_cov")
            need(demo.size == 10 && race7.size == 7, "demo family is not 10 outputs")
            need(body.size == 2, "body family is not 2 outputs")
            need(surv.size == survEdges.size - 1, "surv outputs do not match surv_edges")
            need(health.size == groups.size, "health outputs do not match groups")
            need(spec.size == specGroups.size, "spec outputs do not match spec_groups")
            need(listOf(demo, body, surv, health, spec).all { it.start >= 0 && it.end <= o }, "output range outside O")
            need(calibration.isEmpty() || calibration.size in 2..5, "calibration params not 2..5 values")
            need(embedderSha16.length == 16, "embedder.sha256_16 is not 16 hex digits")
        }
    }
}

internal fun JsonObject.obj(k: String): JsonObject = this[k]?.jsonObject ?: throw MetaException("$k missing")
internal fun JsonObject.str(k: String): String? = this[k]?.jsonPrimitive?.contentOrNull
internal fun JsonObject.int(k: String): Int = this[k]?.jsonPrimitive?.intOrNull
    ?: this[k]?.jsonPrimitive?.doubleOrNull?.toInt() ?: throw MetaException("$k missing")
internal fun JsonObject.dbl(k: String): Double = this[k]?.jsonPrimitive?.doubleOrNull ?: throw MetaException("$k missing")
internal fun JsonObject.strings(k: String): List<String> =
    (this[k] as? JsonArray)?.map { metaId(it.jsonPrimitive.contentOrNull ?: throw MetaException("$k holds a non-string"), k) }
        ?: throw MetaException("$k missing")

/** Metadata ids end up as on-screen labels, so only a short plain form is accepted. */
private val META_ID = Regex("[A-Za-z0-9_.-]+( [A-Za-z0-9_.-]+)*")

internal fun metaId(id: String, k: String): String {
    if (id.length > 40 || !META_ID.matches(id)) throw MetaException("$k holds an id that is not a short plain name")
    return id
}
internal fun JsonObject.doubles(k: String): List<Double> =
    (this[k] as? JsonArray)?.map { it.jsonPrimitive.doubleOrNull ?: throw MetaException("$k holds a non-number") }
        ?: throw MetaException("$k missing")
internal fun JsonElement.objOrNull(): JsonObject? = this as? JsonObject
