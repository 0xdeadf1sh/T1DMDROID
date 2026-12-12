package com.polyphemus.link

import com.polyphemus.link.proto.LinkDisplay
import com.polyphemus.link.proto.LinkForecast
import com.polyphemus.link.proto.LinkHistory
import com.polyphemus.link.proto.LinkPush
import com.polyphemus.link.proto.LinkStats

/** Null means nothing worth pushing yet; DeviceLink fills status.lowPowerSuspending itself. */
fun interface LinkGlanceSource {
    suspend fun currentGlance(nowMs: Long): LinkPush?
}

/** Extended records, SPEC/link.md §5.4–§5.7; a null or thrown kind is skipped, not fatal. */
interface LinkExtendedSource {
    /** The [slots] grid slots ending at the slot holding [nowMs]. */
    suspend fun history(nowMs: Long, slots: Int): LinkHistory?

    /** The selected forecast, or a withdrawal when none is shown. */
    suspend fun forecast(): LinkForecast?

    suspend fun stats(): LinkStats?

    suspend fun display(): LinkDisplay?
}

/** True ⇒ [DeviceLink] sends one final flagged frame, then suspends the pusher. */
fun interface LowPowerProvider {
    suspend fun isLowPower(): Boolean
}

data class LinkConfig(
    val enabled: Boolean = false,
    val autoConnect: Boolean = true,
    val connectTimeoutMs: Long = 20_000L,
    val handshakeTimeoutMs: Long = 15_000L,
    val rotationSasTimeoutMs: Long = 120_000L,
    val backoffInitialMs: Long = 2_000L,
    val backoffMaxMs: Long = 5 * 60_000L,
    /** RSSI and the STATUS liveness read (SPEC/link.md §7, at most 15 s). */
    val pollMs: Long = 15_000L,
    /** Informational: the FGS 5-min grid tick drives [LinkHub.tick]. */
    val pushIntervalMs: Long = 300_000L,
    val statsIntervalMs: Long = 60 * 60_000L,
)
