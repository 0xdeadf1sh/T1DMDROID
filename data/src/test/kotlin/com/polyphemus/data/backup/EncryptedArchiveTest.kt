package com.polyphemus.data.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import kotlin.random.Random

class EncryptedArchiveTest {

    private val chunk = 64
    private val full = chunk + EncryptedArchive.TAG_LEN
    private val key = BackupKey(ByteArray(32) { it.toByte() }, ByteArray(16) { 7 }, KdfParams.DEFAULT)
    private val otherKey = ByteArray(32) { (it + 1).toByte() }

    private fun seal(plain: ByteArray, k: BackupKey = key): ByteArray {
        val out = ByteArrayOutputStream()
        val enc = EncryptedArchive.encrypting(out, k, SecureRandom(), chunk)
        // Odd-sized writes, so chunk boundaries never line up with write boundaries.
        var i = 0
        while (i < plain.size) {
            val n = minOf(13, plain.size - i)
            enc.write(plain, i, n)
            i += n
        }
        enc.finish()
        return out.toByteArray()
    }

    private fun open(sealed: ByteArray, k: ByteArray = key.key): ByteArray {
        val out = ByteArrayOutputStream()
        EncryptedArchive.decrypt(ByteArrayInputStream(sealed), out) { k }
        return out.toByteArray()
    }

    private inline fun <reified T : Throwable> assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            assertTrue("expected ${T::class.simpleName}, got $t", t is T)
            return
        }
        throw AssertionError("expected ${T::class.simpleName}, nothing thrown")
    }

    @Test
    fun `round trip at every boundary`() {
        for (size in listOf(0, 1, chunk - 1, chunk, chunk + 1, 3 * chunk, 3 * chunk + 5)) {
            val plain = Random(size).nextBytes(size)
            val sealed = seal(plain)
            assertTrue(EncryptedArchive.isEncrypted(sealed))
            assertArrayEquals("size $size", plain, open(sealed))
        }
    }

    @Test
    fun `header records the KDF cost and salt`() {
        val h = EncryptedArchive.readHeader(ByteArrayInputStream(seal(ByteArray(10))))
        assertEquals(KdfParams.DEFAULT, h.params)
        assertArrayEquals(key.salt, h.salt)
    }

    @Test
    fun `two files under one key share the salt but not the nonce prefix or file nonce`() {
        val a = seal(ByteArray(10))
        val b = seal(ByteArray(10))
        val ha = EncryptedArchive.readHeader(ByteArrayInputStream(a))
        val hb = EncryptedArchive.readHeader(ByteArrayInputStream(b))
        assertArrayEquals(ha.salt, hb.salt)
        assertFalse(ha.fileNonce.contentEquals(hb.fileNonce))
    }

    @Test
    fun `a gzip archive is not mistaken for an encrypted one`() {
        assertFalse(EncryptedArchive.isEncrypted(byteArrayOf(0x1f, 0x8b.toByte(), 8, 0, 0, 0, 0, 0)))
    }

    @Test
    fun `wrong key is reported as a wrong passphrase`() {
        val sealed = seal(Random(1).nextBytes(200))
        assertThrows<WrongPassphraseException> { open(sealed, otherKey) }
    }

    @Test
    fun `dropping the last chunk is detected`() {
        val sealed = seal(Random(2).nextBytes(3 * chunk))
        assertThrows<TamperedBackupException> { open(sealed.copyOf(sealed.size - full)) }
    }

    @Test
    fun `cutting into a chunk is detected`() {
        val sealed = seal(Random(3).nextBytes(3 * chunk + 5))
        assertThrows<TamperedBackupException> { open(sealed.copyOf(sealed.size - 3)) }
        assertThrows<TamperedBackupException> { open(sealed.copyOf(EncryptedArchive.HEADER_LEN)) }
        assertThrows<TamperedBackupException> { open(sealed.copyOf(EncryptedArchive.HEADER_LEN - 1)) }
    }

    @Test
    fun `swapping two chunks is detected`() {
        val sealed = seal(Random(4).nextBytes(3 * chunk + 5))
        val h = EncryptedArchive.HEADER_LEN
        val swapped = sealed.copyOf()
        System.arraycopy(sealed, h + full, swapped, h + 2 * full, full)
        System.arraycopy(sealed, h + 2 * full, swapped, h + full, full)
        assertThrows<TamperedBackupException> { open(swapped) }
    }

    @Test
    fun `a flipped byte anywhere past the check value is detected`() {
        val sealed = seal(Random(5).nextBytes(2 * chunk + 9))
        val checkAt = EncryptedArchive.HEADER_LEN - EncryptedArchive.CHECK_LEN
        // Salt and KDF cost feed the key, so in real use flipping them reads as a wrong passphrase.
        val prefixAt = checkAt - 4 - EncryptedArchive.FILE_NONCE_LEN - EncryptedArchive.NONCE_PREFIX_LEN
        val positions = listOf(prefixAt, prefixAt + 4, EncryptedArchive.HEADER_LEN, sealed.size / 2, sealed.size - 1)
        for (at in positions) {
            val bad = sealed.copyOf()
            bad[at] = (bad[at].toInt() xor 0x01).toByte()
            assertThrows<TamperedBackupException> { open(bad) }
        }
    }

    @Test
    fun `a newer header version is refused as unsupported`() {
        val sealed = seal(ByteArray(10))
        sealed[EncryptedArchive.MAGIC_LEN] = 2
        assertThrows<UnsupportedBackupException> { open(sealed) }
    }

    @Test
    fun `an absurd KDF cost is refused before any key is derived`() {
        val sealed = seal(ByteArray(10))
        sealed[EncryptedArchive.MAGIC_LEN + 2] = 0x7f
        var derived = false
        assertThrows<TamperedBackupException> {
            EncryptedArchive.decrypt(ByteArrayInputStream(sealed), ByteArrayOutputStream()) { derived = true; key.key }
        }
        assertFalse(derived)
    }
}
