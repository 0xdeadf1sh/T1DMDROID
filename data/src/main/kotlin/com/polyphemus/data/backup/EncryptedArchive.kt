package com.polyphemus.data.backup

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Argon2id cost. Every header carries it, so a later build can raise it and read old files. */
data class KdfParams(val memoryKib: Int, val iterations: Int, val parallelism: Int) {
    companion object {
        val DEFAULT = KdfParams(memoryKib = 64 * 1024, iterations = 3, parallelism = 1)
    }
}

/** The Argon2id output with the salt and cost that made it. One salt per passphrase. */
class BackupKey(val key: ByteArray, val salt: ByteArray, val params: KdfParams)

/** The check value disagrees: the key is not the one the file was written with. */
class WrongPassphraseException : IOException("wrong backup passphrase")

/** Header, chunk, order or length fails authentication. Nothing from the file may be applied. */
class TamperedBackupException(message: String) : IOException(message)

/** A header version or KDF this build does not know. */
class UnsupportedBackupException(message: String) : IOException(message)

class EncryptedHeader internal constructor(
    val params: KdfParams,
    val salt: ByteArray,
    internal val noncePrefix: ByteArray,
    internal val fileNonce: ByteArray,
    internal val chunkSize: Int,
    internal val check: ByteArray,
    internal val bytes: ByteArray,
)

/** AES-256-GCM over the gzipped archive, in chunks of [CHUNK_SIZE]; see [gcm] for nonce and AAD. */
object EncryptedArchive {

    /** "T1DMENC" and a zero byte; gzip starts 1f 8b, so the two cannot be confused. */
    private val MAGIC = byteArrayOf(0x54, 0x31, 0x44, 0x4D, 0x45, 0x4E, 0x43, 0x00)
    const val VERSION = 1
    const val KDF_ARGON2ID = 1
    const val SALT_LEN = 16
    const val NONCE_PREFIX_LEN = 4
    const val FILE_NONCE_LEN = 16
    const val CHECK_LEN = 16
    const val TAG_LEN = 16
    const val CHUNK_SIZE = 64 * 1024

    /** magic 8, version, kdf, m/t/p u32 BE, salt 16, prefix 4, fileNonce 16, chunk u32, check 16 */
    const val HEADER_LEN = 8 + 1 + 1 + 12 + SALT_LEN + NONCE_PREFIX_LEN + FILE_NONCE_LEN + 4 + CHECK_LEN

    const val MAGIC_LEN = 8

    private const val MAX_MEMORY_KIB = 1024 * 1024
    private const val MAX_ITERATIONS = 64
    private const val MAX_PARALLELISM = 16
    private const val MAX_CHUNK = 16 * 1024 * 1024

    private val CHECK_LABEL = "t1dm.backup.check".toByteArray(Charsets.US_ASCII)
    private val CHUNK_LABEL = "t1dm.backup.chunk".toByteArray(Charsets.US_ASCII)

    fun isEncrypted(head: ByteArray): Boolean =
        head.size >= MAGIC_LEN && MAGIC.indices.all { head[it] == MAGIC[it] }

    fun encrypting(out: OutputStream, key: BackupKey, random: SecureRandom = SecureRandom()): EncryptingStream =
        encrypting(out, key, random, CHUNK_SIZE)

