package com.polyphemus.data

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.polyphemus.core.common.DefaultPolyphemusDispatchers
import com.polyphemus.core.model.CurveKind
import com.polyphemus.data.db.AppDatabase
import com.polyphemus.data.db.DoseKind
import com.polyphemus.data.db.LoggedDoseEntity
import com.polyphemus.data.db.LoggedMealEntity
import com.polyphemus.data.db.NS_TREATMENT_DEDUP_PREFIX
import com.polyphemus.data.db.OutboxKind
import com.polyphemus.data.db.OutboxState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Instrumented on production BundledSQLiteDriver: inWriteTx reachable via a real driver only. */
@RunWith(AndroidJUnit4::class)
class EventMutationTest {

    private lateinit var db: AppDatabase
    private lateinit var repo: PolyphemusRepository

    private val dispatchers = DefaultPolyphemusDispatchers(io = Dispatchers.Default)

    /** On the five-minute grid, because `logLoggedDose`/`logMeal` are the snap authority. */
    private val nowMs = 1_700_000_100_000L

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        )
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        repo = PolyphemusRepository(db, dispatchers)
    }

    @After
    fun tearDown() = db.close()

    private fun meal(grams: Double = 45.0, ts: Long = nowMs) = LoggedMealEntity(
        clientId = "", tsMs = ts, grams = grams, gi = 60.0, k = 2.0, theta = 20.0,
        durationMin = 180.0, customCurve = null, tzOffsetMin = 0, note = null, updatedAt = nowMs,
        loggedAtMs = nowMs,
    )

    private fun dose(units: Double = 4.0, ts: Long = nowMs, durationMin: Double = 360.0) =
        LoggedDoseEntity(
            clientId = "", tsMs = ts, kind = DoseKind.BOLUS, units = units, durationMin = durationMin,
            k = null, theta = null, kaPerHour = null, kePerHour = null, customCurve = null,
            tzOffsetMin = 0, note = "NovoRapid", updatedAt = nowMs, loggedAtMs = nowMs,
        )

    /** Tombstone outranks the retired row at the same clock time, else a restore revives it. */
    @Test
    fun deleting_a_dose_leaves_a_tombstone_with_a_strictly_newer_stamp() = runTest {
        val row = repo.logLoggedDose(dose())
        // Deliberately the row's OWN stamp: the clock has not moved.
        val tomb = repo.tombstoneLoggedDose(row.id, nowMs)

        assertNotNull(tomb)
        assertEquals(row.clientId, tomb!!.clientId)
        assertEquals(CurveKind.INSULIN, tomb.kind)
        assertTrue(
            "the tombstone must outrank the row it retires (${tomb.updatedAt} vs ${row.updatedAt})",
            tomb.updatedAt > row.updatedAt,
        )
        assertNull("the event itself is gone", db.loggedDoseDao().byId(row.id))
        assertNotNull(db.eventTombstoneDao().byClientId(row.clientId))
    }

    /** /api/v1 has no update for a landed row; a resent edit is dropped or filed as a SECOND. */
    @Test
    fun an_edited_events_bridged_mirror_is_recalled_only_while_it_is_still_pending() = runTest {
        val row = repo.logLoggedDose(dose())
        repo.enqueue(
            OutboxKind.NIGHTSCOUT,
            "$NS_TREATMENT_DEDUP_PREFIX${row.clientId}",
            byteArrayOf(1),
            nowMs,
            nowMs,
        )

        assertTrue("a pending mirror is recallable", repo.withdrawEditedBridgedTreatment(row.clientId))
        assertFalse("and only once", repo.withdrawEditedBridgedTreatment(row.clientId))
        assertFalse(
            "an event with no mirror at all was never sent one, and is not recallable either",
            repo.withdrawEditedBridgedTreatment("no-such-client"),
        )
    }

    /** Deleting a claimed row would not unsend the POST in flight, only hide that it went. */
    @Test
    fun a_mirror_already_claimed_by_the_drainer_is_left_where_it_is() = runTest {
        val row = repo.logLoggedDose(dose())
        val key = "$NS_TREATMENT_DEDUP_PREFIX${row.clientId}"
        val id = repo.enqueue(OutboxKind.NIGHTSCOUT, key, byteArrayOf(1), nowMs, nowMs)
        db.outboxDao().claim(id, OutboxState.PENDING, OutboxState.INFLIGHT)

        assertFalse(repo.withdrawEditedBridgedTreatment(row.clientId))
        assertNotNull("and the row it could not recall is still queued", db.outboxDao().byId(id))
    }

    /** A tried mirror may have landed with its ack lost; recall plus resend would file it twice. */
    @Test
    fun a_mirror_already_tried_is_not_recallable() = runTest {
        val row = repo.logLoggedDose(dose())
        val key = "$NS_TREATMENT_DEDUP_PREFIX${row.clientId}"
        val id = repo.enqueue(OutboxKind.NIGHTSCOUT, key, byteArrayOf(1), nowMs, nowMs)
        db.outboxDao().reschedule(id, OutboxState.PENDING, 1, nowMs)

        assertFalse(repo.withdrawEditedBridgedTreatment(row.clientId))
        assertNotNull("and it is still queued", db.outboxDao().byId(id))
    }


    /** Rail's window is the LATER of pre/post-edit ends; else invalidated IOB stays wrong. */
    @Test
    fun an_edit_that_shortens_a_dose_keeps_the_original_action_end() = runTest {
        val row = repo.logLoggedDose(dose(durationMin = 360.0))
        val originalEnd = row.tsMs + 360L * 60_000L

        val edited = repo.editLoggedDose(row.copy(durationMin = 30.0), nowMs + 1_000)!!
        assertEquals(nowMs + 1_000, edited.mutatedAtMs)
        assertEquals(originalEnd, edited.mutatedActingUntilMs)
        assertEquals(
            "the rail reads the pre-edit end, not the shortened one",
            originalEnd,
            repo.editedDoseActiveUntilMs(),
        )
        assertEquals(nowMs + 1_000, repo.latestDoseMutationMs())
    }

    /** The row is gone from `logged_dose`, so the action end rides the tombstone. */
    @Test
    fun a_deleted_dose_still_reports_when_its_insulin_stops_acting() = runTest {
        val row = repo.logLoggedDose(dose(durationMin = 300.0))
        assertNull("nothing mutated yet", repo.editedDoseActiveUntilMs())

        repo.tombstoneLoggedDose(row.id, nowMs + 1_000)

        assertEquals(row.tsMs + 300L * 60_000L, repo.editedDoseActiveUntilMs())
        assertEquals(nowMs + 1_000, repo.latestDoseMutationMs())
    }

    /** The log-gap mark is pinned by when the phone was TOLD; retiming forward can't quiet it. */
    @Test
    fun retiming_a_dose_forward_cannot_move_the_log_gap_mark_later() = runTest {
        val row = repo.logLoggedDose(dose(ts = nowMs - 5 * 3_600_000L))
        val markBefore = repo.latestLoggedInsulinTs()
        assertEquals(row.tsMs, markBefore)

        repo.editLoggedDose(row.copy(tsMs = nowMs), nowMs)

        assertEquals(
            "the mark is the earlier of the claimed ts and when the phone was told",
            markBefore,
            repo.latestLoggedInsulinTs(),
        )
    }

    /** A cosmetic edit moves no curve, so it must invalidate nothing. */
    @Test
    fun a_note_only_edit_is_not_channel_affecting() = runTest {
        val row = repo.logMeal(meal())
        val edited = repo.editLoggedMeal(row.copy(note = "second helping"), nowMs + 1_000)!!
        assertEquals("second helping", edited.note)
        assertEquals(row.grams, edited.grams, 0.0)
        assertEquals(row.clientId, edited.clientId)
        assertEquals("identity survives an edit", row.id, edited.id)
    }
}
