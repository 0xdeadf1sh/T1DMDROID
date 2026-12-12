package com.polyphemus.feature.health

import com.polyphemus.core.model.MeasureUnits
import com.polyphemus.core.model.Measurement
import com.polyphemus.core.model.MeasurementSource
import com.polyphemus.core.model.MeasurementType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class HealthEntryTest {

    private val zone = ZoneId.of("Europe/Berlin")
    private val now = 1_782_900_000_000L
    private fun draft() = EntryDraft.now(now, zone)

    private fun ok(r: EntryResult) = r as EntryResult.Ok

    @Test
    fun `a weight in pounds is stored in kilograms`() {
        val r = ok(parseEntry(MeasurementType.WEIGHT, MeasureUnits.LB, draft().copy(primary = "154,3"), zone, now))
        assertEquals(154.3 * MeasureUnits.KG_PER_LB, r.value, 1e-9)
        assertEquals(null, r.value2)
    }

    @Test
    fun `out of range is refused with the range in the unit typed`() {
        val r = parseEntry(MeasurementType.WEIGHT, MeasureUnits.LB, draft().copy(primary = "2000"), zone, now)
        assertEquals(EntryResult.Refused(EntryProblem.RANGE, "44.1", "881.8", "lb"), r)
    }

    @Test
    fun `an empty field is incomplete, not refused`() {
        assertEquals(EntryResult.Incomplete, parseEntry(MeasurementType.WEIGHT, MeasureUnits.KG, draft(), zone, now))
        val bp = draft().copy(primary = "120")
        assertEquals(EntryResult.Incomplete, parseEntry(MeasurementType.BLOOD_PRESSURE, MeasureUnits.MMHG, bp, zone, now))
    }

    @Test
    fun `blood pressure carries an optional pulse and refuses a reversed pair`() {
        val bp = draft().copy(primary = "128", secondary = "84", pulse = "61")
        val r = ok(parseEntry(MeasurementType.BLOOD_PRESSURE, MeasureUnits.MMHG, bp, zone, now))
        assertEquals(128.0, r.value, 0.0)
        assertEquals(84.0, r.value2!!, 0.0)
        assertEquals(61.0, r.pulse!!, 0.0)
        val noPulse = ok(parseEntry(MeasurementType.BLOOD_PRESSURE, MeasureUnits.MMHG, bp.copy(pulse = " "), zone, now))
        assertEquals(null, noPulse.pulse)
        assertEquals(
            EntryResult.Refused(EntryProblem.BP_ORDER),
            parseEntry(MeasurementType.BLOOD_PRESSURE, MeasureUnits.MMHG, bp.copy(primary = "80"), zone, now),
        )
        assertEquals(
            EntryProblem.PULSE_RANGE,
            (parseEntry(MeasurementType.BLOOD_PRESSURE, MeasureUnits.MMHG, bp.copy(pulse = "600"), zone, now)
                as EntryResult.Refused).problem,
        )
    }

    @Test
    fun `sleep is stored at bedtime as minutes between the instants`() {
        val d = draft().copy(wakeDate = LocalDate.of(2026, 3, 29), bed = LocalTime.of(22, 0), wake = LocalTime.of(6, 0))
        val r = ok(parseEntry(MeasurementType.SLEEP, MeasureUnits.HOURS, d, zone, now))
        assertEquals(420.0, r.value, 0.0)
        assertEquals(MeasurementType.sleepSpan(d.wakeDate, d.wake, d.bed, zone).first, r.tsMs)
    }

    @Test
    fun `a wake time in the future is refused`() {
        val d = draft().copy(wakeDate = LocalDate.of(2030, 1, 1))
        assertEquals(EntryResult.Refused(EntryProblem.FUTURE), parseEntry(MeasurementType.SLEEP, MeasureUnits.HOURS, d, zone, now))
        val w = draft().copy(primary = "70", tsMs = now + 3_600_000L)
        assertEquals(EntryResult.Refused(EntryProblem.FUTURE), parseEntry(MeasurementType.WEIGHT, MeasureUnits.KG, w, zone, now))
    }

    @Test
    fun `alcohol from volume and ABV wins over the grams field`() {
        val d = draft().copy(primary = "99", volumeMl = "500", abvPct = "5")
        val r = ok(parseEntry(MeasurementType.ALCOHOL, MeasureUnits.GRAMS, d, zone, now))
        assertEquals(MeasurementType.ethanolGrams(500.0, 5.0), r.value, 1e-9)
        val grams = ok(parseEntry(MeasurementType.ALCOHOL, MeasureUnits.GRAMS, d.copy(abvPct = ""), zone, now))
        assertEquals(99.0, grams.value, 0.0)
        val bad = parseEntry(MeasurementType.ALCOHOL, MeasureUnits.GRAMS, d.copy(abvPct = "140"), zone, now)
        assertEquals(EntryProblem.ABV_RANGE, (bad as EntryResult.Refused).problem)
    }

    @Test
    fun `HbA1c typed in mmol per mol is stored as a percentage`() {
        val r = ok(parseEntry(MeasurementType.HBA1C, MeasureUnits.HBA1C_IFCC, draft().copy(primary = "53"), zone, now))
        assertEquals(7.0, r.value, 0.01)
    }

    @Test
    fun `a stored row prefills the form and parses back to itself`() {
        val row = Measurement(9, "sleep", now - 9 * 3_600_000L, 120, 465.0, null, "x", MeasurementSource.MANUAL, now)
        val d = EntryDraft.of(row, MeasurementType.SLEEP, MeasureUnits.HOURS, zone)
        val r = ok(parseEntry(MeasurementType.SLEEP, MeasureUnits.HOURS, d, zone, now))
        assertEquals(row.tsMs, r.tsMs)
        assertEquals(465.0, r.value, 0.0)
        assertEquals("x", r.note)
        val bp = Measurement(3, "blood_pressure", now - 60_000L, 120, 121.0, 79.0, null, MeasurementSource.MANUAL, now)
        val back = ok(parseEntry(MeasurementType.BLOOD_PRESSURE, MeasureUnits.MMHG, EntryDraft.of(bp, MeasurementType.BLOOD_PRESSURE, MeasureUnits.MMHG, zone), zone, now))
        assertEquals(121.0 to 79.0, back.value to back.value2)
    }

    @Test
    fun `a camera row is deletable but not editable, and marks the source column`() {
        val cam = Measurement(1, "pulse", now, 0, 62.0, null, null, MeasurementSource.CAMERA, now)
        val man = cam.copy(id = 2, source = MeasurementSource.MANUAL)
        assertFalse(editable(cam))
        assertTrue(editable(man))
        assertTrue(showsSource(listOf(man, cam)))
        assertFalse(showsSource(listOf(man)))
    }

    @Test
    fun `a pair formats as systolic over diastolic`() {
        val bp = Measurement(1, "blood_pressure", now, 0, 128.0, 84.0, null, MeasurementSource.MANUAL, now)
        assertEquals("128/84", formatValue(bp, MeasureUnits.MMHG))
    }

    @Test
    fun `BMI points follow each weight and are withheld without a height`() {
        val w = listOf(
            Measurement(1, "weight", 1_000L, 0, 70.0, null, null, MeasurementSource.MANUAL, 0L),
            Measurement(2, "weight", 2_000L, 0, 77.0, null, null, MeasurementSource.MANUAL, 0L),
        )
        assertTrue(bmiPoints(w, null).isEmpty())
        val pts = bmiPoints(w, 175.0)
        assertEquals(listOf(1_000L, 2_000L), pts.map { it.first })
        assertEquals(22.857, pts[0].second, 1e-3)
    }

    @Test
    fun `body trends come from measurements, BMI only with a user-set height`() {
        val rows = listOf(
            Measurement(1, "weight", 1_000L, 0, 70.0, null, null, MeasurementSource.MANUAL, 0L),
            Measurement(2, "weight", 2_000L, 0, 77.0, null, null, MeasurementSource.MANUAL, 0L),
            Measurement(3, "blood_pressure", 2_000L, 0, 128.0, 84.0, null, MeasurementSource.MANUAL, 0L),
        )
        val types = listOf(MeasurementType.WEIGHT, MeasurementType.BLOOD_PRESSURE)
        assertEquals(listOf("weight", "blood_pressure"), measurementTrendsOf(types, rows, emptyMap(), null, null).map { it.key })
        val withHeight = measurementTrendsOf(types, rows, mapOf("weight" to "lb"), 175.0, null)
        assertEquals(listOf("weight", "bmi", "blood_pressure"), withHeight.map { it.key })
        assertEquals("169.8 lb", withHeight[0].latest)
        assertEquals("25.1", withHeight[1].latest)
        assertEquals(listOf(2_000L to 84.0), withHeight[2].second)
        assertEquals(listOf("weight", "bmi"), measurementTrendsOf(types, rows.take(2), emptyMap(), 175.0, 1_500L).map { it.key })
        assertEquals(1, measurementTrendsOf(types, rows, emptyMap(), 175.0, 1_500L)[0].points.size)
    }

    @Test
    fun `age buckets`() {
        assertEquals(0 to 0L, ageOf(now - 30_000L, now))
        assertEquals(1 to 5L, ageOf(now - 5 * 60_000L, now))
        assertEquals(2 to 47L, ageOf(now - 47 * 3_600_000L, now))
        assertEquals(3 to 2L, ageOf(now - 49 * 3_600_000L, now))
        assertEquals(0 to 0L, ageOf(now + 60_000L, now))
    }
}
