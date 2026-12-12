package com.polyphemus.sync.nightscout

import com.polyphemus.core.common.PolyphemusDispatchers
import com.polyphemus.core.common.transportAllowed
import com.polyphemus.core.model.UiText
import com.polyphemus.sync.R
import com.polyphemus.sync.SyncRequest
import com.polyphemus.sync.SyncResponse
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Duration
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/** The drainer drops the row: nothing will ever send it. */
class NightscoutDisabledException : IllegalStateException("nightscout bridge off / unconfigured")

/** Plain http to a host not opted in. Thrown before any byte leaves; the row is kept. */
class NightscoutCleartextRefusedException : IOException("plain http to a host not opted in")

/** The user's Offline switch. Thrown before any byte leaves; the row is kept. */
class NightscoutOfflineException : IOException("offline mode")

private fun requireTransport(cfg: NightscoutConfig) {
    if (!transportAllowed(cfg.baseUrl, cfg.cleartextHost)) throw NightscoutCleartextRefusedException()
}

@Serializable
private data class NsStatusDto(val status: String = "", val name: String = "", val version: String = "")

interface NightscoutClient {
    suspend fun execute(request: SyncRequest): SyncResponse

    /** Never throws: the string IS the result. */
    suspend fun probe(): UiText

    /** Consulted ONLY before a retry: no idempotency key, so a lost ack would double-post. */
    suspend fun alreadyPosted(request: SyncRequest): Boolean
}

private val NS_JSON_MEDIA_TYPE = "application/json".toMediaType()

/** How far either side of a treatment's own timestamp its counterpart is looked for. */
private val MATCH_WINDOW: Duration = Duration.ofMinutes(2)

