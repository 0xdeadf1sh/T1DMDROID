package com.polyphemus.app.backup

import com.polyphemus.data.backup.BackupKey
import com.polyphemus.data.backup.EncryptedArchive
import com.polyphemus.data.backup.EncryptedHeader
import com.polyphemus.data.backup.KdfParams
import com.polyphemus.sync.TokenStore
import java.security.SecureRandom
import java.text.Normalizer
import java.util.Base64
import kotlin.coroutines.cancellation.CancellationException

fun interface BackupKdf {
    fun derive(passphrase: ByteArray, salt: ByteArray, params: KdfParams): ByteArray
}

/** The Rust core's Argon2id. */
val ARGON2ID = BackupKdf { pass, salt, p ->
    uniffi.polyphemus_core.backupArgon2id(pass, salt, p.memoryKib.toUInt(), p.iterations.toUInt(), p.parallelism.toUInt())
}

/** Keeps the derived key, never the passphrase, wrapped by the Keystore-backed [TokenStore]. */
class BackupKeyStore(
    private val tokens: TokenStore,
    private val kdf: BackupKdf = ARGON2ID,
    private val random: SecureRandom = SecureRandom(),
) {
    /** A fresh salt per passphrase; every file sealed under it shares it. Slow: run off main. */
    suspend fun set(passphrase: String, params: KdfParams = KdfParams.DEFAULT): BackupKey {
        val salt = ByteArray(EncryptedArchive.SALT_LEN).also(random::nextBytes)
        val key = BackupKey(kdf.derive(encode(passphrase), salt, params), salt, params)
        tokens.put(TOKEN_ID, pack(key))
        return key
    }

    suspend fun clear() = tokens.remove(TOKEN_ID)

    /** Null when none is stored or it no longer unwraps (Keystore key gone). */
    suspend fun current(): BackupKey? {
        val packed = try {
            tokens.get(TOKEN_ID)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return null
        return runCatching { unpack(packed) }.getOrNull()
    }

    /** With the file's own salt and cost: it may predate the current passphrase. */
    fun keyFor(passphrase: String, header: EncryptedHeader): ByteArray =
        kdf.derive(encode(passphrase), header.salt, header.params)

    companion object {
        const val TOKEN_ID = "backup.key"

        /** NFC: the same passphrase typed on another keyboard must give the same bytes. */
        fun encode(passphrase: String): ByteArray =
            Normalizer.normalize(passphrase, Normalizer.Form.NFC).toByteArray(Charsets.UTF_8)

        internal fun pack(k: BackupKey): String {
            val b64 = Base64.getEncoder()
            val p = k.params
            return "1:${p.memoryKib}:${p.iterations}:${p.parallelism}:${b64.encodeToString(k.salt)}:${b64.encodeToString(k.key)}"
        }

        internal fun unpack(s: String): BackupKey {
            val f = s.split(':')
            require(f.size == 6 && f[0] == "1") { "unknown backup key record" }
            val b64 = Base64.getDecoder()
            return BackupKey(b64.decode(f[5]), b64.decode(f[4]), KdfParams(f[1].toInt(), f[2].toInt(), f[3].toInt()))
        }
    }
}
