package com.polyphemus.analyze

import com.polyphemus.analyze.face.CaptureDate
import com.polyphemus.analyze.face.FaceCovariates
import com.polyphemus.analyze.store.PendingJob
import com.polyphemus.analyze.store.Report
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportMetricsTest {
    private val faceMeta = javaClass.getResource("/face/heads_packed.json")!!.readText()
    private val eyeMeta = javaClass.getResource("/specialist/eye/heads_packed.json")!!.readText()

    private fun face(id: String, takenAt: Long, cov: FaceCovariates, y: DoubleArray = DoubleArray(128)) = ReportMetrics.decode(
        Report(id, PendingJob(id = id, model = "face", outputs = 128, meta = faceMeta, cov = cov, submittedAt = takenAt), y, takenAt + 1, takenAt),
    )

    private fun eye(id: String, takenAt: Long) = ReportMetrics.decode(
        Report(
            id,
            PendingJob(id = id, model = "eye", outputs = 128, meta = eyeMeta, token = "external", submittedAt = takenAt),
            DoubleArray(128),
            takenAt + 1,
            takenAt,
        ),
    )

    private fun List<MetricSeries>.of(f: MetricFamily) = filter { it.key.family == f }

    @Test
    fun `a key survives encode and parse`() {
        val k = MetricKey(MetricFamily.TASK, "skin", "dermoscopic", "dx", "MEL")
        assertEquals(k, MetricKey.parse(k.encode()))
        assertNull(MetricKey.parse("AGE|face"))
        assertNull(MetricKey.parse("NOPE|face|||"))
    }

    @Test
    fun `survival is tracked under a probability reading only`() {
        val old = face("a", 1, FaceCovariates(age = 50.0, capture = CaptureDate(2000)))
        val recent = face("b", 2, FaceCovariates(age = 50.0, capture = CaptureDate(2026, 12, 11)))
        val revealed = face("c", 3, FaceCovariates(age = 50.0, capture = CaptureDate(2000), revealed = mapOf("obesity" to true)))
        val surv = ReportMetrics.series(listOf(old, recent, revealed)).of(MetricFamily.SURV)
        assertTrue(surv.isNotEmpty())
        surv.forEach { s -> assertEquals(listOf("a"), s.points.map { it.report }) }
        assertEquals(setOf("1", "2", "3", "5", "7", "10"), surv.map { it.key.sub }.toSet())
    }

    @Test
    fun `age gap needs an entered age and a revealed group has no health point`() {
        val known = face("a", 1, FaceCovariates(age = 50.0, capture = CaptureDate(2000)))
        val unknown = face("b", 2, FaceCovariates(capture = CaptureDate(2000)))
        val revealed = face("c", 3, FaceCovariates(age = 50.0, capture = CaptureDate(2000), revealed = mapOf("obesity" to true)))
        val all = ReportMetrics.series(listOf(known, unknown, revealed))
        assertEquals(listOf("a", "c"), all.of(MetricFamily.AGE_GAP).single().points.map { it.report })
        assertEquals(-10.0, all.of(MetricFamily.AGE_GAP).single().points[0].value, 1e-9)
        assertEquals(listOf("a", "b", "c"), all.of(MetricFamily.AGE).single().points.map { it.report })
        val obesity = all.of(MetricFamily.HEALTH).first { it.key.name == "obesity" }
        assertEquals(listOf("a", "b"), obesity.points.map { it.report })
    }

    @Test
    fun `a series names only the reports that gave it a point`() {
        val known = face("a", 1, FaceCovariates(age = 50.0))
        val unknown = face("b", 2, FaceCovariates())
        val other = eye("e", 3)
        val all = ReportMetrics.series(listOf(known, unknown, other))
        assertEquals(setOf("a"), all.of(MetricFamily.AGE_GAP).single().reports)
        assertEquals(setOf("a", "b"), all.of(MetricFamily.BMI).single().reports)
        assertEquals(setOf("e"), all.of(MetricFamily.TASK).first().reports)
    }

    @Test
    fun `points run oldest photo first whatever the input order`() {
        val a = face("a", 30, FaceCovariates())
        val b = face("b", 10, FaceCovariates())
        val c = face("c", 20, FaceCovariates())
        val bmi = ReportMetrics.series(listOf(a, b, c)).of(MetricFamily.BMI).single()
        assertEquals(listOf("b", "c", "a"), bmi.points.map { it.report })
        assertEquals(listOf(10L, 20L, 30L), bmi.points.map { it.t })
    }

    @Test
    fun `a non-finite value is not a point`() {
        val y = DoubleArray(128).also { it[10] = 1e6 }
        val d = face("a", 1, FaceCovariates(), y)
        assertNotNull(d.outcome)
        assertTrue(ReportMetrics.series(listOf(d)).of(MetricFamily.BMI).isEmpty())
    }

    @Test
    fun `specialist tasks are keyed by model, modality and task`() {
        val d = eye("e", 1)
        val o = d.outcome as Outcome.Specialist
        val series = ReportMetrics.series(listOf(d))
        assertTrue(series.isNotEmpty())
        series.forEach {
            assertEquals(MetricFamily.TASK, it.key.family)
            assertEquals("eye", it.key.model)
            assertEquals("external", it.key.modality)
        }
        assertEquals(o.tasks.map { it.task }.toSet(), series.map { it.key.name }.toSet())
        o.tasks.filter { it.kind == "categorical" }.forEach { t ->
            assertEquals(t.values.map { it.first }, series.filter { it.key.name == t.task }.map { it.key.sub })
        }
    }

    @Test
    fun `a record that does not decode gives no outcome and no points`() {
        val bad = ReportMetrics.decode(Report("x", PendingJob(id = "x", model = "face", outputs = 128, meta = "{}", submittedAt = 1), DoubleArray(128), 2, 1))
        assertNull(bad.outcome)
        assertFalse(ReportMetrics.series(listOf(bad)).any())
    }
}
