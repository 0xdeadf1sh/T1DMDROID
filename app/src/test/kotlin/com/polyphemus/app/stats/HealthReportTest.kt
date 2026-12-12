package com.polyphemus.app.stats

import com.polyphemus.core.model.IntakeStatus
import com.polyphemus.core.model.MealIntakeRow
import com.polyphemus.core.model.MealMacros
import com.polyphemus.core.model.Measurement
import com.polyphemus.core.model.MeasurementType
import com.polyphemus.core.model.Medication
import com.polyphemus.core.model.MedicationIntake
import com.polyphemus.core.model.MedicationSchedule
import com.polyphemus.core.model.Trackers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import com.polyphemus.feature.health.R as HealthR

class HealthReportTest {

    private val utc = ZoneId.of("UTC")
    private val dayMs = 86_400_000L
    private val fromDay = 20_000L
    private val toDay = 20_002L
    private val fromMs = fromDay * dayMs
    private val toMs = (toDay + 1) * dayMs - 1
    private fun at(day: Long, hour: Int) = day * dayMs + hour * 3_600_000L

    private fun m(type: MeasurementType, ts: Long, v: Double, v2: Double? = null) =
        Measurement(0, type.key, ts, 0, v, v2, null, "manual", 0L)

    private fun build(
        sections: Set<String>,
        types: List<MeasurementType> = emptyList(),
        rows: List<Measurement> = emptyList(),
        heightCm: Double? = null,
        meds: List<Medication> = emptyList(),
        intakes: List<MedicationIntake> = emptyList(),
        meals: List<MealIntakeRow> = emptyList(),
        steps: Map<Long, Double> = emptyMap(),
        nowMs: Long = toMs + 1,
    ) = buildHealthReport(
        fromDay, toDay, fromMs, toMs, nowMs, utc, sections, null, types, rows, emptyMap(), heightCm,
        meds, intakes, meals, steps,
    )

    @Test
    fun `a summary is count, min, max, mean, first and last`() {
        assertEquals(SeriesSummary(4, 1.0, 9.0, 4.0, 3.0, 1.0), summarize(listOf(3.0, 9.0, Double.NaN, 3.0, 1.0)))
        assertNull(summarize(emptyList()))
        assertNull(summarize(listOf(Double.NaN)))
    }

    @Test
    fun `blood pressure is two series, systolic then diastolic`() {
        val r = build(
            setOf("blood_pressure"),
            listOf(MeasurementType.BLOOD_PRESSURE),
            listOf(m(MeasurementType.BLOOD_PRESSURE, at(fromDay, 8), 120.0, 80.0), m(MeasurementType.BLOOD_PRESSURE, at(toDay, 8), 130.0, 84.0)),
        )
        val s = r.measures.single().series
        assertEquals(listOf(HealthR.string.health_systolic, HealthR.string.health_diastolic), s.map { it.labelRes })
        assertEquals(SeriesSummary(2, 120.0, 130.0, 125.0, 120.0, 130.0), s[0].summary)
        assertEquals(SeriesSummary(2, 80.0, 84.0, 82.0, 80.0, 84.0), s[1].summary)
        assertEquals("mmHg", s[0].unit)
    }

    @Test
    fun `only ticked sections with rows in range are kept`() {
        val rows = listOf(
            m(MeasurementType.WEIGHT, at(fromDay - 1, 8), 70.0),
            m(MeasurementType.WEIGHT, at(fromDay, 8), 71.0),
            m(MeasurementType.SLEEP, at(fromDay, 1), 420.0),
            m(MeasurementType.PULSE, at(toDay + 1, 8), 60.0),
        )
        val r = build(setOf("weight", "pulse"), listOf(MeasurementType.WEIGHT, MeasurementType.PULSE), rows)
        assertEquals(listOf("weight"), r.measures.map { it.key })
        assertEquals(1, r.measures.single().series.single().summary!!.count)
        assertTrue(build(emptySet(), listOf(MeasurementType.WEIGHT), rows).isEmpty)
    }

