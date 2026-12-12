package com.polyphemus.analyze.store

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.security.MessageDigest

/** What the phone knows of its key set; [sha256] covers the public parts by part name. */
data class KeyInfo(
    val createdAt: Long,
    val sha256: Map<String, String>,
    val committedAt: Long? = null,
    val lastUsedAt: Long? = null,
    val jobs: Int = 0,
) {
    fun toJson(): String = JsonObject(
        mapOf<String, JsonElement>(
            "created" to JsonPrimitive(createdAt),
            "sha256" to JsonObject(sha256.mapValues { JsonPrimitive(it.value) }),
            "committed" to (committedAt?.let { JsonPrimitive(it) } ?: JsonNull),
            "last_used" to (lastUsedAt?.let { JsonPrimitive(it) } ?: JsonNull),
            "jobs" to JsonPrimitive(jobs),
        ),
    ).toString()

    companion object {
        fun parse(text: String): KeyInfo {
            val o = Json.parseToJsonElement(text).jsonObject
            return KeyInfo(
                createdAt = o.getValue("created").jsonPrimitive.long,
                sha256 = o.getValue("sha256").jsonObject.mapValues { it.value.jsonPrimitive.contentOrNull.orEmpty() },
                committedAt = (o["committed"] as? JsonPrimitive)?.longOrNull,
                lastUsedAt = (o["last_used"] as? JsonPrimitive)?.longOrNull,
                jobs = o["jobs"]?.jsonPrimitive?.int ?: 0,
            )
        }

        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { s ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
