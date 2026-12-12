package com.polyphemus.analyze.store

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** Only an absent key or a failed GCM tag counts as lost; every other failure is retryable. */
class SealerTest {
    private class FakeSource : KeySource {
        var stored: SecretKey? = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
        var fail: Exception? = null
        override fun contains(): Boolean {
            fail?.let { throw it }
            return stored != null
        }
        override fun key(): SecretKey? {
            fail?.let { throw it }
            return stored
        }
        override fun create(): SecretKey = SecretKeySpec(ByteArray(32) { 9 }, "AES").also { stored = it }
        override fun delete() {
            stored = null
        }
    }

    private val plain = ByteArray(100) { (it * 7).toByte() }

    private inline fun <reified E : Exception> throws(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            assertTrue("got ${e.javaClass.simpleName}", e is E)
            return
        }
        fail("nothing thrown")
    }

    @Test
    fun `a sealed blob opens under the same key`() {
        val s = KeystoreSealer(FakeSource())
        val blob = s.seal(plain)
        assertArrayEquals(plain, s.open(blob))
        assertTrue(s.hasKey())
    }

    @Test
    fun `an absent key is lost`() {
        val src = FakeSource()
        val s = KeystoreSealer(src)
        val blob = s.seal(plain)
        src.stored = null
        assertFalse(s.hasKey())
        throws<KeyLostException> { s.open(blob) }
    }

    @Test
    fun `a failed tag is lost`() {
        val s = KeystoreSealer(FakeSource())
        val blob = s.seal(plain)
        blob[blob.size - 1] = (blob[blob.size - 1].toInt() xor 1).toByte()
        throws<KeyLostException> { s.open(blob) }
        throws<KeyLostException> { s.open(ByteArray(20)) }
    }

    @Test
    fun `any other Keystore failure is retryable and loses nothing`() {
        val src = FakeSource()
        val s = KeystoreSealer(src)
        val blob = s.seal(plain)
        for (e in listOf(KeyStoreException("system error"), UnrecoverableKeyException("busy"), ProviderException("keystore2"))) {
            src.fail = e
            throws<KeystoreUnavailableException> { s.open(blob) }
            throws<KeystoreUnavailableException> { s.hasKey() }
            throws<KeystoreUnavailableException> { s.seal(plain) }
        }
        src.fail = null
        assertArrayEquals(plain, s.open(blob))
    }
}
