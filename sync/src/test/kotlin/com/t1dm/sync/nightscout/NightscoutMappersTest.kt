package com.t1dm.sync.nightscout

import com.t1dm.data.db.DoseKind
import com.t1dm.data.db.LoggedDoseEntity
import com.t1dm.data.db.LoggedMealEntity
import com.t1dm.core.model.ReadingFlag
import com.t1dm.core.model.ReadingProvenance
import com.t1dm.data.db.SampleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.encodeToString

class NightscoutMappersTest {

    /** Fail closed: sgv claims sensor signal; the host has no route to take a record back out. */
    @Test
    fun `a promoted reconstruction is never bridged`() {
        val recon = sample(112).copy(bgProvenance = ReadingProvenance.RECONSTRUCTED)
        assertNull("a reconstruction must not reach the bridge", recon.toNsEntry(null))
        assertEquals(112, sample(112).toNsEntry(null)?.sgv)
    }

    @Test
    fun `a gap-fill is never bridged`() {
        val fill = sample(112).copy(bgProvenance = ReadingProvenance.INTERPOLATED)
        assertNull("a gap-fill must not reach the bridge", fill.toNsEntry(null))
    }

    @Test
    fun `a warm-up reading is never bridged`() {
        val warmup = sample(112).copy(bgFlag = ReadingFlag.WARMUP)
        assertNull("a warm-up reading must not reach the bridge", warmup.toNsEntry(null))
    }

    @Test
    fun `a sample with no provenance is never bridged`() {
        assertNull(sample(112).copy(bgProvenance = null).toNsEntry(null))
        assertNull(sample(112).copy(bgFlag = null).toNsEntry(null))
    }

    private fun sample(bg: Int?, ts: Long = 1_787_000_000_000L, tz: Int = 180) = SampleEntity(
        ts = ts,
        tzOffsetMin = tz,
        bgMgdl = bg,
        bgSource = "src",
        bgProvenance = bg?.let { ReadingProvenance.MEASURED },
        bgFlag = bg?.let { ReadingFlag.NORMAL },
        steps = 42,
        mood = 3,
        hr = null,
        sleep = null,
        exercise = 12.5,
        updatedAt = ts,
    )

    /** Trend is TENTHS of mg/dL per minute; read as whole units, every reading double-arrows. */
    @Test
    fun `direction cuts at tenths, not whole units`() {
        assertEquals("Flat", nsDirection(0))
        assertEquals("Flat", nsDirection(9))
        assertEquals("FortyFiveUp", nsDirection(10))
        assertEquals("SingleUp", nsDirection(20))
        assertEquals("DoubleUp", nsDirection(30))
        assertEquals("DoubleUp", nsDirection(120))
        assertEquals("Flat", nsDirection(-9))
        assertEquals("FortyFiveDown", nsDirection(-10))
        assertEquals("SingleDown", nsDirection(-20))
        assertEquals("DoubleDown", nsDirection(-30))
    }

    @Test
    fun `null trend yields no direction, not Flat`() {
        assertNull(nsDirection(null))
        assertNull(sample(120).toNsEntry(null)?.direction)
    }

    @Test
    fun `bg crosses in mg per dL unconverted`() {
        val e = sample(137).toNsEntry(15)!!
        assertEquals(137, e.sgv)
        assertEquals(1_787_000_000_000L, e.date)
        assertEquals("sgv", e.type)
        assertEquals("FortyFiveUp", e.direction)
        assertEquals(180, e.utcOffset)
    }

    @Test
    fun `slot without bg yields no entry`() {
        assertNull(sample(null).toNsEntry(10))
    }

    /** The grid is the phone's own quantisation; the host is told when the reading was taken. */
    @Test
    fun `the unsnapped instant crosses, not the grid slot`() {
        val e = sample(137).copy(bgMeasuredAtMs = 1_787_000_137_000L).toNsEntry(null)!!
        assertEquals(1_787_000_137_000L, e.date)
        assertEquals("2026-08-17T23:55:37+03:00", e.dateString)
    }

    /** No idempotency key on /api/v1/entries: equal dates are what a re-post would collide on. */
    @Test
    fun `two readings contesting one slot do not share a date`() {
        val first = sample(142).copy(bgMeasuredAtMs = 1_787_000_020_000L).toNsEntry(null)!!
        val second = sample(138).copy(bgMeasuredAtMs = 1_787_000_130_000L).toNsEntry(null)!!
        assertEquals("the grid puts both in one slot", sample(142).ts, sample(138).ts)
        assertTrue("the bridged copies must not collide", first.date != second.date)
    }

    @Test
    fun `a pre-v30 sample falls back to its grid slot`() {
        val e = sample(137).toNsEntry(null)!!
        assertEquals(1_787_000_000_000L, e.date)
        assertEquals(nsIso(1_787_000_000_000L, 180), e.dateString)
    }

    /** exercise is carb-EQUIVALENT, sign-opposite a meal: in a carb field it reads as food. */
    @Test
    fun `entry carries bg only, never exercise or steps`() {
        val json = NsJson.encodeToString(NsEntryDto.serializer(), sample(100).toNsEntry(0)!!)
        assertTrue(json.contains("\"sgv\":100"))
        assertTrue("exercise leaked into the entry", !json.contains("12.5"))
        assertTrue("steps leaked into the entry", !json.contains("42"))
        assertTrue("carbs field on an entry", !json.contains("carbs"))
    }