    @Test
    fun `sleep prints in hours and weight brings bmi`() {
        val r = build(
            setOf("weight", "sleep"),
            listOf(MeasurementType.WEIGHT, MeasurementType.SLEEP),
            listOf(m(MeasurementType.WEIGHT, at(fromDay, 8), 80.0), m(MeasurementType.SLEEP, at(fromDay, 0), 450.0)),
            heightCm = 200.0,
        )
        assertEquals(listOf("weight", "bmi", "sleep"), r.measures.map { it.key })
        assertEquals(20.0, r.measures[1].series.single().summary!!.last, 1e-9)
        assertEquals(7.5, r.measures[2].series.single().summary!!.last, 1e-9)
    }

    private fun med(id: Long, times: List<Int>, active: Boolean = true) = Medication(
        id = id, clientId = "m$id", name = "Med $id", dose = "5 mg", note = null,
        schedule = MedicationSchedule.of(times, MedicationSchedule.EVERY_DAY), active = active, remind = true,
        scheduleFromMs = 0L, createdAtMs = 0L, updatedAtMs = 0L,
    )

    private fun intake(med: Long, scheduled: Long?, at: Long, status: String = IntakeStatus.TAKEN) =
        MedicationIntake(0, "i$at", med, scheduled, at, 0, status, null, 0L)

    @Test
    fun `medications count taken against scheduled, as needed counts taken alone`() {
        val daily = med(1, listOf(8 * 60))
        val prn = med(2, emptyList())
        val archived = med(3, listOf(9 * 60), active = false)
        val intakes = listOf(
            intake(1, at(fromDay, 8), at(fromDay, 8)),
            intake(1, at(fromDay + 1, 8), at(fromDay + 1, 9)),
            intake(1, at(toDay, 8), at(toDay, 8), IntakeStatus.SKIPPED),
            intake(2, null, at(fromDay, 14)),
            intake(2, null, at(toDay + 1, 14)),
        )
        val r = build(setOf(ReportSections.MEDICATIONS), meds = listOf(daily, prn, archived), intakes = intakes)
        assertEquals(listOf("Med 1", "Med 2"), r.meds.map { it.name })
        assertEquals(2, r.meds[0].taken)
        assertEquals(3, r.meds[0].scheduled)
        assertEquals(1, r.meds[1].taken)
        assertNull(r.meds[1].scheduled)
    }

    @Test
    fun `slots after now are not scheduled yet`() {
        val r = build(
            setOf(ReportSections.MEDICATIONS),
            meds = listOf(med(1, listOf(8 * 60))),
            intakes = listOf(intake(1, at(fromDay, 8), at(fromDay, 8))),
            nowMs = at(fromDay + 1, 12),
        )
        assertEquals(2, r.meds.single().scheduled)
    }

    @Test
    fun `meals average per day and a macro only over days every meal carried it`() {
        val meals = listOf(
            MealIntakeRow(at(fromDay, 8), 0, 40.0, MealMacros(proteinG = 20.0)),
            MealIntakeRow(at(fromDay, 13), 0, 60.0, MealMacros(proteinG = 30.0)),
            MealIntakeRow(at(toDay, 8), 0, 50.0, MealMacros()),
            MealIntakeRow(at(toDay, 13), 0, 10.0, MealMacros(proteinG = 5.0)),
            MealIntakeRow(at(toDay + 1, 8), 0, 999.0, MealMacros()),
        )
        val r = build(setOf(ReportSections.MEALS), meals = meals).meals!!
        assertEquals(2, r.days)
        assertEquals(80.0, r.carbsG, 1e-9)
        assertEquals(DayMean(50.0, 1), r.proteinG)
        assertNull(r.fatG)
    }

    @Test
    fun `steps average over days in range that hold a count`() {
        val r = build(setOf(ReportSections.STEPS), steps = mapOf(fromDay - 1 to 9_000.0, fromDay to 4_000.0, toDay to 6_000.0))
        assertEquals(DayMean(5_000.0, 2), r.steps)
        assertNull(build(emptySet(), steps = mapOf(fromDay to 1.0)).steps)
    }

    @Test
    fun `the picker offers a tracker only while it is on, steps only while recorded`() {
        assertEquals(listOf("glucose", "weight", "meals"), reportSections(setOf("weight"), recordSteps = false))
        assertEquals(
            listOf("glucose", "weight", "medications", "meals", "steps"),
            reportSections(setOf("weight", Trackers.MEDICATIONS), recordSteps = true),
        )
    }
}
