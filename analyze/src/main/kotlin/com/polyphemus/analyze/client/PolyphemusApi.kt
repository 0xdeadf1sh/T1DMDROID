package com.polyphemus.analyze.client

import com.polyphemus.core.common.serverUrlValid
import com.polyphemus.core.common.transportAllowed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

/** Where requests go; null from the provider means the path is off or unconfigured. */
data class ServerConfig(val baseUrl: String, val cleartextHost: String? = null)

/** `scheme://host:port` of [url], default port filled in; null when it is not an http(s) URL. */
fun originOf(url: String?): String? {
    val u = url?.trim()?.toHttpUrlOrNull() ?: return null
    return "${u.scheme}://${u.host}:${u.port}"
}

/** A token and the origin it was redeemed against; it is sent to that origin only. */
data class BoundToken(val origin: String, val token: String) {
    fun encode(): String = "$origin $token"

    companion object {
        /** A value stored without an origin binds to none, so it is never sent. */
        fun parse(stored: String?): BoundToken? {
            val s = stored?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val i = s.lastIndexOf(' ')
            return if (i < 0) BoundToken("", s) else BoundToken(s.substring(0, i), s.substring(i + 1))
        }
    }
}

/** Why nothing was sent, or why a transfer stopped. */
class RefusedException(val reason: Reason) : IOException("refused: $reason") {
    enum class Reason { OFF, OFFLINE, NO_SERVER, BAD_URL, CLEARTEXT, NO_TOKEN, ORIGIN, TOO_LARGE, BAD_NAME }
}

/** A non-2xx reply: SPEC §1 error code, `Retry-After` seconds and the body's English `message`. */
class ApiException(
    val status: Int,
    val code: String,
    val detail: String,
    val retryAfterS: Long? = null,
    val serverMessage: String = "",
) : IOException("HTTP $status $code: $detail")

/** A downloaded file whose size or SHA-256 differs from the manifest. */
class IntegrityException(message: String) : IOException(message)

data class Redeemed(val token: String, val jobsLeft: Int, val origin: String)
/** No `keys_id` field: [hasKeysId] false. [keys], [keysId] are final only when not [committing]. */
data class Me(
    val jobsLeft: Int,
    val jobsDone: Int,
    val keys: String,
    val keysId: String? = null,
    val hasKeysId: Boolean = false,
    val committing: Boolean = false,
    /** The ready key set's parameter set; null when none is ready. */
    val paramSet: String? = null,
)
data class Commit(val keys: String, val keysId: String?, val hasKeysId: Boolean, val paramSet: String? = null)
data class ModelFile(val name: String, val size: Long, val sha256: String)
/** [paramSets]: the sets `fast` evaluates this model in; empty when unavailable. */
data class ModelEntry(
    val id: String,
    val contract: String,
    val available: Boolean,
    val files: List<ModelFile>,
    val paramSets: List<String> = emptyList(),
)
/** One entry of the manifest's top-level `param_sets`. */
data class ParamSetInfo(val id: String, val ringDim: Int)
/** [paramSets]: every parameter set the server knows, default first. */
data class Manifest(val paramSets: List<ParamSetInfo>, val models: List<ModelEntry>)
/** [retryAfterS]: SPEC §3 Jobs, sent when a long-poll was answered at once (places full). */
data class JobStatus(
    val id: String,
    val model: String,
    val state: String,
    val error: String?,
    val retryAfterS: Long? = null,
) {
    val finished: Boolean get() = state == "done" || state == "failed"
}

