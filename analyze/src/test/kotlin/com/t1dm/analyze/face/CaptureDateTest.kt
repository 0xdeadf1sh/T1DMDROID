package com.t1dm.analyze.face

import com.t1dm.analyze.AnalyzeController
import com.t1dm.analyze.image.Img
import com.t1dm.analyze.pipeline.Photo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureDateTest {
    private val meta = FaceMeta.parse(javaClass.getResource("/face/heads_packed.json")!!.readText())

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
        val unknown = FaceInput.build(meta, FloatArray(256), FaceCovariates(age = 50.0))
        assertEquals(0.2, unknown[260], 1e-12)
    }

    @Test
    fun `the photo's capture date reaches the vector although the form does not ask for it`() {
        val photo = Photo(Img(2, 2), CaptureDate(1995, 3, 1))
        val fromForm = FaceCovariates(age = 50.0, sex = Sex.MALE)
        val stated = AnalyzeController.withCapture(fromForm, photo)
        assertEquals(CaptureDate(1995, 3, 1), stated.capture)
        assertEquals(50.0, stated.age)
        val x = FaceInput.build(meta, FloatArray(256), stated)
        assertEquals((1995 + 2 / 12.0 - 2000) / 50, x[260], 1e-12)
        assertEquals(0.703, x[350], 1e-3)
        assertEquals(SurvReading.RANKING, FaceDecode.reading(meta, stated.copy(revealed = mapOf("obesity" to true)), true))
        assertEquals(SurvReading.PROBABILITY, FaceDecode.reading(meta, stated, true))
        assertEquals(SurvReading.RISK_SCORE, FaceDecode.reading(meta, fromForm, true))
    }
}
