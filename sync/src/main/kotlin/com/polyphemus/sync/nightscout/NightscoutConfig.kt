package com.polyphemus.sync.nightscout

import com.polyphemus.core.common.cleartextHostOf
import com.polyphemus.sync.TokenStore
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException
import timber.log.Timber

/** Only ever built when the bridge is enabled AND both halves are present. */
data class NightscoutConfig(
    val baseUrl: String,
    val secretSha1: String,
    /** The one host plain http may reach; null = https only. */
    val cleartextHost: String? = null,
)

/** One copy of each kv key. */
object NightscoutKeys {
    const val URL = "ns.url"
    const val ENABLED = "ns.enabled"
    const val SECRET_ID = "nightscout"
    const val CLEARTEXT_HOST = "ns.cleartext_host"
    const val CLEARTEXT_MIGRATED = "ns.cleartext_migrated"
    /** Epoch ms of the newest pass that landed a row; state, not configuration. */
    const val LAST_SENT = "ns.last_sent_ms"
}

/** Lower-case hex; the hash Nightscout's `api-secret` header carries. */
fun sha1Hex(input: String): String =
    MessageDigest.getInstance("SHA-1")
        .digest(input.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

/** 40 hex chars is taken as the digest, else hashed; a 40-hex plaintext fails loud at Test. */
fun normalizeApiSecret(input: String): String {
    val trimmed = input.trim()
    val isDigest = trimmed.length == 40 && trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    return if (isDigest) trimmed.lowercase() else sha1Hex(trimmed)
}

/** Secret lives in Keystore-backed TokenStore, never the Room DB, so backups can't carry it. */
class NightscoutConfigStore(
    private val getKv: suspend (String) -> String?,
    private val putKv: suspend (String, String, Long) -> Unit,
    private val tokens: TokenStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Read per request: bridge off takes effect on the next row, not at next launch. */
    suspend fun current(): NightscoutConfig? {
        if (!enabled()) return null
        val url = url()?.takeIf { it.isNotBlank() } ?: return null
        val secret = secret() ?: return null
        return NightscoutConfig(baseUrl = url, secretSha1 = secret, cleartextHost = cleartextHost())
    }

    suspend fun url(): String? = getKv(NightscoutKeys.URL)

    suspend fun cleartextHost(): String? {
        migrateCleartext()
        return getKv(NightscoutKeys.CLEARTEXT_HOST)?.takeIf { it.isNotBlank() }
    }

    /** Once: an install that already sent plain http keeps doing so to that same host. */
    private suspend fun migrateCleartext() {
        if (getKv(NightscoutKeys.CLEARTEXT_MIGRATED) == "1") return
        val now = clock()
        url()?.let(::cleartextHostOf)?.let { putKv(NightscoutKeys.CLEARTEXT_HOST, it, now) }
        putKv(NightscoutKeys.CLEARTEXT_MIGRATED, "1", now)
    }

    suspend fun enabled(): Boolean = getKv(NightscoutKeys.ENABLED) == "1"

    suspend fun hasSecret(): Boolean = secret() != null

    /** Unreadable counts as absent: a restore brings the wrapped blob but not its Keystore key. */
    private suspend fun secret(): String? {
        val stored = try {
            tokens.get(NightscoutKeys.SECRET_ID)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "api-secret unreadable; treated as absent")
            null
        }
        return stored?.takeIf { it.isNotBlank() }
    }

    /** Blank secretInput KEEPS the stored secret: field is write-only, reads back blank. */
    suspend fun save(baseUrl: String, secretInput: String, enabled: Boolean, nowMs: Long, allowCleartext: Boolean = false) {
        val url = baseUrl.trim().trimEnd('/')
        putKv(NightscoutKeys.URL, url, nowMs)
        putKv(NightscoutKeys.ENABLED, if (enabled) "1" else "0", nowMs)
        val host = if (allowCleartext) cleartextHostOf(url) else null
        putKv(NightscoutKeys.CLEARTEXT_HOST, host.orEmpty(), nowMs)
        putKv(NightscoutKeys.CLEARTEXT_MIGRATED, "1", nowMs)
        if (secretInput.isNotBlank()) tokens.put(NightscoutKeys.SECRET_ID, normalizeApiSecret(secretInput))
    }

    suspend fun clearSecret() = tokens.remove(NightscoutKeys.SECRET_ID)

    /** Forgets the server; the switch goes off first so a pass mid-flight stops at its next row. */
    suspend fun remove(nowMs: Long) {
        putKv(NightscoutKeys.ENABLED, "0", nowMs)
        clearSecret()
        putKv(NightscoutKeys.URL, "", nowMs)
        putKv(NightscoutKeys.CLEARTEXT_HOST, "", nowMs)
        putKv(NightscoutKeys.CLEARTEXT_MIGRATED, "1", nowMs)
        putKv(NightscoutKeys.LAST_SENT, "", nowMs)
    }

    private companion object {
        const val TAG = "NightscoutConfig"
    }
}
