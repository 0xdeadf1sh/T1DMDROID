package com.polyphemus.sync

import com.polyphemus.core.common.PolyphemusDispatchers
import com.polyphemus.core.model.UiText
import com.polyphemus.data.db.OutboxDao
import com.polyphemus.data.db.OutboxEntity
import com.polyphemus.data.db.OutboxKind
import com.polyphemus.data.db.OutboxState
import com.polyphemus.data.db.NS_ENTRY_DEDUP_PREFIX
import com.polyphemus.data.db.SampleEntity
import com.polyphemus.sync.nightscout.NightscoutClient
import com.polyphemus.sync.nightscout.NightscoutCleartextRefusedException
import com.polyphemus.sync.nightscout.NightscoutDisabledException
import com.polyphemus.sync.nightscout.NightscoutOfflineException
import com.polyphemus.sync.nightscout.NsEntryDto
import com.polyphemus.sync.nightscout.NsJson
import com.polyphemus.sync.nightscout.toNsEntry
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import timber.log.Timber

data class DrainResult(
    val sent: Int = 0,
    val dropped: Int = 0,
    val retried: Int = 0,
    val evicted: Int = 0,
    val remaining: Int = 0,
    /** The bridge never stands the queue down, so without this its failures are invisible. */
    val nightscoutError: UiText? = null,
)

