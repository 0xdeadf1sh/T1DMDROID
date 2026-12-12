package com.polyphemus.feature.analyze

import com.polyphemus.analyze.face.CaptureDate
import com.polyphemus.analyze.face.FaceCovariates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NumberTextTest {
    private val ages = FaceCovariates.AGE_RANGE

    private fun age(s: String) = NumberText.decimal(s, ages)

    @Test
    fun `comma and dot both mark the decimals`() {
        assertEquals(Typed.Ok(45.5), age("45,5"))
        assertEquals(Typed.Ok(45.5), age("45.5"))
        assertEquals(Typed.Ok(45.0), age("45,"))
        assertEquals(Typed.Ok(0.5), age(",5"))
        assertEquals(Typed.Ok(45.0), age(" 45 "))
        assertEquals(Typed.Ok(120.0), age("120"))
        assertEquals(Typed.Ok(0.0), age("0"))
    }

    @Test
    fun `empty is unknown, and nothing typed is ever dropped`() {
        assertEquals(Typed.Empty, age(""))
        assertEquals(Typed.Empty, age("  "))
        for (s in listOf("4a5", "45,5,1", "45.5.1", "4,5.5", "-3", "1e2", ".", ",", "45 5", "NaN", "Infinity", "٤٥")) {
            assertEquals(s, Typed.Bad, age(s))
        }
    }

    @Test
    fun `ages outside 0 to 120 are refused`() {
        assertEquals(Typed.Bad, age("455"))
        assertEquals(Typed.Bad, age("120,1"))
        assertEquals(Typed.Bad, age("999"))
    }

    @Test
    fun `integers take digits only, within their range`() {
        assertEquals(Typed.Ok(1995), NumberText.integer("1995", 1826..2026))
        assertEquals(Typed.Empty, NumberText.integer("", 1..12))
        assertEquals(Typed.Bad, NumberText.integer("1825", 1826..2026))
        assertEquals(Typed.Bad, NumberText.integer("13", 1..12))
        assertEquals(Typed.Bad, NumberText.integer("0", 1..12))
        assertEquals(Typed.Bad, NumberText.integer("3.", 1..12))
        assertEquals(Typed.Bad, NumberText.integer("1,9", 1..12))
    }

    @Test
    fun `an entered date is bounded by 1826, today and the calendar`() {
        val today = LocalDate.of(2026, 12, 9)
        assertEquals(DateEntry(CaptureDate(1995), false, false), NumberText.date("1995", "", today))
        assertEquals(DateEntry(CaptureDate(2026, 12), false, false), NumberText.date("2026", "12", today))
        assertEquals(DateEntry(null, false, false), NumberText.date("", "", today))
        assertEquals(DateEntry(null, true, false), NumberText.date("2027", "", today))
        assertEquals(DateEntry(null, true, false), NumberText.date("19x5", "", today))
        assertEquals(DateEntry(null, false, true), NumberText.date("1995", "13", today))
        assertEquals(DateEntry(null, false, true), NumberText.date("1995", "1.", today))
        val future = NumberText.date("2026", "13", today)
        assertNull(future.date)
        assertTrue(future.monthBad)
        assertFalse(future.yearBad)
        assertEquals(DateEntry(null, false, false), NumberText.date("", "5", today))
    }
}
