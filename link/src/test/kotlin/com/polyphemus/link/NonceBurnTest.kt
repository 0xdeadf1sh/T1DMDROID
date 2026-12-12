package com.polyphemus.link

import com.polyphemus.link.crypto.InMemoryNonceStore
import com.polyphemus.link.crypto.LoopbackLinkSession
import com.polyphemus.link.crypto.LoopbackLinkSessionFactory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NonceBurnTest {

    @Test fun `resume seals strictly above the persisted ceiling`() {
        val ceiling = 1000L
        val session = LoopbackLinkSessionFactory(burnMargin = 256L).resume(material = null, burnedCeiling = ceiling)
                as LoopbackLinkSession
        session.startHandshake()
        session.acceptPeer(ByteArray(32) { 7 })
        session.confirm()
        val seq = session.seal("x".encodeToByteArray()).seq
        assertTrue("first resumed seq ($seq) must exceed the persisted ceiling + margin", seq > ceiling + 256L)
    }

    @Test fun `nonce store ceiling is monotonic`() = runTest {
        val store = InMemoryNonceStore()
        store.recordCeiling(0, 5)
        store.recordCeiling(0, 3) // stale checkpoint must not lower it
        store.recordCeiling(0, 9)
        assertEquals(9L, store.loadCeiling(0))
        store.clear()
        assertEquals(0L, store.loadCeiling(0))
    }
}
