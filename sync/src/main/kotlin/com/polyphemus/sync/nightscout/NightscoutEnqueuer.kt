package com.polyphemus.sync.nightscout

import com.polyphemus.data.OutboxSink
import com.polyphemus.data.db.LoggedDoseEntity
import com.polyphemus.data.db.LoggedMealEntity
import com.polyphemus.data.db.NS_ENTRY_DEDUP_PREFIX
import com.polyphemus.data.db.NS_TREATMENT_DEDUP_PREFIX
import com.polyphemus.data.db.OutboxKind
import com.polyphemus.sync.OutboxRequest
import kotlinx.serialization.encodeToString

/** Deterministic on `client_id`: an undo can name the row after the enqueue rowid is forgotten. */
fun nsTreatmentDedupKey(clientId: String): String = "$NS_TREATMENT_DEDUP_PREFIX$clientId"

/** Doesn't check the bridge is configured; a row for a bridge later switched off drops at drain. */
class NightscoutEnqueuer(private val repo: OutboxSink) {

    /** EMPTY payload: drainer resolves `sample`/trend at drain, coalescing writes. */
    suspend fun enqueueEntry(gridTsMs: Long, nowMs: Long): Long = repo.enqueue(
        kind = OutboxKind.NIGHTSCOUT,
        dedupKey = "$NS_ENTRY_DEDUP_PREFIX$gridTsMs",
        payload = ByteArray(0),
        nowMs = nowMs,
    )

    /** `holdMs` is the withdrawal window: an undo inside it recalls the copy unsent. */
    suspend fun enqueueMeal(meal: LoggedMealEntity, nowMs: Long, holdMs: Long = 0L): Long =
        enqueueTreatment(meal.clientId, listOf(meal.toNsTreatment()), nowMs, holdMs)

    /** Returns -1 for a BASAL dose, which this bridge does not carry. */
    suspend fun enqueueDose(dose: LoggedDoseEntity, nowMs: Long, holdMs: Long = 0L): Long {
        val treatment = dose.toNsTreatment() ?: return -1L
        return enqueueTreatment(dose.clientId, listOf(treatment), nowMs, holdMs)
    }

    private suspend fun enqueueTreatment(
        clientId: String,
        treatments: List<NsTreatmentDto>,
        nowMs: Long,
        holdMs: Long,
    ): Long = repo.enqueue(
        kind = OutboxKind.NIGHTSCOUT,
        dedupKey = nsTreatmentDedupKey(clientId),
        payload = NsJson.encodeToString(
            OutboxRequest("POST", "/api/v1/treatments", NsJson.encodeToString(treatments)),
        ).toByteArray(Charsets.UTF_8),
        nowMs = nowMs,
        notBeforeMs = if (holdMs > 0L) nowMs + holdMs else 0L,
    )
}
