package com.polyphemus.analyze.face

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class CaptureDateTest {
    private val meta = FaceMeta.parse(javaClass.getResource("/face/heads_packed.json")!!.readText())
    private val today = LocalDate.of(2026, 12, 9)
    private val unknown = CaptureDate()

    private fun exif(s: String?) = CaptureDate.fromExif(s, today)

    @Test
    fun `an EXIF date sets the year slot and the year hinges per contract section 4`() {
        val x = FaceInput.build(meta, FloatArray(256), FaceCovariates(age = 50.0, capture = CaptureDate(1995, 3, 1)))
        val year = 1995 + 2 / 12.0
        assertEquals(-0.0967, x[260], 1e-4)
        assertEquals((year - 2000) / 50, x[260], 1e-12)
        assertArrayEquals(
            doubleArrayOf((year - 1960) / 50, (year - 1970) / 50, (year - 1980) / 50, (year - 1990) / 50, 0.0, 0.0, 0.0),
            x.copyOfRange(350, 357),
            1e-12,
        )
        val none = FaceInput.build(meta, FloatArray(256), FaceCovariates(age = 50.0))
        assertEquals(0.2, none[260], 1e-12)
    }

    @Test
    fun `the stated capture date decides the reading`() {
        val stated = FaceCovariates(age = 50.0, sex = Sex.MALE, capture = CaptureDate(1995, 3, 1))
        val x = FaceInput.build(meta, FloatArray(256), stated)
        assertEquals(0.703, x[350], 1e-3)
        assertEquals(SurvReading.RANKING, FaceDecode.reading(meta, stated.copy(revealed = mapOf("obesity" to true)), true))
        assertEquals(SurvReading.PROBABILITY, FaceDecode.reading(meta, stated, true))
        assertEquals(SurvReading.RISK_SCORE, FaceDecode.reading(meta, stated.copy(capture = unknown), true))
    }

    @Test
    fun `DateTimeOriginal is read with its full date`() {
        assertEquals(CaptureDate(1995, 3, 1), exif("1995:03:01 14:22:05"))
        assertEquals(CaptureDate(1975, 6, 30), exif(" 1975:06:30 00:00:00 "))
        assertEquals(CaptureDate(2026, 12, 9), exif("2026:12:09 23:59:59"))
        assertEquals("1995-03-01", CaptureDate(1995, 3, 1).iso())
        assertEquals("1995-03", CaptureDate(1995, 3).iso())
        assertNull(unknown.iso())
    }

    @Test
    fun `malformed or impossible dates are unknown`() {
        assertEquals(unknown, exif(null))
        assertEquals(unknown, exif(""))
        assertEquals(unknown, exif("    :  :     :  :  "))
        assertEquals(unknown, exif("1995:03:01"))
        assertEquals(unknown, exif("1995-03-01 10:00:00"))
        assertEquals(unknown, exif("1995:02:30 10:00:00"))
        assertEquals(unknown, exif("1995:13:01 10:00:00"))
    }

    @Test
    fun `month or day zero is unknown`() {
        assertEquals(unknown, exif("1995:00:00 10:00:00"))
        assertEquals(unknown, exif("1995:03:00 10:00:00"))
        assertEquals(unknown, exif("1995:00:12 10:00:00"))
        assertEquals(unknown, exif("0000:00:00 00:00:00"))
    }

    @Test
    fun `years before 1826 and future dates are unknown`() {
        assertEquals(unknown, exif("1825:12:31 12:00:00"))
        assertEquals(CaptureDate(1826, 1, 1), exif("1826:01:01 12:00:00"))
        assertEquals(unknown, exif("2026:12:10 00:00:01"))
        assertEquals(unknown, exif("2099:01:01 12:00:00"))
    }

    @Test
    fun `clock defaults at exactly midnight are unknown`() {
        for (y in listOf(1970, 1980, 2000, 2001, 2002)) {
            assertEquals("$y", unknown, exif("$y:01:01 00:00:00"))
            assertEquals("$y later that day", CaptureDate(y, 1, 1), exif("$y:01:01 00:00:01"))
        }
        assertEquals(CaptureDate(1990, 1, 1), exif("1990:01:01 00:00:00"))
        assertEquals(CaptureDate(2000, 1, 2), exif("2000:01:02 00:00:00"))
    }

    @Test
    fun `a date the user sets is a year and optionally a month, never in the future`() {
        assertEquals(CaptureDate(1995), CaptureDate.ofUser(1995, null, today))
        assertEquals(CaptureDate(1995, 3), CaptureDate.ofUser(1995, 3, today))
        assertEquals(CaptureDate(2026, 12), CaptureDate.ofUser(2026, 12, today))
        assertNull(CaptureDate.ofUser(null, 3, today))
        assertNull(CaptureDate.ofUser(1825, null, today))
        assertNull(CaptureDate.ofUser(2027, null, today))
        assertNull(CaptureDate.ofUser(1995, 0, today))
        assertNull(CaptureDate.ofUser(1995, 13, today))
        assertNull(CaptureDate.ofUser(2026, 13, LocalDate.of(2026, 5, 1)))
        assertNull(CaptureDate.ofUser(2026, 6, LocalDate.of(2026, 5, 1)))
        assertEquals(1995.5, CaptureDate(1995).fractional()!!, 1e-12)
    }
}
