package com.polyphemus.app.backup

import com.polyphemus.data.backup.EncryptedArchive
import com.polyphemus.data.backup.WrongPassphraseException
import com.polyphemus.sync.InMemoryTokenStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

class BackupKeyStoreTest {

    // Stands in for Argon2id, which lives in the Rust core and has its own known-answer test.
    private val fakeKdf = BackupKdf { pass, salt, p ->
        MessageDigest.getInstance("SHA-256").digest(pass + salt + "${p.memoryKib}/${p.iterations}".toByteArray())
    }

    @Test
    fun `the stored key seals what the passphrase alone opens`() = runBlocking<Unit> {
        val tokens = InMemoryTokenStore()
        val store = BackupKeyStore(tokens, fakeKdf)
        store.set("correct horse")
        val key = store.current()!!
        assertTrue(tokens.get(BackupKeyStore.TOKEN_ID)!!.startsWith("1:"))

        val sealed = ByteArrayOutputStream()
        EncryptedArchive.encrypting(sealed, key).apply { write("hello".toByteArray()); finish() }

        val out = ByteArrayOutputStream()
        EncryptedArchive.decrypt(ByteArrayInputStream(sealed.toByteArray()), out) { store.keyFor("correct horse", it) }
        assertEquals("hello", out.toString(Charsets.UTF_8))

        try {
            EncryptedArchive.decrypt(ByteArrayInputStream(sealed.toByteArray()), ByteArrayOutputStream()) {
                store.keyFor("wrong horse", it)
            }
            throw AssertionError("a wrong passphrase opened the file")
        } catch (_: WrongPassphraseException) {
        }
    }

    @Test
    fun `each passphrase gets its own salt`() = runBlocking<Unit> {
        val store = BackupKeyStore(InMemoryTokenStore(), fakeKdf)
        val a = store.set("same")
        val b = store.set("same")
        assertTrue(!a.salt.contentEquals(b.salt))
        assertArrayEquals(b.key, store.current()!!.key)
    }

    @Test
    fun `cleared or garbled records read as no key`() = runBlocking<Unit> {
        val tokens = InMemoryTokenStore()
        val store = BackupKeyStore(tokens, fakeKdf)
        store.set("x")
        store.clear()
        assertNull(store.current())
        tokens.put(BackupKeyStore.TOKEN_ID, "9:garbage")
        assertNull(store.current())
    }

    @Test
    fun `composed and decomposed accents derive the same key`() {
        assertArrayEquals(BackupKeyStore.encode("café"), BackupKeyStore.encode("café"))
    }
}
