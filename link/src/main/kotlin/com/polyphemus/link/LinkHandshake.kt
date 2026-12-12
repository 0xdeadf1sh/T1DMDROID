package com.polyphemus.link

import com.polyphemus.link.crypto.SasCode
import com.polyphemus.link.crypto.LinkSession
import com.polyphemus.link.proto.ControlFrame
import com.polyphemus.link.proto.KexFrame

/** SAS-authenticated X25519: CONFIRM is gated on the human comparison, LIVE only on CONFIRM_ACK. */
object LinkHandshake {

    fun hello(session: LinkSession): KexFrame.Hello =
        KexFrame.Hello(epoch = session.epoch, publicKey = session.startHandshake())

    /** Throws on an epoch mismatch; the handshake fails, SPEC/link.md §3. */
    fun onHelloAck(session: LinkSession, ack: ControlFrame.HelloAck): SasCode {
        require(ack.epoch == session.epoch) { "HELLO_ACK epoch ${ack.epoch} != ${session.epoch}" }
        session.acceptPeer(ack.publicKey)
        return session.sas()
    }

    /** Does NOT promote the keys; that waits for [onConfirmAck]. */
    fun confirm(session: LinkSession): KexFrame.Confirm =
        KexFrame.Confirm(epoch = session.epoch, ok = true)

    /** False on a rejected confirmation: the peripheral's user refused or never answered. */
    fun onConfirmAck(session: LinkSession, ack: ControlFrame.ConfirmAck): Boolean {
        if (!ack.ok || ack.epoch != session.epoch) return false
        session.confirm()
        return true
    }
}
