package com.polyphemus.analyze.store

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The sealing key is definitely absent, or the blob fails its GCM tag: the key set is unusable. */
class KeyLostException(message: String) : Exception(message)

/** Any other Keystore failure: nothing is known lost, and the operation can be retried. */
class KeystoreUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Encrypts a small blob at rest; [open] returns plaintext the caller must zero after use. */
interface Sealer {
    fun seal(plain: ByteArray): ByteArray

    /** Never creates a key; [KeyLostException] only for an absent key or a failed tag. */
    fun open(sealed: ByteArray): ByteArray

    /** False only when the key is definitely absent; other failures throw. */
    fun hasKey(): Boolean = true

    fun destroy()
}

/** Where [KeystoreSealer] keeps its key: the Android Keystore in the app, a fake in tests. */
interface KeySource {
    fun contains(): Boolean
    fun key(): SecretKey?
    fun create(): SecretKey
    fun delete()
}

/** AES-256-GCM under a non-exportable Keystore key; blob = 12-byte IV, ciphertext, tag. */
class KeystoreSealer(private val source: KeySource) : Sealer {
    constructor(alias: String) : this(AndroidKeySource(alias))

    override fun seal(plain: ByteArray): ByteArray {
        val key = guarded("read") { source.key() } ?: guarded("create") { source.create() }
        return guarded("seal") {
            val c = Cipher.getInstance(TRANSFORM)
            c.init(Cipher.ENCRYPT_MODE, key)
            val iv = c.iv
            require(iv.size == IV_BYTES) { "unexpected IV length ${iv.size}" }
            iv + c.doFinal(plain)
        }
    }

    override fun open(sealed: ByteArray): ByteArray {
        if (sealed.size <= IV_BYTES + TAG_BITS / 8) throw KeyLostException("sealed blob too short")
        if (!guarded("lookup") { source.contains() }) throw KeyLostException("keystore entry missing")
        val key = guarded("read") { source.key() } ?: throw KeystoreUnavailableException("keystore entry unreadable")
        return try {
            val c = Cipher.getInstance(TRANSFORM)
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
            c.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
        } catch (e: AEADBadTagException) {
            throw KeyLostException("sealed blob does not open: ${e.javaClass.simpleName}")
        } catch (e: Exception) {
            throw KeystoreUnavailableException("decrypt: ${e.javaClass.simpleName}", e)
        }
    }

    override fun hasKey(): Boolean = guarded("lookup") { source.contains() }

    override fun destroy() {
        runCatching { source.delete() }
    }

    private inline fun <T> guarded(what: String, block: () -> T): T = try {
        block()
    } catch (e: Exception) {
        throw KeystoreUnavailableException("keystore $what: ${e.javaClass.simpleName}", e)
    }

    private companion object {
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

private class AndroidKeySource(private val alias: String) : KeySource {
    private fun store(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    override fun contains(): Boolean = store().containsAlias(alias)

    override fun key(): SecretKey? = (store().getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey

    override fun create(): SecretKey {
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    override fun delete() {
        val ks = store()
        if (ks.containsAlias(alias)) ks.deleteEntry(alias)
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
    }
}
