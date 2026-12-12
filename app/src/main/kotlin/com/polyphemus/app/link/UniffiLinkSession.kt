package com.polyphemus.app.link

import com.polyphemus.link.crypto.SasCode
import com.polyphemus.link.crypto.SealedFrame
import com.polyphemus.link.crypto.LinkCryptoSnapshot
import com.polyphemus.link.crypto.LinkKeyMaterial
import com.polyphemus.link.crypto.LinkSession
import com.polyphemus.link.crypto.LinkSessionFactory
import com.polyphemus.link.crypto.LinkSessionState
import com.polyphemus.link.crypto.sasWords
import java.security.MessageDigest
import uniffi.polyphemus_core.LinkSession as RustLinkSession

/** :link port over Rust's RustLinkSession, in :app since :link can't depend on :core:native. */
class UniffiLinkSession internal constructor(
    private val rust: RustLinkSession,
    established: Boolean,
) : LinkSession {

    override var state: LinkSessionState =
        if (established) LinkSessionState.LIVE else LinkSessionState.UNPAIRED
        private set

    /** Display only; Rust's session holds the authoritative counters. */
    private var lastSendSeq: Long = 0L
    private var lastRecvSeq: Long = 0L

    override val epoch: Int
        get() = runCatching { rust.epoch().toInt() }.getOrDefault(0)

    override fun startHandshake(): ByteArray {
        // reset mints a fresh ephemeral X25519 keypair.
        rust.reset()
        state = LinkSessionState.AWAIT_PEER
        return rust.publicKey()
    }

    override fun acceptPeer(peerPublic: ByteArray) {
        rust.acceptPeer(peerPublic) // ECDH + HKDF; the epoch-0 keys exist from here
        state = LinkSessionState.AWAIT_SAS
    }

    override fun sas(): SasCode {
        val digits = rust.sas()
        return SasCode(digits = digits, words = sasWords(digits))
    }

    override fun confirm() {
        check(state == LinkSessionState.AWAIT_SAS) { "confirm requires AWAIT_SAS, was $state" }
        state = LinkSessionState.LIVE
    }

    override fun seal(plaintext: ByteArray): SealedFrame {
        check(state == LinkSessionState.LIVE) { "seal requires a LIVE session, was $state" }
        val frame = rust.seal(plaintext, EMPTY_AAD)
        val seq = seqOf(frame)
        lastSendSeq = seq
        return SealedFrame(seq = seq, frame = frame)
    }

    override fun open(frame: ByteArray): ByteArray {
        check(state == LinkSessionState.LIVE) { "open requires a LIVE session, was $state" }
        val pt = rust.open(frame, EMPTY_AAD)
        lastRecvSeq = seqOf(frame)
        return pt
    }

    override fun rotate(): ByteArray = startHandshake()

    override fun reset() {
        rust.reset()
        state = LinkSessionState.UNPAIRED
        lastSendSeq = 0L
        lastRecvSeq = 0L
    }

    override fun exportState(): LinkKeyMaterial? =
        runCatching { LinkKeyMaterial(rust.exportState()) }.getOrNull()

    override fun snapshot(): LinkCryptoSnapshot = LinkCryptoSnapshot(
        state = state,
        epoch = epoch,
        keyFingerprint = runCatching { fingerprint(rust.publicKey()) }.getOrNull(),
        // Rust's counters survive restore; locals cover only pre-LIVE handshake, where these Err.
        sendSeq = runCatching { rust.sendSeq().toLong() }.getOrDefault(lastSendSeq),
        recvSeq = runCatching { rust.recvMin().toLong() }.getOrDefault(lastRecvSeq),
        sas = if (state == LinkSessionState.AWAIT_SAS) runCatching { sas() }.getOrNull() else null,
    )

    private companion object {
        val EMPTY_AAD = ByteArray(0)

        /** seq is the u64le at offset 5 of the authoritative record (§6.1). */
        fun seqOf(frame: ByteArray): Long {
            var v = 0L
            for (i in 0 until 8) v = v or ((frame[5 + i].toLong() and 0xFF) shl (i * 8))
            return v
        }

        fun fingerprint(publicKey: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(publicKey).copyOf(4).joinToString(":") { "%02x".format(it) }
    }
}

/** burnedCeiling ignored: restore burns the nonce window itself; undecodable blob re-pairs. */
class UniffiLinkSessionFactory : LinkSessionFactory {
    override fun fresh(): LinkSession = UniffiLinkSession(RustLinkSession(), established = false)

    override fun resume(material: LinkKeyMaterial?, burnedCeiling: Long): LinkSession {
        val bytes = material?.bytes ?: return fresh()
        return runCatching { UniffiLinkSession(RustLinkSession.restore(bytes), established = true) }
            .getOrElse { fresh() }
    }
}