/** Client of polyphemus-backend platform/SPEC.md §3; gates checked before send and mid-stream. */
class PolyphemusApi(
    private val config: suspend () -> ServerConfig?,
    private val token: suspend () -> BoundToken?,
    private val offline: suspend () -> Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val client: OkHttpClient = defaultClient(),
) {
    /** The returned origin is the one the request went to, so the token binds to it. */
    suspend fun redeem(code: String): Redeemed {
        val (o, origin) = exec("POST", "/v1/redeem", jsonBody("""{"code":${JsonPrimitive(code)}}"""), auth = false) {
            json(it) to originOf(it.request.url.toString()).orEmpty()
        }
        val t = o.s("token")
        if (t.length != 64 || !t.all { it in '0'..'9' || it in 'a'..'f' }) {
            throw ApiException(200, "bad_token", "token is not 64 hex")
        }
        return Redeemed(t, o.i("jobs_left"), origin)
    }

    suspend fun me(): Me {
        val o = exec("GET", "/v1/me") { json(it) }
        val committing = (o["committing"] as? JsonPrimitive)?.booleanOrNull == true
        return Me(o.i("jobs_left"), o.i("jobs_done"), o.s("keys"), o.keysId(), "keys_id" in o, committing, o.paramSet())
    }

    suspend fun models(): Manifest {
        val o = exec("GET", "/v1/models") { json(it) }
        val list = o["models"]?.jsonArray ?: throw ApiException(200, "bad_json", "models missing")
        val sets = o["param_sets"]?.jsonArray?.mapNotNull { s ->
            val so = s as? JsonObject ?: return@mapNotNull null
            val id = (so["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            ParamSetInfo(id, (so["ring_dim"] as? JsonPrimitive)?.intOrNull ?: 0)
        }.orEmpty()
        val models = list.map { e ->
            val m = e.jsonObject
            ModelEntry(
                id = m.s("id"),
                contract = m["contract"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                available = m["available"]?.jsonPrimitive?.booleanOrNull == true,
                files = m["files"]?.jsonArray?.map { f ->
                    val fo = f.jsonObject
                    ModelFile(fo.s("name"), fo["size"]?.jsonPrimitive?.longOrNull ?: -1L, fo.s("sha256").lowercase())
                }.orEmpty(),
                paramSets = m["param_sets"]?.jsonArray?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
            )
        }
        return Manifest(sets, models)
    }

    /** Streams to [dest] via a .part file; size and SHA-256 are checked before the rename. */
    suspend fun download(model: String, file: ModelFile, dest: File, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        if (!safeName(model) || !safeName(file.name)) throw RefusedException(RefusedException.Reason.BAD_NAME)
        exec("GET", "/v1/models/$model/${file.name}") { resp ->
            val body = resp.body ?: throw ApiException(resp.code, "empty", "no body")
            dest.parentFile?.mkdirs()
            val part = File(dest.parentFile, dest.name + ".part")
            val md = MessageDigest.getInstance("SHA-256")
            var n = 0L
            var nextGate = GATE_BYTES
            part.outputStream().use { out ->
                body.byteStream().use { inp ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        if (n >= nextGate) {
                            gate()
                            nextGate += GATE_BYTES
                        }
                        val r = inp.read(buf)
                        if (r < 0) break
                        n += r
                        if (file.size >= 0 && n > file.size) {
                            throw IntegrityException("${file.name}: longer than the manifest")
                        }
                        md.update(buf, 0, r)
                        out.write(buf, 0, r)
                        onProgress(n, file.size)
                    }
                }
            }
            if ((file.size >= 0 && n != file.size) || md.digest().toHex() != file.sha256) {
                part.delete()
                throw IntegrityException("${file.name}: size or SHA-256 differs from the manifest")
            }
            if (!part.renameTo(dest)) throw IOException("cannot rename ${part.name}")
        }
    }

    suspend fun putKey(part: String, file: File, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        val limit = KEY_LIMITS[part] ?: throw RefusedException(RefusedException.Reason.BAD_NAME)
        if (file.length() > limit) throw RefusedException(RefusedException.Reason.TOO_LARGE)
        val body = FileBody(file, OCTET, onProgress, coroutineContext.job) { runBlocking { gate() } }
        try {
            exec("PUT", "/v1/keys/$part", body) { }
        } catch (e: IOException) {
            throw generateSequence<Throwable>(e) { it.cause }.filterIsInstance<RefusedException>().firstOrNull() ?: e
        }
    }

    /** SPEC §2: `fast` may take up to 300 s to commit, so this call alone waits longer. */
    suspend fun commitKeys(id: String, paramSet: String): Commit {
        require(isId(id)) { "bad key set id" }
        if (!safeSet(paramSet)) throw RefusedException(RefusedException.Reason.BAD_NAME)
        val path = "/v1/keys/commit?set=$paramSet&id=$id"
        val o = exec("POST", path, ByteArray(0).toRequestBody(null), readTimeoutS = COMMIT_READ_TIMEOUT_S) {
            json(it)
        }
        return Commit(o.s("keys"), o.keysId(), "keys_id" in o, o.paramSet())
    }

    suspend fun deleteKeys() = exec("DELETE", "/v1/keys") { }

    /** [cancel] cancels the call only until OkHttp takes the body; the caller is NonCancellable. */
    suspend fun submit(model: String, paramSet: String, ciphertext: ByteArray, cancel: Job? = null): String {
        if (!safeName(model)) throw RefusedException(RefusedException.Reason.BAD_NAME)
        val limit = CIPHERTEXT_LIMITS[paramSet] ?: throw RefusedException(RefusedException.Reason.BAD_NAME)
        if (ciphertext.size > limit) throw RefusedException(RefusedException.Reason.TOO_LARGE)
        val sent = AtomicBoolean(false)
        val body = HandOffBody(ciphertext.toRequestBody(OCTET), sent)
        val id = exec(
            "POST",
            "/v1/jobs?model=$model",
            body,
            callTimeoutS = JOB_BODY_TIMEOUT_S + JOB_REPLY_GRACE_S,
            cancelUntilSent = cancel?.let { it to sent },
        ) { json(it) }.s("id")
        if (!isId(id)) throw ApiException(202, "bad_json", "job id is not 32 hex")
        return id
    }

    suspend fun job(id: String, waitS: Int): JobStatus {
        require(isId(id)) { "bad job id" }
        val (o, after) = exec("GET", "/v1/jobs/$id?wait=${waitS.coerceIn(0, 30)}") {
            json(it) to retryAfterSeconds(it.header("Retry-After"))
        }
        return JobStatus(o.s("id"), o.s("model"), o.s("state"), o["error"]?.jsonPrimitive?.contentOrNull, after)
    }

    suspend fun result(id: String): ByteArray {
        require(isId(id)) { "bad job id" }
        return exec("GET", "/v1/jobs/$id/result") { it.body?.bytes() ?: ByteArray(0) }
    }

    suspend fun deleteJob(id: String) {
        require(isId(id)) { "bad job id" }
        exec("DELETE", "/v1/jobs/$id") { }
    }

    /** Throws the refusal that applies now, else returns the base URL. */
    private suspend fun gate(): String {
        if (offline()) throw RefusedException(RefusedException.Reason.OFFLINE)
        val cfg = config() ?: throw RefusedException(RefusedException.Reason.OFF)
        val base = cfg.baseUrl.trim().trimEnd('/')
        if (base.isEmpty()) throw RefusedException(RefusedException.Reason.NO_SERVER)
        if (!serverUrlValid(base)) throw RefusedException(RefusedException.Reason.BAD_URL)
        if (!transportAllowed(base, cfg.cleartextHost)) throw RefusedException(RefusedException.Reason.CLEARTEXT)
        return base
    }

    private suspend fun request(method: String, path: String, body: RequestBody?, auth: Boolean): Request {
        val base = gate()
        val b = Request.Builder().url(base + path).method(method, body).header("Accept", "application/json")
        if (auth) {
            val t = token() ?: throw RefusedException(RefusedException.Reason.NO_TOKEN)
            if (t.origin.isEmpty() || t.origin != originOf(base)) throw RefusedException(RefusedException.Reason.ORIGIN)
            b.header("Authorization", "Bearer ${t.token}")
        }
        return b.build()
    }

    /** One call, cancelled with the coroutine; [block] reads a successful response. */
    private suspend fun <T> exec(
        method: String,
        path: String,
        body: RequestBody? = null,
        auth: Boolean = true,
        readTimeoutS: Long = 0,
        callTimeoutS: Long = 0,
        cancelUntilSent: Pair<Job, AtomicBoolean>? = null,
        block: suspend (Response) -> T,
    ): T {
        val c = if (readTimeoutS > 0 || callTimeoutS > 0) {
            client.newBuilder().apply {
                if (readTimeoutS > 0) readTimeout(readTimeoutS, TimeUnit.SECONDS)
                if (callTimeoutS > 0) callTimeout(callTimeoutS, TimeUnit.SECONDS)
            }.build()
        } else {
            client
        }
        val call = c.newCall(request(method, path, body, auth))
        return coroutineScope {
            val done = AtomicBoolean(false)
            val watch = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    if (!done.get()) call.cancel()
                }
            }
            val early = cancelUntilSent?.let { (job, sent) ->
                CoroutineScope(job).launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        if (!done.get() && !sent.get()) call.cancel()
                    }
                }
            }
            try {
                withContext(io) {
                    call.execute().use { resp ->
                        check(resp)
                        block(resp)
                    }
                }
            } catch (e: IOException) {
                // A call cancelled with its coroutine fails as "Canceled"; report the cancellation.
                currentCoroutineContext().ensureActive()
                if (cancelUntilSent?.first?.isCancelled == true) throw CancellationException("cancelled before the body was sent")
                throw e
            } finally {
                done.set(true)
                watch.cancel()
                early?.cancel()
            }
        }
    }

    private fun check(resp: Response) {
        if (resp.isSuccessful) return
        val text = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
        val o = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
        throw ApiException(
            resp.code,
            o?.get("error")?.jsonPrimitive?.contentOrNull ?: "http_${resp.code}",
            o?.get("detail")?.jsonPrimitive?.contentOrNull ?: "",
            retryAfterSeconds(resp.header("Retry-After")),
            cleanMessage((o?.get("message") as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()),
        )
    }

    /** Marks [sent] when OkHttp starts writing the body: from then on the server may accept it. */
    private class HandOffBody(val inner: RequestBody, val sent: AtomicBoolean) : RequestBody() {
        override fun contentType() = inner.contentType()
        override fun contentLength() = inner.contentLength()
        override fun writeTo(sink: BufferedSink) {
            sent.set(true)
            inner.writeTo(sink)
        }
    }

    private fun json(r: Response): JsonObject {
        val text = r.body?.string().orEmpty()
        return runCatching { Json.parseToJsonElement(text).jsonObject }
            .getOrElse { throw ApiException(r.code, "bad_json", "") }
    }

    /** Stops between chunks once [job] is cancelled, and every [GATE_BYTES] if [gate] refuses. */
    private class FileBody(
        val file: File,
        val type: MediaType,
        val onProgress: (Long, Long) -> Unit,
        val job: Job,
        val gate: () -> Unit,
    ) : RequestBody() {
        override fun contentType() = type
        override fun contentLength() = file.length()
        override fun writeTo(sink: BufferedSink) {
            val total = file.length()
            var sent = 0L
            var nextGate = GATE_BYTES
            file.inputStream().use { inp ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    if (!job.isActive) throw IOException("cancelled")
                    if (sent >= nextGate) {
                        gate()
                        nextGate += GATE_BYTES
                    }
                    val r = inp.read(buf)
                    if (r < 0) break
                    sink.write(buf, 0, r)
                    sent += r
                    onProgress(sent, total)
                }
            }
        }
    }

    companion object {
        /** SPEC §1, by parameter set. */
        val CIPHERTEXT_LIMITS = mapOf("q128" to 1_572_864, "q192" to 3_145_728, "q256" to 3_145_728)
        val KEY_LIMITS = mapOf("cc" to 1_048_576L, "mult" to 8_388_608L, "rot" to 402_653_184L)
        /** SPEC §3 Body timeouts: the server ends a job body after at most 120 s. */
        const val JOB_BODY_TIMEOUT_S = 120L
        const val JOB_REPLY_GRACE_S = 15L
        val MODEL_IDS = listOf("face", "fundus", "eye", "skin", "tongue")
        const val GATE_BYTES = 4L * 1024 * 1024
        const val COMMIT_READ_TIMEOUT_S = 330L
        /** In code points; the line sits on a phone screen. */
        const val MESSAGE_MAX = 120

        /** Control, format (bidi too) and separators out, whitespace folded, cut on code points. */
        fun cleanMessage(s: String): String {
            val sb = StringBuilder()
            var space = false
            var n = 0
            var i = 0
            while (i < s.length && n < MESSAGE_MAX) {
                val cp = s.codePointAt(i)
                i += Character.charCount(cp)
                when (Character.getType(cp).toByte()) {
                    Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE,
                    Character.UNASSIGNED,
                    -> if (Character.isWhitespace(cp)) space = true
                    Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
                    -> space = true
                    else -> {
                        if (space && sb.isNotEmpty()) {
                            sb.append(' ')
                            n++
                        }
                        space = false
                        if (n < MESSAGE_MAX) {
                            sb.appendCodePoint(cp)
                            n++
                        }
                    }
                }
            }
            return sb.toString().trimEnd()
        }
        private val OCTET = "application/octet-stream".toMediaType()
        private val JSON_TYPE = "application/json".toMediaType()

        private fun jsonBody(s: String) = s.toRequestBody(JSON_TYPE)

        fun safeName(s: String) = s.isNotEmpty() && s.length <= 128 && !s.startsWith('.') &&
            s.all { (it.isLetterOrDigit() && it.code < 128) || it == '.' || it == '_' || it == '-' }

        fun isId(s: String) = s.length == 32 && s.all { it in '0'..'9' || it in 'a'..'f' }

        fun safeSet(s: String) = s.length in 1..16 && s.all { it in '0'..'9' || it in 'a'..'z' }

        /** `Retry-After` as delay-seconds (SPEC §3 Cooldown); an HTTP date or junk gives null. */
        fun retryAfterSeconds(v: String?): Long? = v?.trim()?.toLongOrNull()?.takeIf { it >= 0 }

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            // A redirect would carry the bearer token to wherever it points.
            .followRedirects(false)
            .followSslRedirects(false)
            // A silent re-send of POST /v1/jobs or /v1/redeem could charge twice or burn the code.
            .retryOnConnectionFailure(false)
            .build()
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

private fun JsonObject.s(k: String): String =
    this[k]?.jsonPrimitive?.contentOrNull ?: throw ApiException(200, "bad_json", "$k missing")

private fun JsonObject.keysId(): String? = (this["keys_id"] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.paramSet(): String? = (this["param_set"] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.i(k: String): Int =
    this[k]?.jsonPrimitive?.intOrNull ?: throw ApiException(200, "bad_json", "$k missing")
