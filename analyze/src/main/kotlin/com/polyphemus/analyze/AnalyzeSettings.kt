package com.polyphemus.analyze

import com.polyphemus.analyze.client.ServerConfig
import com.polyphemus.core.common.cleartextHostOf
import com.polyphemus.core.common.serverUrlValid

/** One copy of each kv key. */
object AnalyzeKeys {
    /** The privacy switch; off unless "1". */
    const val ENABLED = "privacy.analyze"
    const val URL = "analyze.url"
    const val CLEARTEXT_HOST = "analyze.cleartext_host"
    const val METERED_OK = "analyze.metered_ok"
    /** Face scans keep their photo unless "0". */
    const val KEEP_FACES = "analyze.keep_faces"
    /** Results are written to the report store unless "0". */
    const val KEEP_REPORTS = "analyze.keep_reports"
    /** Parameter set id for new key sets; empty means the server's default. */
    const val PARAM_SET = "analyze.param_set"
    const val TOKEN_ID = "polyphemus"
}

/** kv-backed configuration; read per request, so a switch flip applies to the next call. */
class AnalyzeSettings(
    private val getKv: suspend (String) -> String?,
    private val putKv: suspend (String, String, Long) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun enabled(): Boolean = getKv(AnalyzeKeys.ENABLED) == "1"

    suspend fun url(): String? = getKv(AnalyzeKeys.URL)?.takeIf { it.isNotBlank() }

    suspend fun cleartextHost(): String? = getKv(AnalyzeKeys.CLEARTEXT_HOST)?.takeIf { it.isNotBlank() }

    suspend fun meteredOk(): Boolean = getKv(AnalyzeKeys.METERED_OK) == "1"

    /** Null when the switch is off or no server is set. */
    suspend fun server(): ServerConfig? {
        if (!enabled()) return null
        val u = url() ?: return null
        return ServerConfig(u, cleartextHost())
    }

    suspend fun keepFaces(): Boolean = getKv(AnalyzeKeys.KEEP_FACES) != "0"

    suspend fun paramSet(): String? = getKv(AnalyzeKeys.PARAM_SET)?.takeIf { it.isNotBlank() }

    suspend fun setParamSet(id: String) = putKv(AnalyzeKeys.PARAM_SET, id, clock())

    suspend fun setKeepFaces(on: Boolean) = putKv(AnalyzeKeys.KEEP_FACES, if (on) "1" else "0", clock())

    suspend fun keepReports(): Boolean = getKv(AnalyzeKeys.KEEP_REPORTS) != "0"

    suspend fun setKeepReports(on: Boolean) = putKv(AnalyzeKeys.KEEP_REPORTS, if (on) "1" else "0", clock())

    suspend fun setEnabled(on: Boolean) = putKv(AnalyzeKeys.ENABLED, if (on) "1" else "0", clock())

    suspend fun setMeteredOk(on: Boolean) = putKv(AnalyzeKeys.METERED_OK, if (on) "1" else "0", clock())

    /** Plain http only to this URL's own host, and only when [allowCleartext]; false if invalid. */
    suspend fun setServer(url: String, allowCleartext: Boolean): Boolean {
        val u = url.trim().trimEnd('/')
        if (u.isNotEmpty() && !serverUrlValid(u)) return false
        val now = clock()
        putKv(AnalyzeKeys.URL, u, now)
        putKv(AnalyzeKeys.CLEARTEXT_HOST, (if (allowCleartext) cleartextHostOf(u) else null).orEmpty(), now)
        return true
    }

    suspend fun clear() {
        val now = clock()
        putKv(AnalyzeKeys.URL, "", now)
        putKv(AnalyzeKeys.CLEARTEXT_HOST, "", now)
        putKv(AnalyzeKeys.METERED_OK, "", now)
    }
}
