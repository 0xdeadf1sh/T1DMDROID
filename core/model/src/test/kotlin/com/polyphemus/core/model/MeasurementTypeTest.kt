package com.polyphemus.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class MeasurementTypeTest {

    @Test
    fun `every display unit round-trips through canonical`() {
        for (t in MeasurementType.entries) for (u in t.display + t.canonical) {
            for (v in listOf(t.range.start, (t.range.start + t.range.endInclusive) / 2, t.range.endInclusive)) {
                assertEquals("${t.key} ${u.key}", v, u.toCanonical(u.fromCanonical(v)), 1e-9)
            }
        }
    }

    @Test
    fun `the canonical unit is the identity`() {
        for (t in MeasurementType.entries) {
            assertEquals(t.key, 1.0, t.canonical.factor, 0.0)
            assertEquals(t.key, 0.0, t.canonical.offset, 0.0)
        }
    }

    @Test
    fun `keys are unique and stable`() {
        val keys = MeasurementType.entries.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(
            listOf(
                "weight", "blood_pressure", "pulse", "resting_hr", "respiration", "sleep", "temperature", "spo2",
                "ketone", "hba1c", "chol_total", "ldl", "hdl", "triglycerides", "caffeine", "alcohol",
            ),
            keys,
        )
        assertEquals(MeasurementType.SLEEP, MeasurementType.forKey("sleep"))
        assertNull(MeasurementType.forKey("glucose"))
    }

    @Test
    fun `display unit keys are unique within a type and an unknown key falls back to the default`() {
        for (t in MeasurementType.entries) assertEquals(t.key, t.display.size, t.display.map { it.key }.toSet().size)
        assertEquals(MeasureUnits.KG, MeasurementType.WEIGHT.unit("stone"))
        assertEquals(MeasureUnits.LB, MeasurementType.WEIGHT.unit("lb"))
    }

    @Test
    fun `published conversion anchors`() {
        assertEquals(220.462, MeasureUnits.LB.fromCanonical(100.0), 1e-3)
        assertEquals(98.6, MeasureUnits.FAHRENHEIT.fromCanonical(37.0), 1e-9)
        assertEquals(53.0, MeasureUnits.HBA1C_IFCC.fromCanonical(7.0), 0.01)
        assertEquals(47.54, MeasureUnits.HBA1C_IFCC.fromCanonical(6.5), 0.01)
        assertEquals(193.35, MeasureUnits.CHOL_MGDL.fromCanonical(5.0), 1e-9)
        assertEquals(177.14, MeasureUnits.TG_MGDL.fromCanonical(2.0), 1e-9)
        assertEquals(450.0, MeasureUnits.HOURS.toCanonical(7.5), 1e-9)
    }

    @Test
    fun `triglycerides and cholesterol do not share a factor`() {
        val chol = MeasurementType.CHOL_TOTAL.display.single { it.key == "mg_dl" }
        val tg = MeasurementType.TRIGLYCERIDES.display.single { it.key == "mg_dl" }
        assertEquals(MeasureUnits.CHOL_MGDL_PER_MMOL, chol.factor, 0.0)
        assertEquals(MeasureUnits.TG_MGDL_PER_MMOL, tg.factor, 0.0)
        assertEquals(MeasureUnits.CHOL_MGDL, MeasurementType.LDL.unit("mg_dl"))
        assertEquals(MeasureUnits.CHOL_MGDL, MeasurementType.HDL.unit("mg_dl"))
    }

    @Test
    fun `the range guard refuses outside and accepts the bounds`() {
        val w = MeasurementType.WEIGHT
        assertNull(w.refusal(20.0, null))
        assertNull(w.refusal(400.0, null))
        assertEquals(MeasurementRefusal.OUT_OF_RANGE, w.refusal(19.99, null))
        assertEquals(MeasurementRefusal.OUT_OF_RANGE, w.refusal(800.0, null))
        assertEquals(MeasurementRefusal.NOT_FINITE, w.refusal(Double.NaN, null))
        assertEquals(MeasurementRefusal.OUT_OF_RANGE, w.refusal(MeasureUnits.LB.toCanonical(1000.0), null))
    }

    @Test
    fun `blood pressure needs both values in range and diastolic below systolic`() {
        val bp = MeasurementType.BLOOD_PRESSURE
        assertNull(bp.refusal(120.0, 80.0))
        assertEquals(MeasurementRefusal.SECOND_MISSING, bp.refusal(120.0, null))
        assertEquals(MeasurementRefusal.SECOND_OUT_OF_RANGE, bp.refusal(120.0, 10.0))
        assertEquals(MeasurementRefusal.BP_ORDER, bp.refusal(80.0, 120.0))
        assertEquals(MeasurementRefusal.BP_ORDER, bp.refusal(90.0, 90.0))
        assertEquals(MeasurementRefusal.NOT_FINITE, bp.refusal(120.0, Double.POSITIVE_INFINITY))
    }

    @Test
    fun `only blood pressure uses a second value`() {
        assertEquals(listOf(MeasurementType.BLOOD_PRESSURE), MeasurementType.entries.filter { it.usesValue2 })
    }

    @Test
    fun `sleep across midnight`() {
        val (bed, wake) = MeasurementType.sleepSpan(
            LocalDate.of(2026, 6, 2), LocalTime.of(7, 15), LocalTime.of(23, 30), ZoneId.of("UTC"),
        )
        assertEquals(465.0, MeasurementType.minutesBetween(bed, wake), 0.0)
    }

    @Test
    fun `a nap on the same day`() {
        val (bed, wake) = MeasurementType.sleepSpan(
            LocalDate.of(2026, 6, 2), LocalTime.of(14, 30), LocalTime.of(13, 0), ZoneId.of("Europe/Berlin"),
        )
        assertEquals(90.0, MeasurementType.minutesBetween(bed, wake), 0.0)
    }

    @Test
    fun `a spring-forward night is an hour shorter than the wall clock says`() {
        val (bed, wake) = MeasurementType.sleepSpan(
            LocalDate.of(2026, 3, 29), LocalTime.of(6, 0), LocalTime.of(22, 0), ZoneId.of("Europe/Berlin"),
        )
        assertEquals(420.0, MeasurementType.minutesBetween(bed, wake), 0.0)
    }

    @Test
    fun `a fall-back night is an hour longer than the wall clock says`() {
        val (bed, wake) = MeasurementType.sleepSpan(
            LocalDate.of(2026, 10, 25), LocalTime.of(6, 0), LocalTime.of(22, 0), ZoneId.of("Europe/Berlin"),
        )
        assertEquals(540.0, MeasurementType.minutesBetween(bed, wake), 0.0)
    }

    @Test
    fun `equal bed and wake times read as a full day, which the range refuses`() {
        val (bed, wake) = MeasurementType.sleepSpan(
            LocalDate.of(2026, 6, 2), LocalTime.of(7, 0), LocalTime.of(7, 0), ZoneId.of("UTC"),
        )
        val min = MeasurementType.minutesBetween(bed, wake)
        assertEquals(1440.0, min, 0.0)
        assertEquals(MeasurementRefusal.OUT_OF_RANGE, MeasurementType.SLEEP.refusal(min, null))
    }

    @Test
    fun `ethanol grams from volume and ABV`() {
        assertEquals(13.81, MeasurementType.ethanolGrams(350.0, 5.0), 0.01)
        assertEquals(15.78, MeasurementType.ethanolGrams(50.0, 40.0), 0.01)
    }

    @Test
    fun `BMI is withheld without a height`() {
        assertNull(MeasurementType.bmi(70.0, null))
        assertNull(MeasurementType.bmi(70.0, 0.0))
        assertNull(MeasurementType.bmi(Double.NaN, 175.0))
        assertEquals(22.857, MeasurementType.bmi(70.0, 175.0)!!, 1e-3)
    }

    @Test
    fun `tz offset is east-positive minutes at the instant`() {
        val berlin = ZoneId.of("Europe/Berlin")
        assertEquals(60, MeasurementType.tzOffsetMin(1_767_225_600_000L, berlin))
        assertEquals(120, MeasurementType.tzOffsetMin(1_782_864_000_000L, berlin))
        assertEquals(-300, MeasurementType.tzOffsetMin(1_767_225_600_000L, ZoneId.of("America/New_York")))
    }

    @Test
    fun `the device temperature display shares the registry conversion`() {
        assertEquals("98.6F", TempUnit.FAHRENHEIT.format(37.0))
    }
}
