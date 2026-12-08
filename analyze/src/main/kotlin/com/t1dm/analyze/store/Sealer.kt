package com.t1dm.analyze.store

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The sealing key is gone or the blob does not open under it: the key set must be made again. */
class KeyLostException(message: String) : Exception(message)

/** Encrypts a small blob at rest; [open] returns plaintext the caller must zero after use. */
interface Sealer {
    fun seal(plain: ByteArray): ByteArray

    /** Never creates a key; throws [KeyLostException] when the blob cannot be opened. */
    fun open(sealed: ByteArray): ByteArray

    fun hasKey(): Boolean = true

    fun destroy()
}

/** AES-256-GCM, non-exportable Android Keystore key; blob = 12-byte IV, ciphertext, tag. */
class KeystoreSealer(private val alias: String) : Sealer {
    override fun seal(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.ENCRYPT_MODE, existing() ?: create())
        val iv = c.iv
        require(iv.size == IV_BYTES) { "unexpected IV length ${iv.size}" }
        return iv + c.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        if (sealed.size <= IV_BYTES + TAG_BITS / 8) throw KeyLostException("sealed blob too short")
        val key = try {
            existing()
        } catch (e: GeneralSecurityException) {
            throw KeyLostException("keystore entry unreadable: ${e.javaClass.simpleName}")
        } ?: throw KeyLostException("keystore entry missing")
        return try {
            val c = Cipher.getInstance(TRANSFORM)
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
            c.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
        } catch (e: GeneralSecurityException) {
            throw KeyLostException("sealed blob does not open: ${e.javaClass.simpleName}")
        }
    }

    override fun hasKey(): Boolean = runCatching { existing() != null }.getOrDefault(false)

    override fun destroy() {
        runCatching {
            val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            if (ks.containsAlias(alias)) ks.deleteEntry(alias)
        }
    }

    private fun existing(): SecretKey? {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        return (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey
    }

    private fun create(): SecretKey {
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

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