class OkHttpNightscoutClient(
    private val config: suspend () -> NightscoutConfig?,
    private val dispatchers: PolyphemusDispatchers,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5_000, TimeUnit.MILLISECONDS)
        .readTimeout(8_000, TimeUnit.MILLISECONDS)
        .writeTimeout(8_000, TimeUnit.MILLISECONDS)
        // OkHttp strips Authorization cross-host only; a 30x could leak this credential elsewhere.
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
    /** Read per request, before the config: every call this client makes passes here. */
    private val offline: suspend () -> Boolean = { false },
) : NightscoutClient {

    private suspend fun requireOnline() {
        if (offline()) throw NightscoutOfflineException()
    }

    override suspend fun execute(request: SyncRequest): SyncResponse = withContext(dispatchers.io) {
        requireOnline()
        val cfg = config() ?: throw NightscoutDisabledException()
        requireTransport(cfg)
        val builder = Request.Builder()
            .url(cfg.baseUrl + request.path)
            .header("api-secret", cfg.secretSha1)
            .header("Accept", "application/json")
        builder.method(request.method, request.body?.toRequestBody(NS_JSON_MEDIA_TYPE))
        client.newCall(builder.build()).execute().use { resp ->
            SyncResponse(resp.code, resp.body?.bytes() ?: ByteArray(0))
        }
    }

    override suspend fun probe(): UiText = runCatching {
        val r = execute(SyncRequest("GET", "/api/v1/status.json", null))
        when {
            r.ok -> {
                val s = runCatching { NsJson.decodeFromString<NsStatusDto>(String(r.body, Charsets.UTF_8)) }.getOrNull()
                if (s == null) {
                    UiText.res(R.string.sync_probe_ok)
                } else {
                    UiText.res(R.string.sync_probe_ok_named, "${s.name} ${s.version}".trimEnd())
                }
            }
            r.code == 401 || r.code == 403 -> UiText.res(R.string.sync_http_secret, r.code)
            else -> UiText.res(R.string.sync_http, r.code)
        }
    }.getOrElse {
        UiText.res(
            when (it) {
                is NightscoutDisabledException -> R.string.sync_probe_off
                is NightscoutCleartextRefusedException -> R.string.sync_cleartext_refused
                is NightscoutOfflineException -> R.string.sync_probe_offline
                else -> R.string.sync_probe_unreachable
            },
        )
    }

    /** Two ways to recognise a treatment: client_id in notes, else (type, timestamp, amount). */
    override suspend fun alreadyPosted(request: SyncRequest): Boolean {
        if (!request.path.startsWith("/api/v1/treatments")) return false
        val body = request.body ?: return false
        val mine = runCatching {
            NsJson.decodeFromString<List<NsTreatmentDto>>(String(body, Charsets.UTF_8))
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return false

        val stamps = mine.mapNotNull { parseIso(it.created_at) }
        if (stamps.size != mine.size) return false
        val from = stamps.min().minus(MATCH_WINDOW)
        val to = stamps.max().plus(MATCH_WINDOW)

        val existing = runCatching { fetchTreatments(from, to) }.getOrNull() ?: return false
        // Tested by note SHAPE not non-emptiness: this host composes its own note text too.
        val markersSurvive = existing.any { clientIdMarker(it.notes)?.let(::looksLikeClientId) == true }
        return mine.all { m -> existing.any { it.matches(m, requireMarker = markersSurvive) } }
    }

    private suspend fun fetchTreatments(from: OffsetDateTime, to: OffsetDateTime): List<NsTreatmentDto> =
        withContext(dispatchers.io) {
            requireOnline()
            val cfg = config() ?: throw NightscoutDisabledException()
            requireTransport(cfg)
            val url =(cfg.baseUrl + "/api/v1/treatments.json").toHttpUrl().newBuilder()
                .addQueryParameter("find[created_at][\$gte]", from.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                .addQueryParameter("find[created_at][\$lte]", to.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                .addQueryParameter("count", "200")
                .build()
            val req = Request.Builder()
                .url(url)
                .header("api-secret", cfg.secretSha1)
                .header("Accept", "application/json")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                if (!resp.isSuccessful) return@use emptyList()
                val all = NsJson.decodeFromString<List<NsTreatmentDto>>(String(bytes, Charsets.UTF_8))
                all.filter { t ->
                    val at = parseIso(t.created_at) ?: return@filter false
                    !at.isBefore(from) && !at.isAfter(to)
                }
            }
        }
}

/** requireMarker: with notes kept client_id is the sound test; with notes dropped, ambiguous. */
internal fun NsTreatmentDto.matches(other: NsTreatmentDto, requireMarker: Boolean = false): Boolean {
    val marker = clientIdMarker(other.notes)
    if (marker != null && notes?.contains(marker) == true) return true
    if (requireMarker) return false
    return eventType == other.eventType &&
        sameInstant(created_at, other.created_at) &&
        sameAmount(carbs, other.carbs) &&
        sameAmount(insulin, other.insulin)
}

/** Absent is zero: a host may materialise a field it wasn't given; null vs 0.0 must not differ. */
internal fun sameAmount(a: Double?, b: Double?): Boolean = (a ?: 0.0) == (b ?: 0.0)

/** The ids are UUIDs; nothing a host composes for a human resembles one. */
internal fun looksLikeClientId(s: String): Boolean =
    s.length == 36 && s.matches(Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))

/** Parsed instants not strings: this host re-renders offsets, string compare would miss replays. */
internal fun sameInstant(a: String, b: String): Boolean {
    val x = parseIso(a)
    val y = parseIso(b)
    return if (x != null && y != null) x.isEqual(y) else a == b
}

/** Either shape noteWithClientId writes: bracketed at note's end, or the whole string IS the id. */
internal fun clientIdMarker(notes: String?): String? {
    val n = notes?.trim()?.takeIf { it.isNotBlank() } ?: return null
    if (!n.endsWith("]")) return n
    return n.substringAfterLast('[', "").dropLast(1).takeIf { it.isNotBlank() }
}

internal fun parseIso(s: String): OffsetDateTime? =
    runCatching { OffsetDateTime.parse(s, DateTimeFormatter.ISO_OFFSET_DATE_TIME) }.getOrNull()
