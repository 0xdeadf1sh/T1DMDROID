package com.polyphemus.data

import com.polyphemus.data.db.OutboxKind

/** The append-only outbox seam; [PolyphemusRepository] is the production binding. */
interface OutboxSink {
    /** dedupKey unique -> IGNORE; returns row id, -1 if deduped. notBeforeMs 0 = eligible now. */
    suspend fun enqueue(
        kind: OutboxKind,
        dedupKey: String,
        payload: ByteArray,
        nowMs: Long,
        notBeforeMs: Long = 0L,
    ): Long
}