/** drainOnce: evict, then one FIFO pass to the Nightscout bridge. */
class QueueDrainer(
    private val dao: OutboxDao,
    private val sampleAt: suspend (Long) -> SampleEntity?,
    private val dispatchers: PolyphemusDispatchers,
    private val config: DrainConfig = DrainConfig(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: () -> Double = Math::random,
    /** Null means no bridge, and a queued row is dropped rather than retried. */
    private val nightscout: NightscoutClient? = null,
    /** Tenths of mg/dL per minute. */
    private val trendAt: suspend (Long) -> Int? = { null },
    /** True: no pass runs, so nothing is sent, backed off or evicted. */
    private val offline: suspend () -> Boolean = { false },
) {
    private val mutex = Mutex()

    /** Both bounds, oldest first; returns rows evicted. */
    suspend fun evict(nowMs: Long = clock()): Int = withContext(dispatchers.io) {
        val rows = dao.evictionRows()
        val ageCut = nowMs - config.maxAgeMs
        val (expired, survivors) = rows.partition { it.createdAtMs < ageCut }
        val overflow = (survivors.size - config.maxQueueSize).coerceAtLeast(0)
        val toDelete = expired.map { it.id } + survivors.take(overflow).map { it.id }
        if (toDelete.isNotEmpty()) dao.deleteAll(toDelete)
        toDelete.size
    }

    /** Waits out a pass in flight, so no queued row reaches the host after this returns. */
    suspend fun purgeNightscout(): Int = mutex.withLock {
        withContext(dispatchers.io) { dao.deleteByKind(OutboxKind.NIGHTSCOUT) }
    }

    suspend fun drainOnce(): DrainResult = mutex.withLock {
        withContext(dispatchers.io) {
            if (offline()) return@withContext DrainResult(remaining = dao.count())
            // Empty queue is the steady state; the four table ops below all no-op over it.
            if (dao.count() == 0) return@withContext DrainResult()
            // Bumps attempts: a row that died mid-POST reaches alreadyPosted in any later pass.
            dao.resetState(OutboxState.INFLIGHT, OutboxState.PENDING)
            val evicted = evict(clock())
            val now = clock()
            drain(dao.dueBatch(OutboxState.PENDING, now, config.batchLimit), now)
                .copy(evicted = evicted, remaining = dao.count())
        }
    }

    /** An unreachable host ends the pass; the rest of the batch keeps its place. */
    private suspend fun drain(batch: List<OutboxEntity>, now: Long): DrainResult {
        var sent = 0
        var dropped = 0
        var retried = 0
        var error: UiText? = null
        // One unreachable host must not cost a connect timeout per row; batch is FIFO.
        var unreachable = false
        var requests = 0
        val bridge = nightscout

        loop@ for (group in groups(batch)) {
            // A third party is owed no burst; the rest keeps its place for the next pass.
            if (requests >= REQUESTS_PER_PASS) break@loop
            // Claim before the wire: a tail row stays PENDING within the undo window.
            val claimed = group.filter { dao.claim(it.id, OutboxState.PENDING, OutboxState.INFLIGHT) == 1 }
            if (claimed.isEmpty()) continue@loop
            val (request, vanished) = resolveGroup(claimed)
            for (row in vanished) { dao.delete(row.id); dropped++ }
            val rows = claimed - vanished.toSet()
            if (request == null) continue@loop
            if (unreachable) { rows.forEach { reschedule(it, now); retried++ }; continue@loop }

            // Replay: /api/v1 has no idempotency key, so a lost ack would double-count.
            if (rows.any { it.attempts > 0 } && bridge != null) {
                val already = runCatching { bridge.alreadyPosted(request) }.getOrDefault(false)
                if (already) {
                    Timber.tag(TAG).i("bridge group of %d already present; not re-posting", rows.size)
                    rows.forEach { dao.delete(it.id); sent++ }
                    continue@loop
                }
            }

            requests++
            val response = try {
                bridge?.execute(request) ?: throw NightscoutDisabledException()
            } catch (e: NightscoutDisabledException) {
                // Switched off while the row sat queued; nothing will ever send it.
                rows.forEach { dao.delete(it.id); dropped++ }
                continue@loop
            } catch (e: NightscoutOfflineException) {
                // Switched on mid-pass: released untouched, no attempt counted.
                rows.forEach { dao.claim(it.id, OutboxState.INFLIGHT, OutboxState.PENDING) }
                break@loop
            } catch (e: NightscoutCleartextRefusedException) {
                rows.forEach { reschedule(it, now); retried++ }
                error = UiText.res(R.string.sync_cleartext_refused)
                unreachable = true
                continue@loop
            } catch (e: Exception) {
                rows.forEach { reschedule(it, now); retried++ }
                error = UiText.raw(e.javaClass.simpleName)
                unreachable = true
                continue@loop
            }
            when {
                response.ok -> rows.forEach { dao.delete(it.id); sent++ }
                response.authError -> {
                    rows.forEach { reschedule(it, now); retried++ }
                    error = UiText.res(R.string.sync_http_secret, response.code)
                }
                response.permanentClientError -> {
                    Timber.tag(TAG).w("dropping %d row(s): HTTP %d", rows.size, response.code)
                    rows.forEach { dao.delete(it.id); dropped++ }
                    error = UiText.res(R.string.sync_http, response.code)
                }
                else -> {
                    rows.forEach { reschedule(it, now); retried++ }
                    error = UiText.res(R.string.sync_http, response.code)
                }
            }
        }
        return DrainResult(sent = sent, dropped = dropped, retried = retried, nightscoutError = error)
    }

    /** BG markers ride one entries array; a treatment stays alone, its guard is per-row. */
    private fun groups(batch: List<OutboxEntity>): List<List<OutboxEntity>> {
        val (entries, rest) = batch.partition { it.dedupKey.startsWith(NS_ENTRY_DEDUP_PREFIX) }
        return entries.chunked(ENTRY_CHUNK) + rest.map { listOf(it) }
    }

    /** The group's one request, plus the rows whose slot vanished and which the caller drops. */
    private suspend fun resolveGroup(rows: List<OutboxEntity>): Pair<SyncRequest?, List<OutboxEntity>> {
        if (!rows[0].dedupKey.startsWith(NS_ENTRY_DEDUP_PREFIX)) {
            val request = resolve(rows[0])
            return if (request == null) null to rows else request to emptyList()
        }
        val vanished = mutableListOf<OutboxEntity>()
        val entries = mutableListOf<NsEntryDto>()
        for (row in rows) {
            val entry = resolveEntry(row)
            if (entry == null) vanished += row else entries += entry
        }
        if (entries.isEmpty()) return null to vanished
        val body = NsJson.encodeToString(entries).toByteArray()
        return SyncRequest("POST", "/api/v1/entries", body) to vanished
    }

    private suspend fun reschedule(row: OutboxEntity, now: Long) {
        val next = now + Backoff.delayMs(config, row.attempts, random())
        dao.reschedule(row.id, OutboxState.PENDING, row.attempts + 1, next)
    }

    private fun resolve(row: OutboxEntity): SyncRequest? = runCatching {
        NsJson.decodeFromString<OutboxRequest>(String(row.payload, Charsets.UTF_8)).toSyncRequest()
    }.getOrNull()

    /** A dirty marker, resolved now; a slot with no BG yields null and the row drops. */
    private suspend fun resolveEntry(row: OutboxEntity): NsEntryDto? {
        val ts = row.dedupKey.removePrefix(NS_ENTRY_DEDUP_PREFIX).toLongOrNull() ?: return null
        return sampleAt(ts)?.toNsEntry(trendAt(ts))
    }

    private companion object {
        const val TAG = "QueueDrainer"

        /** BG readings per entries POST; 25 is ~2 h of the five-minute grid. */
        const val ENTRY_CHUNK = 25

        /** Requests per pass. At a 60 s pass that is 2/min, so 50 readings/min at most. */
        const val REQUESTS_PER_PASS = 2
    }
}
