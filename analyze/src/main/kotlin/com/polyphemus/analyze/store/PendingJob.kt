package com.polyphemus.analyze.store

import com.polyphemus.analyze.face.CaptureDate
import com.polyphemus.analyze.face.FaceCovariates
import com.polyphemus.analyze.face.Sex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** A charged job plus what decoding needs: the submitted `heads_packed.json`, token, covariates. */
data class PendingJob(
    val id: String,
    val model: String,
    val outputs: Int,
    val meta: String,
    val token: String = "",
    val cov: FaceCovariates? = null,
    val submittedAt: Long,
    /** When the phone first saw it `done`; the server keeps the result 24 h from completion. */
    val doneAt: Long? = null,
    /** The stored capture the photo came from; empty when none. */
    val capture: String = "",
) {
    fun expired(now: Long): Boolean = now - (doneAt ?: submittedAt) > RETENTION_MS

    fun toJson(): String = JsonObject(
        buildMap<String, JsonElement> {
            put("id", JsonPrimitive(id))
            put("model", JsonPrimitive(model))
            put("outputs", JsonPrimitive(outputs))
            put("meta", JsonPrimitive(meta))
            put("token", JsonPrimitive(token))
            put("submitted_at", JsonPrimitive(submittedAt))
            put("done_at", doneAt?.let { JsonPrimitive(it) } ?: JsonNull)
            if (capture.isNotEmpty()) put("capture", JsonPrimitive(capture))
            cov?.let { c ->
                put(
                    "cov",
                    JsonObject(
                        mapOf(
                            "age" to (c.age?.let { JsonPrimitive(it) } ?: JsonNull),
                            "sex" to (c.sex?.let { JsonPrimitive(it.name) } ?: JsonNull),
                            "year" to (c.capture.year?.let { JsonPrimitive(it) } ?: JsonNull),
                            "month" to (c.capture.month?.let { JsonPrimitive(it) } ?: JsonNull),
                            "day" to (c.capture.day?.let { JsonPrimitive(it) } ?: JsonNull),
                            "revealed" to JsonObject(c.revealed.mapValues { JsonPrimitive(it.value) }),
                        ),
                    ),
                )
            }
        },
    ).toString()

    companion object {
        const val RETENTION_MS = 24L * 3600 * 1000

        fun parse(text: String): PendingJob {
            val o = Json.parseToJsonElement(text).jsonObject
            fun str(k: String) = o[k]?.jsonPrimitive?.contentOrNull ?: error("$k missing")
            val cov = (o["cov"] as? JsonObject)?.let { c ->
                fun int(k: String) = (c[k] as? JsonPrimitive)?.intOrNull
                FaceCovariates(
                    age = (c["age"] as? JsonPrimitive)?.doubleOrNull,
                    sex = (c["sex"] as? JsonPrimitive)?.contentOrNull?.let { Sex.valueOf(it) },
                    capture = CaptureDate(int("year"), int("month"), int("day")),
                    revealed = (c["revealed"] as? JsonObject)?.mapValues { (_, v) ->
                        (v as? JsonPrimitive)?.booleanOrNull ?: error("bad reveal")
                    }.orEmpty(),
                )
            }
            return PendingJob(
                id = str("id"),
                model = str("model"),
                outputs = o["outputs"]?.jsonPrimitive?.intOrNull ?: error("outputs missing"),
                meta = str("meta"),
                token = o["token"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                cov = cov,
                submittedAt = o["submitted_at"]?.jsonPrimitive?.longOrNull ?: error("submitted_at missing"),
                doneAt = (o["done_at"] as? JsonPrimitive)?.longOrNull,
                capture = (o["capture"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            )
        }
    }
}
