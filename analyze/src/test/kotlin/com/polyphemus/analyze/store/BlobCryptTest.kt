package com.polyphemus.analyze.store

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

class BlobCryptTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeSource : KeySource {
        var stored: SecretKey? = null
        override fun contains() = stored != null
        override fun key() = stored
        override fun create(): SecretKey = SecretKeySpec(ByteArray(32) { 3 }, "AES").also { stored = it }
        override fun delete() {
            stored = null
        }
    }

    private val plain = ByteArray(5000) { (it * 13).toByte() }

    private fun lost(block: () -> Unit) {
        try {
            block()
        } catch (e: KeyLostException) {
            return
        }
        fail("not lost")
    }

    @Test
    fun `a blob opens under its own name and data key, from a fresh instance too`() {
        val src = FakeSource()
        val key = tmp.root.resolve("key")
        val blob = BlobCrypt(key, KeystoreSealer(src)).seal("a.img", plain)
        assertFalse(blob.copyOfRange(12, 40).contentEquals(plain.copyOfRange(0, 28)))
        assertArrayEquals(plain, BlobCrypt(key, KeystoreSealer(src)).open("a.img", blob))
    }

    @Test
    fun `a blob renamed or altered does not open`() {
        val c = BlobCrypt(tmp.root.resolve("key"), KeystoreSealer(FakeSource()))
        val blob = c.seal("a.img", plain)
        lost { c.open("b.img", blob) }
        lost { c.open("a.img", blob.copyOf().also { it[20] = (it[20] + 1).toByte() }) }
    }

    @Test
    fun `without a data key nothing opens and destroy removes it`() {
        val key = tmp.root.resolve("key")
        val src = FakeSource()
        val c = BlobCrypt(key, KeystoreSealer(src))
        val blob = c.seal("a", plain)
        assertTrue(key.isFile)
        c.destroy()
        assertFalse(key.isFile)
        lost { c.open("a", blob) }
        lost { BlobCrypt(key, KeystoreSealer(src)).open("a", blob) }
    }
}
