package com.polyphemus.feature.stats

import com.polyphemus.core.model.IntakeStatus
import com.polyphemus.core.model.MeasureUnits
import com.polyphemus.core.model.Measurement
import com.polyphemus.core.model.MeasurementType
import com.polyphemus.core.model.Medication
import com.polyphemus.core.model.MedicationIntake
import com.polyphemus.core.model.MedicationSchedule
import com.polyphemus.core.model.StatSample
import com.polyphemus.core.model.TargetRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class CorrelationTest {

    private val day0 = 20_513L // 2026-03-01
    private val day0Ms = day0 * 86_400_000L
    private val hour = 3_600_000L

    private fun series(vararg v: Double) = v.withIndex().associate { (i, x) -> i.toLong() to x }

    @Test fun pearsonKnownAnswers() {
        assertEquals(0.5, pearson(listOf(1.0, 2.0, 3.0), listOf(1.0, 3.0, 2.0))!!, 1e-12)
        val x = (1..14).map { it.toDouble() }
        val swapped = listOf(2, 1, 4, 3, 6, 5, 8, 7, 10, 9, 12, 11, 14, 13).map { it.toDouble() }
        assertEquals(63.0 / 65.0, pearson(x, swapped)!!, 1e-12)
        assertEquals(1.0, pearson(x, x.map { 2 * it + 1 })!!, 1e-12)
        assertEquals(-1.0, pearson(x, x.map { -it })!!, 1e-12)
    }

    @Test fun constantSeriesGivesNoRNeverNaN() {
        val x = (1..20).map { it.toDouble() }
        assertNull(pearson(x, List(20) { 5.1 }))
        assertNull(pearson(List(20) { 0.3 }, x))
        val c = correlate(series(*x.toDoubleArray()), series(*DoubleArray(20) { 7.0 }), 0, 0, 19)
        assertEquals(20, c.n)
        assertNull(c.r)
        assertTrue(c.constant)
        assertEquals(0, c.needed)
    }

    @Test fun rIsWithheldBelowFourteenPairs() {
        val short = correlate(series(*DoubleArray(13) { (it * 7 % 11).toDouble() }), series(*DoubleArray(13) { (it * 5 % 13).toDouble() }), 0, 0, 30)
        assertEquals(13, short.n)
        assertNull(short.r)
        assertEquals(1, short.needed)
        assertFalse(short.constant)
        val full = correlate(series(*DoubleArray(14) { (it * 7 % 11).toDouble() }), series(*DoubleArray(14) { (it * 5 % 13).toDouble() }), 0, 0, 30)
        assertEquals(14, full.n)
        assertNotNull(full.r)
        assertEquals(0, full.needed)
    }

    @Test fun lagPairsYesterdaysXWithTodaysY() {
        val x = (0L..30L).associateWith { (it * 7 % 11).toDouble() }
        val y = (1L..31L).associateWith { 2 * x.getValue(it - 1) + 3 }
        val lagged = correlate(x, y, 1, 1, 31)
        assertEquals(31, lagged.n)
        assertEquals(1.0, lagged.r!!, 1e-12)
        assertEquals(1L, lagged.days.first())
        assertEquals(x.getValue(0), lagged.x.first(), 0.0)
        assertTrue(correlate(x, y, 0, 1, 31).r!! < 0.99)
    }

    @Test fun windowStartReadsTheDayBeforeForTheLag() {
        val x = mapOf(9L to 1.0)
        val y = mapOf(10L to 2.0)
        assertEquals(1, correlate(x, y, 1, 10, 10).n)
        assertEquals(0, correlate(x, y, 0, 10, 10).n)
    }

    @Test fun dayBucketingFollowsEachRowsOwnOffset() {
        // 23:30Z at UTC+1 is 00:30 the next day; 00:30Z at UTC-5 is 19:30 the day before.
        val rows = listOf(
            DayValue(day0Ms + 23 * hour + 30 * 60_000L, 60, 10.0),
            DayValue(day0Ms + 24 * hour + 30 * 60_000L, -300, 20.0),
            DayValue(day0Ms + 12 * hour, 0, 30.0),
        )
        assertEquals(mapOf(day0 + 1 to 10.0, day0 to 25.0), dailyMean(rows))
        assertEquals(mapOf(day0 + 1 to 10.0, day0 to 50.0), dailySum(rows))
    }

    @Test fun sleepCountsOnItsWakeDayInHours() {
        val bed = day0Ms + 22 * hour // 23:00 local at UTC+1
        val row = Measurement(1, "sleep", bed, 60, 480.0, null, null, "manual", 0L)
        assertEquals(mapOf(day0 + 1 to 8.0), dailyMeasurement(MeasurementType.SLEEP, listOf(row), MeasureUnits.HOURS))
    }

    @Test fun caffeineSumsAndWeightAverages() {
        fun m(type: String, h: Long, v: Double) = Measurement(0, type, day0Ms + h * hour, 0, v, null, null, "manual", 0L)
        val rows = listOf(m("caffeine", 8, 80.0), m("caffeine", 14, 120.0), m("weight", 7, 70.0), m("weight", 20, 71.0))
        assertEquals(mapOf(day0 to 200.0), dailyMeasurement(MeasurementType.CAFFEINE, rows, MeasureUnits.MG))
        assertEquals(mapOf(day0 to 70.5), dailyMeasurement(MeasurementType.WEIGHT, rows, MeasureUnits.KG))
    }

    @Test fun glucoseUsesMeasuredReadingsAndAnInclusiveRange() {
        fun s(h: Long, bg: Double) = StatSample(day0Ms + h * hour, 0, bg, null, null, null, null, null)
        val (mean, share) = dailyGlucose(listOf(s(1, 70.0), s(2, 180.0), s(3, 181.0), s(4, 69.0), s(5, 0.0)), TargetRange(70, 180))
        assertEquals(125.0, mean.getValue(day0), 1e-12)
        assertEquals(50.0, share.getValue(day0), 1e-12)
    }

    @Test fun adherenceIsTakenOverScheduledPerDay() {
        val zone = ZoneId.of("UTC")
        val med = Medication(7, "c", "m", null, null, MedicationSchedule.of(listOf(8 * 60, 20 * 60), 0x7F), true, true, 0L, 0L, 0L)
        val taken = MedicationIntake(1, "i", 7, day0Ms + 8 * hour, day0Ms + 8 * hour, 0, IntakeStatus.TAKEN, null, 0L)
        val skipped = taken.copy(id = 2, scheduledMs = day0Ms + 20 * hour, status = IntakeStatus.SKIPPED)
        assertEquals(mapOf(day0 to 50.0, day0 + 1 to 0.0), dailyAdherence(listOf(med), listOf(taken, skipped), zone, day0, day0 + 1))
        assertTrue(dailyAdherence(listOf(med.copy(active = false)), listOf(taken), zone, day0, day0).isEmpty())
    }
}
