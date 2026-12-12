package com.polyphemus.link

import com.polyphemus.link.crypto.LoopbackLinkSession
import com.polyphemus.link.crypto.LoopbackLinkSessionFactory
import com.polyphemus.link.crypto.LinkSessionState
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkHandshakeTest {

    private fun paired(): Pair<LoopbackLinkSession, LoopbackLinkSession> {
        val phone = LoopbackLinkSessionFactory().fresh() as LoopbackLinkSession
        val link = LoopbackLinkSessionFactory().fresh() as LoopbackLinkSession
        val pubP = phone.startHandshake()
        val pubW = link.startHandshake()
        phone.acceptPeer(pubW)
        link.acceptPeer(pubP)
        return phone to link
    }

    @Test fun `both sides derive the same SAS`() {
        val (phone, link) = paired()
        assertEquals(LinkSessionState.AWAIT_SAS, phone.state)
        assertEquals(phone.sas().digits, link.sas().digits)
        assertEquals(6, phone.sas().digits.length)
    }

    @Test fun `a different peer yields a different SAS`() {
        val (phone, _) = paired()
        val (phone2, _) = paired()
        assertNotEquals(phone.sas().digits, phone2.sas().digits)
    }

    @Test fun `sealed push round-trips through the peripheral and the seq advances`() {
        val (phone, link) = paired()
        phone.confirm(); link.confirm()
        val pt = "falling to ~96".encodeToByteArray()
        val f1 = phone.seal(pt)
        val f2 = phone.seal(pt)
        assertTrue("nonce counter must advance", f2.seq > f1.seq)
        assertArrayEquals(pt, link.emulatorOpenPush(f1.frame))
        assertArrayEquals(pt, link.emulatorOpenPush(f2.frame))
    }

    @Test fun `a tampered push fails authentication`() {
        val (phone, link) = paired()
        phone.confirm(); link.confirm()
        val f = phone.seal("hello".encodeToByteArray())
        // Flip the last byte: the GCM tag.
        val tampered = f.frame.clone().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertThrows(IllegalArgumentException::class.java) { link.emulatorOpenPush(tampered) }
    }

    @Test fun `seal before confirm is refused`() {
        val (phone, _) = paired()
        assertThrows(IllegalStateException::class.java) { phone.seal(ByteArray(4)) }
    }

    @Test fun `rotate bumps the epoch and forces a new handshake`() {
        val (phone, _) = paired()
        phone.confirm()
        val e0 = phone.epoch
        phone.rotate()
        assertEquals(e0 + 1, phone.epoch)
        assertEquals(LinkSessionState.AWAIT_PEER, phone.state)
    }
}