    @Test
    fun `iso keeps the phone's own offset`() {
        assertEquals("2026-08-17T23:53:20+03:00", nsIso(1_787_000_000_000L, 180))
        assertEquals("2026-08-17T20:53:20Z", nsIso(1_787_000_000_000L, 0))
    }

    private fun meal(grams: Double, note: String? = null) = LoggedMealEntity(
        clientId = "cid-meal-1",
        tsMs = 1_787_000_000_000L,
        grams = grams,
        gi = 55.0,
        k = 2.0,
        theta = 20.0,
        durationMin = 180.0,
        customCurve = null,
        tzOffsetMin = 180,
        note = note,
        updatedAt = 1_787_000_000_000L,
    )

    private fun dose(kind: DoseKind, units: Double) = LoggedDoseEntity(
        clientId = "cid-dose-1",
        tsMs = 1_787_000_000_000L,
        kind = kind,
        units = units,
        durationMin = 300.0,
        k = null,
        theta = null,
        kaPerHour = if (kind == DoseKind.BASAL) 0.4 else null,
        kePerHour = if (kind == DoseKind.BASAL) 0.12 else null,
        customCurve = null,
        tzOffsetMin = 180,
        note = null,
        updatedAt = 1_787_000_000_000L,
    )

    @Test
    fun `meal becomes a carb correction in grams`() {
        val t = meal(45.0).toNsTreatment()
        assertEquals(NsEventType.CARBS, t.eventType)
        assertEquals(45.0, t.carbs!!, 0.0)
        assertNull(t.insulin)
        assertTrue(t.notes!!.contains("cid-meal-1"))
    }

    @Test
    fun `bolus becomes a correction bolus in units`() {
        val t = dose(DoseKind.BOLUS, 6.5).toNsTreatment()!!
        assertEquals(NsEventType.BOLUS, t.eventType)
        assertEquals(6.5, t.insulin!!, 0.0)
        assertNull(t.carbs)
    }

    /** A T1DM basal is units DELIVERED, Nightscout's a RATE with a duration — no mapping between them
     *  without a factor-of-duration error. */
    @Test
    fun `basal is declined, not guessed at`() {
        assertNull(dose(DoseKind.BASAL, 22.0).toNsTreatment())
    }

    @Test
    fun `an unedited treatment carries its log instant`() {
        val logged = SLOT + 12_345L
        val t = dose(DoseKind.BOLUS, 6.5)
            .copy(tsMs = SLOT, loggedAtMs = logged, updatedAt = logged).toNsTreatment()!!
        assertEquals(nsIso(logged, 180), t.created_at)
    }

    /** A backdate is the point of the edit; the edit instant is when the user noticed. */
    @Test
    fun `an edited treatment carries its slot, not the edit instant`() {
        val logged = SLOT + 12_345L
        val editedAt = SLOT + 20 * 60_000L
        val movedTo = SLOT - 30 * 60_000L
        val t = dose(DoseKind.BOLUS, 6.5)
            .copy(tsMs = movedTo, loggedAtMs = logged, updatedAt = editedAt).toNsTreatment()!!
        assertEquals(nsIso(movedTo + 12_345L, 180), t.created_at)
        assertNotEquals(nsIso(editedAt, 180), t.created_at)
    }

    @Test
    fun `meal and bolus edited into one slot keep distinct created_at`() {
        val editedAt = SLOT + 20 * 60_000L
        val m = meal(40.0).copy(tsMs = SLOT, loggedAtMs = SLOT + 5_000L, updatedAt = editedAt)
        val d = dose(DoseKind.BOLUS, 6.0)
            .copy(tsMs = SLOT, loggedAtMs = SLOT - 30 * 60_000L + 40_000L, updatedAt = editedAt)
        assertNotEquals(m.toNsTreatment().created_at, d.toNsTreatment()!!.created_at)
    }

    @Test
    fun `client id survives with and without a user note`() {
        assertEquals("cid", noteWithClientId(null, "cid"))
        assertEquals("cid", noteWithClientId("  ", "cid"))
        assertEquals("pizza [cid]", noteWithClientId("pizza", "cid"))
        assertEquals("cid", clientIdMarker(noteWithClientId(null, "cid")))
        assertEquals("cid", clientIdMarker(noteWithClientId("pizza", "cid")))
        assertNull(clientIdMarker(null))
        assertNull(clientIdMarker("  "))
    }

    @Test
    fun `a meal's protein, fat and kcal never reach the treatment`() {
        val plain = meal(45.0)
        val withMacros = plain.copy(proteinG = 30.0, fatG = 12.0, kcal = 420.0)
        assertEquals(plain.toNsTreatment(), withMacros.toNsTreatment())
        val json = NsJson.encodeToString(listOf(withMacros.toNsTreatment()))
        assertTrue(json, listOf("protein", "fat", "kcal").none { json.contains(it) })
    }

    private companion object {
        /** On the five-minute grid. */
        const val SLOT = 1_787_057_700_000L
    }
}