    internal fun encrypting(out: OutputStream, key: BackupKey, random: SecureRandom, chunkSize: Int): EncryptingStream {
        require(key.salt.size == SALT_LEN) { "salt must be $SALT_LEN bytes" }
        val prefix = ByteArray(NONCE_PREFIX_LEN).also(random::nextBytes)
        val fileNonce = ByteArray(FILE_NONCE_LEN).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_LEN)
            .put(MAGIC)
            .put(VERSION.toByte())
            .put(KDF_ARGON2ID.toByte())
            .putInt(key.params.memoryKib)
            .putInt(key.params.iterations)
            .putInt(key.params.parallelism)
            .put(key.salt)
            .put(prefix)
            .put(fileNonce)
            .putInt(chunkSize)
            .put(checkValue(key.key))
            .array()
        out.write(header)
        return EncryptingStream(out, chunkKey(key.key, fileNonce), prefix, header, chunkSize)
    }

    /** Never derives a key; bounds the KDF cost before anyone runs it. */
    fun readHeader(input: InputStream): EncryptedHeader {
        val bytes = ByteArray(HEADER_LEN)
        if (readFully(input, bytes) < HEADER_LEN) throw TamperedBackupException("truncated header")
        if (!isEncrypted(bytes)) throw IllegalArgumentException("not an encrypted backup")
        val b = ByteBuffer.wrap(bytes, MAGIC_LEN, HEADER_LEN - MAGIC_LEN)
        val version = b.get().toInt() and 0xff
        if (version != VERSION) throw UnsupportedBackupException("header version $version")
        val kdf = b.get().toInt() and 0xff
        if (kdf != KDF_ARGON2ID) throw UnsupportedBackupException("kdf $kdf")
        val params = KdfParams(b.int, b.int, b.int)
        val salt = ByteArray(SALT_LEN).also { b.get(it) }
        val prefix = ByteArray(NONCE_PREFIX_LEN).also { b.get(it) }
        val fileNonce = ByteArray(FILE_NONCE_LEN).also { b.get(it) }
        val chunk = b.int
        val check = ByteArray(CHECK_LEN).also { b.get(it) }
        if (params.memoryKib !in 8..MAX_MEMORY_KIB || params.iterations !in 1..MAX_ITERATIONS ||
            params.parallelism !in 1..MAX_PARALLELISM || chunk !in 1..MAX_CHUNK
        ) {
            throw TamperedBackupException("header parameters out of range")
        }
        return EncryptedHeader(params, salt, prefix, fileNonce, chunk, check, bytes)
    }

    /** Writes plaintext to [out] as it goes; the caller applies it only if this returns. */
    fun decrypt(input: InputStream, out: OutputStream, keyFor: (EncryptedHeader) -> ByteArray) {
        val header = readHeader(input)
        val master = keyFor(header)
        if (!MessageDigest.isEqual(checkValue(master), header.check)) throw WrongPassphraseException()
        val key = chunkKey(master, header.fileNonce)
        val full = header.chunkSize + TAG_LEN
        var cur = readChunk(input, full)
        var index = 0L
        while (true) {
            if (cur.size < TAG_LEN) throw TamperedBackupException("truncated at chunk $index")
            val next = if (cur.size < full) null else readChunk(input, full)
            val last = next == null || next.isEmpty()
            val plain = try {
                gcm(Cipher.DECRYPT_MODE, key, header.noncePrefix, index, last, header.bytes, cur)
            } catch (e: GeneralSecurityException) {
                throw TamperedBackupException("chunk $index failed authentication")
            }
            out.write(plain)
            if (last) return
            cur = next!!
            index++
        }
    }

    /** Nonce = prefix || index (u64 BE). AAD = header (chunk 0 only) || index (u64 BE) || final. */
    internal fun gcm(
        mode: Int,
        key: SecretKeySpec,
        prefix: ByteArray,
        index: Long,
        last: Boolean,
        header: ByteArray,
        data: ByteArray,
    ): ByteArray {
        val nonce = ByteBuffer.allocate(NONCE_PREFIX_LEN + 8).put(prefix).putLong(index).array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(mode, key, GCMParameterSpec(TAG_LEN * 8, nonce))
        if (index == 0L) cipher.updateAAD(header)
        cipher.updateAAD(ByteBuffer.allocate(9).putLong(index).put(if (last) 1 else 0).array())
        return cipher.doFinal(data)
    }

    private fun checkValue(master: ByteArray): ByteArray = hmac(master, CHECK_LABEL).copyOf(CHECK_LEN)

    // Per-file key: 4-byte random prefixes under one passphrase key collide within ~2^16 files.
    private fun chunkKey(master: ByteArray, fileNonce: ByteArray): SecretKeySpec =
        SecretKeySpec(hmac(master, CHUNK_LABEL + fileNonce), "AES")

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }

    private fun readChunk(input: InputStream, max: Int): ByteArray {
        val buf = ByteArray(max)
        val n = readFully(input, buf)
        return if (n == max) buf else buf.copyOf(n)
    }

    private fun readFully(input: InputStream, buf: ByteArray): Int {
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }
}

/** [finish] seals the final chunk; without it the file reads as truncated. Never closes [out]. */
class EncryptingStream internal constructor(
    private val out: OutputStream,
    private val key: SecretKeySpec,
    private val prefix: ByteArray,
    private val header: ByteArray,
    chunkSize: Int,
) : OutputStream() {
    private val buf = ByteArray(chunkSize)
    private var fill = 0
    private var index = 0L
    private var finished = false

    override fun write(b: Int) {
        write(byteArrayOf(b.toByte()), 0, 1)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (finished) throw IOException("stream finished")
        var o = off
        var left = len
        while (left > 0) {
            // A full buffer is sealed only once more data proves it is not the last.
            if (fill == buf.size) seal(last = false)
            val n = minOf(left, buf.size - fill)
            System.arraycopy(b, o, buf, fill, n)
            fill += n
            o += n
            left -= n
        }
    }

    fun finish() {
        if (finished) return
        seal(last = true)
        finished = true
        out.flush()
    }

    override fun flush() = out.flush()

    override fun close() = finish()

    private fun seal(last: Boolean) {
        out.write(EncryptedArchive.gcm(Cipher.ENCRYPT_MODE, key, prefix, index, last, header, buf.copyOf(fill)))
        fill = 0
        index++
    }
}
