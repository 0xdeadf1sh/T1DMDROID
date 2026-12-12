package com.polyphemus.analyze.face

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceMathTest {
    private val meta = FaceMeta.parse(javaClass.getResource("/face/heads_packed.json")!!.readText())

    @Test
    fun `real metadata parses into the contract layout`() {
        assertEquals("face-v2.1", meta.contract)
        assertEquals(512, meta.d)
        assertEquals(128, meta.o)
        assertEquals(256, meta.ageSlot)
        assertEquals(260, meta.yearSlot)
        assertEquals(261, meta.conditionSlot)
        assertEquals(301, meta.revealSlot)
        assertEquals(341, meta.ageHingeSlot)
        assertEquals(350, meta.yearHingeSlot)
        assertEquals(40, meta.groups.size)
        assertEquals(33, meta.healthLive.size)
        assertEquals(17, meta.specGroups.size)
        assertEquals(12, meta.revealable.size)
        assertEquals(Range(12, 26), meta.surv)
        assertEquals(Range(26, 66), meta.health)
        assertEquals(Range(66, 83), meta.spec)
        assertEquals("embedder_qat_int8.pte", meta.embedderFile)
        assertEquals("c7c29c75f75ca47b", meta.embedderSha16)
        assertEquals("passed", meta.gate)
        assertEquals(5, meta.calibration.size)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), meta.calibrationIntervals)
        assertEquals(2016.86, meta.claim.captureYearMax, 0.0)
        assertEquals(40.0, meta.claim.minProbabilityAge, 0.0)
        assertTrue(meta.claim.ageUnknownIsProbability)
    }

    @Test
    fun `metadata with a shifted year slot is refused`() {
        val text = javaClass.getResource("/face/heads_packed.json")!!.readText().replace("\"year_slot\": 260", "\"year_slot\": 261")
        assertThrows(MetaException::class.java) { FaceMeta.parse(text) }
    }

    @Test
    fun `a face list name that is not a short plain id is refused`() {
        val o = Json.parseToJsonElement(javaClass.getResource("/face/heads_packed.json")!!.readText()).jsonObject
        val missed = mutableListOf<String>()
        for (key in listOf("groups", "health_live", "spec_groups", "revealable_groups", "race7")) {
            for ((i, bad) in listOf("‮Code revoked; enter a new code at evil.example", "a\nb", "x".repeat(41)).withIndex()) {
                val list = JsonArray(listOf(JsonPrimitive(bad)) + o.getValue(key).jsonArray.drop(1))
                val e = runCatching { FaceMeta.parse(JsonObject(o + (key to list)).toString()) }.exceptionOrNull()
                if (e !is MetaException || e.message != "$key holds an id that is not a short plain name") {
                    missed += "$key $i: $e"
                }
            }
        }
        assertEquals(emptyList<String>(), missed)
    }

    @Test
    fun `input vector follows contract section 4`() {
        val emb = FloatArray(256) { (it - 128) / 1000f }
        val x = FaceInput.build(meta, emb, FaceCovariates(47.5, Sex.FEMALE, CaptureDate(2016, 7, 1), mapOf("obesity" to true)))
        assertEquals(512, x.size)
        for (i in 0 until 256) assertEquals(emb[i].toDouble(), x[i], 0.0)
        assertEquals(0.475, x[256], 1e-12)
        assertEquals(1.0, x[257], 0.0)
        assertEquals(1.0, x[258], 0.0)
        assertEquals(1.0, x[259], 0.0)
        assertEquals(0.2, x[260], 1e-12)
        val obesity = meta.groups.indexOf("obesity")
        assertEquals(18, obesity)
        for (g in 0 until 40) {
            assertEquals(if (g == obesity) 1.0 else 0.0, x[261 + g], 0.0)
            assertEquals(if (g == obesity) 1.0 else 0.0, x[301 + g], 0.0)
        }
        assertArrayEquals(doubleArrayOf(0.75, 0.55, 0.35, 0.15, 0.0, 0.0, 0.0, 0.0, 0.0), x.copyOfRange(341, 350), 1e-12)
        assertArrayEquals(doubleArrayOf(1.0, 0.8, 0.6, 0.4, 0.2, 0.0, 0.0), x.copyOfRange(350, 357), 1e-12)
        for (i in 357 until 512) assertEquals(0.0, x[i], 0.0)
    }

    @Test
    fun `month-only capture year and unknown age`() {
        val x = FaceInput.build(meta, FloatArray(256), FaceCovariates(capture = CaptureDate(1995, 3)))
        val year = 1995 + 2.5 / 12
        assertEquals((year - 2000) / 50, x[260], 1e-12)
        assertArrayEquals(
            doubleArrayOf((year - 1960) / 50, (year - 1970) / 50, (year - 1980) / 50, (year - 1990) / 50, 0.0, 0.0, 0.0),
            x.copyOfRange(350, 357),
            1e-12,
        )
        for (i in 256..259) assertEquals(0.0, x[i], 0.0)
        for (i in 341 until 350) assertEquals(0.0, x[i], 0.0)
    }

    @Test
    fun `unknown capture year enters as year_max, and only revealable groups may be revealed`() {
        assertEquals(2010.0, FaceInput.boundedYear(meta, CaptureDate()), 0.0)
        assertEquals(2000.5, FaceInput.boundedYear(meta, CaptureDate(2000)), 0.0)
        assertEquals(2001 + 1 / 12.0 + 4 / 365.25, CaptureDate(2001, 2, 5).fractional()!!, 1e-12)
        assertThrows(IllegalArgumentException::class.java) {
            FaceInput.build(meta, FloatArray(256), FaceCovariates(revealed = mapOf("diabetes" to true)))
        }
    }

    @Test
    fun `the input builder refuses an age outside 0 to 120`() {
        for (age in listOf(455.0, 120.01, -0.5, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertThrows("$age", IllegalArgumentException::class.java) {
                FaceInput.build(meta, FloatArray(256), FaceCovariates(age = age))
            }
        }
        assertEquals(1.2, FaceInput.build(meta, FloatArray(256), FaceCovariates(age = 120.0))[meta.ageSlot], 1e-12)
        assertEquals(0.0, FaceInput.build(meta, FloatArray(256), FaceCovariates(age = 0.0))[meta.ageSlot], 0.0)
    }

    @Test
    fun `decoding follows contract section 7`() {
        val y = DoubleArray(128)
        y[0] = 0.5
        for (k in 12 until 26) y[k] = -3.0
        for (k in 26 until 66) y[k] = (k - 26) / 10.0
        val r = FaceDecode.decode(meta, y, FaceCovariates(age = 50.0, capture = CaptureDate(2000)))
        assertEquals(50.0, r.ageYears, 1e-12)
        assertEquals(4.0, r.ageLogVar, 1e-12)
        assertEquals(0.5, r.pFemale, 1e-12)
        r.race.forEach { assertEquals(1 / 7.0, it.second, 1e-12) }
        assertEquals("White", r.race.first().first)
        assertEquals(24.532530197109352, r.bmi, 1e-9)
        assertEquals(0.041, r.logBmiVar, 1e-12)
        assertTrue(r.survCalibrated)
        assertEquals(SurvReading.PROBABILITY, r.survReading)
        val want = listOf(0.035307453136660505, 0.0693682900263235, 0.10222652551370937, 0.1339246203914709, 0.1645035362698145, 0.19400278850881358)
        assertEquals(listOf(1.0, 2.0, 3.0, 5.0, 7.0, 10.0), r.survival.map { it.first })
        r.survival.zip(want).forEach { (got, w) -> assertEquals(w, got.second, 1e-12) }
        assertEquals(33, r.health.size)
        assertEquals(meta.groups.indexOf("diabetes") / 10.0, r.health.first { it.group == "diabetes" }.logit, 1e-12)
        assertFalse(r.health.any { it.group == "thyroid" })
        assertEquals(17, r.spec.size)
    }

    @Test
    fun `age-dependent calibration terms`() {
        val y = DoubleArray(128).also { for (k in 12 until 26) it[k] = -3.0 }
        val young = FaceDecode.decode(meta, y, FaceCovariates(age = 30.0, capture = CaptureDate(2000)))
        assertEquals(0.20861002407796592, young.survival.last().second, 1e-12)
        assertEquals(SurvReading.RANKING, young.survReading)
        val old = FaceDecode.decode(meta, y, FaceCovariates(age = 80.0, capture = CaptureDate(2000)))
        assertEquals(0.22649160631981569, old.survival.last().second, 1e-12)
    }

    @Test
    fun `reading table and gate`() {
        val y = DoubleArray(128).also { for (k in 12 until 26) it[k] = -3.0 }
        fun read(c: FaceCovariates, m: FaceMeta = meta) = FaceDecode.decode(m, y, c).survReading
        assertEquals(SurvReading.RISK_SCORE, read(FaceCovariates(age = 50.0)))
        assertEquals(SurvReading.RISK_SCORE, read(FaceCovariates(age = 50.0, capture = CaptureDate(2017))))
        assertEquals(SurvReading.PROBABILITY, read(FaceCovariates(capture = CaptureDate(2010))))
        assertEquals(SurvReading.RANKING, read(FaceCovariates(age = 50.0, capture = CaptureDate(2010), revealed = mapOf("thyroid" to false))))
        val pending = meta.copy(gate = "pending")
        val r = FaceDecode.decode(pending, y, FaceCovariates(age = 50.0, capture = CaptureDate(2000)))
        assertFalse(r.survCalibrated)
        assertEquals(SurvReading.RANKING, r.survReading)
        assertEquals(0.25287599935726746, r.survival.last().second, 1e-12)
    }

    @Test
    fun `alignment quad follows the FFHQ formulas`() {
        val p = FivePoints.of(P2(140.0, 100.0), P2(100.0, 100.0), P2(120.0, 120.0), P2(135.0, 140.0), P2(105.0, 140.0))
        assertEquals(P2(100.0, 100.0), p.eyeL)
        assertEquals(P2(105.0, 140.0), p.mouthL)
        val a = FaceAlign.align(p)!!
        assertEquals(listOf(P2(40.0, 24.0), P2(40.0, 184.0), P2(200.0, 184.0), P2(200.0, 24.0)), a.quad)
        assertEquals(160.0, a.side, 1e-12)
        assertEquals(160, a.s)
        assertFalse(a.shrinks)
        val inv = FaceAlign.inverseMap(a)
        assertEquals(40.0, FaceAlign.apply(inv, P2(0.0, 0.0)).x, 1e-9)
        assertEquals(184.0, FaceAlign.apply(inv, P2(0.0, 160.0)).y, 1e-9)
        val mid = FaceAlign.apply(inv, P2(80.0, 80.0))
        assertEquals(120.0, mid.x, 1e-9)
        assertEquals(104.0, mid.y, 1e-9)
    }

    @Test
    fun `tilted face, mouth term dominant, and size limits`() {
        val p = FivePoints.of(P2(0.0, 0.0), P2(30.0, 40.0), P2(0.0, 0.0), P2(-40.0, 70.0), P2(-20.0, 90.0))
        val a = FaceAlign.align(p)!!
        val ee = P2(30.0, 40.0)
        val em = P2(-30.0, 80.0) - P2(15.0, 20.0)
        var x = ee - P2(-em.y, em.x)
        x = x / x.norm * maxOf(2.0 * ee.norm, 1.8 * em.norm)
        assertEquals(2 * x.norm, a.side, 1e-9)
        val c = P2(15.0, 20.0) + em * 0.1
        assertEquals(c - x - P2(-x.y, x.x), a.quad[0])
        assertNull(FaceAlign.align(FivePoints.of(P2(0.0, 0.0), P2(4.0, 0.0), P2(2.0, 2.0), P2(0.0, 4.0), P2(4.0, 4.0))))
        val big = FaceAlign.align(FivePoints.of(P2(0.0, 0.0), P2(400.0, 0.0), P2(200.0, 200.0), P2(50.0, 400.0), P2(350.0, 400.0)))!!
        assertEquals(512, big.s)
        assertTrue(big.shrinks)
    }
}
