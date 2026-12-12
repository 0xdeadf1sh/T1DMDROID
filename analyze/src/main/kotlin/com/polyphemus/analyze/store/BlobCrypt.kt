package com.polyphemus.analyze.store

import java.io.File
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** AES-256-GCM, data key wrapped by [sealer]; blob = IV, ciphertext, tag; AAD = the blob's name. */
class BlobCrypt(private val keyFile: File, private val sealer: Sealer) {
    @Volatile private var key: SecretKeySpec? = null

    @Synchronized
    private fun key(create: Boolean): SecretKeySpec? {
        key?.let { return it }
        val raw = when {
            keyFile.isFile -> sealer.open(keyFile.readBytes())
            !create -> return null
            else -> ByteArray(KEY_BYTES).also {
                SecureRandom().nextBytes(it)
                writeAtomic(keyFile, sealer.seal(it))
            }
        }
        return try {
            SecretKeySpec(raw, "AES").also { key = it }
        } finally {
            raw.fill(0)
        }
    }

    fun seal(name: String, plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.ENCRYPT_MODE, key(create = true))
        c.updateAAD(name.toByteArray())
        val iv = c.iv
        check(iv.size == IV_BYTES)
        return iv + c.doFinal(plain)
    }

    /** [KeyLostException] when no data key exists or the blob fails its tag. */
    fun open(name: String, blob: ByteArray): ByteArray {
        if (blob.size <= IV_BYTES + TAG_BITS / 8) throw KeyLostException("blob too short")
        val k = key(create = false) ?: throw KeyLostException("no data key")
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(TAG_BITS, blob, 0, IV_BYTES))
        c.updateAAD(name.toByteArray())
        return try {
            c.doFinal(blob, IV_BYTES, blob.size - IV_BYTES)
        } catch (e: AEADBadTagException) {
            throw KeyLostException("blob does not open")
        }
    }

    @Synchronized
    fun destroy() {
        key = null
        keyFile.delete()
        sealer.destroy()
    }

    companion object {
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val KEY_BYTES = 32
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128

        fun writeAtomic(f: File, bytes: ByteArray) {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.outputStream().use { o ->
                o.write(bytes)
                o.fd.sync()
            }
            if (!tmp.renameTo(f)) {
                tmp.delete()
                error("rename ${f.name}")
            }
        }
    }
}
