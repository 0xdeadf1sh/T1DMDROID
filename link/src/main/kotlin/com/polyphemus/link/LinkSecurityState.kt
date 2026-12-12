package com.polyphemus.link

import com.polyphemus.core.model.UiText
import com.polyphemus.link.crypto.SasCode
import com.polyphemus.link.crypto.LinkSessionState

/** Safe to display: truncated fingerprint, counters, SAS — never key bytes. */
data class LinkSecurityState(
    val phase: LinkPhase = LinkPhase.UNPAIRED,
    /** STATUS device_id, 16 hex digits; null until a pairing has read it. */
    val deviceId: String? = null,
    val deviceName: String? = null,
    val bonded: Boolean = false,
    /** The peripheral takes records 0x02–0x05 and the MTU carries them. */
    val extended: Boolean = false,

    val sessionState: LinkSessionState = LinkSessionState.UNPAIRED,
    val epoch: Int = 0,

    /** First 4 bytes of SHA-256 over the phone's X25519 public key. */
    val keyFingerprint: String? = null,
    /** The next seq to seal; after a restore, the persisted ceiling. */
    val sendSeq: Long = 0,
    /** Receive-nonce counter, on the peripheral→phone ACK path. */
    val recvSeq: Long = 0,
    /** Null unless awaiting confirmation. */
    val sas: SasCode? = null,

    val lastPushMs: Long? = null,
    val lastAckSeq: Long? = null,
    val lowPowerSuspended: Boolean = false,

    /** dBm; null when disconnected or not yet sampled. */
    val rssiDbm: Int? = null,

    val lastError: UiText? = null,
) {
    val canConfirmSas: Boolean get() = phase == LinkPhase.AWAIT_SAS
    val canRotate: Boolean get() = phase == LinkPhase.LIVE || phase == LinkPhase.SUSPENDED_LOW_POWER
    val canReset: Boolean get() = phase != LinkPhase.UNPAIRED
}

/** The radio + orchestration lifecycle; [LinkSessionState] tracks the key state. */
enum class LinkPhase {
    UNPAIRED,
    SCANNING,
    CONNECTING,
    DISCOVERING,
    /** HELLO sent, awaiting HELLO_ACK. */
    HANDSHAKE,
    AWAIT_SAS,
    LIVE,
    SUSPENDED_LOW_POWER,
    RECONNECTING,
    /** Requires a manual re-pair. */
    ERROR,
}
