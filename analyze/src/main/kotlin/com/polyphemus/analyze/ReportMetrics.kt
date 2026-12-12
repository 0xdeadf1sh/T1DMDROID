package com.polyphemus.analyze

import com.polyphemus.analyze.face.SurvReading
import com.polyphemus.analyze.store.Report

enum class MetricFamily { AGE, AGE_GAP, BMI, SURV, HEALTH, SPEC, TASK }

/** One tracked quantity. [name] is a group or task id; [sub] a horizon in years or a class. */
data class MetricKey(
    val family: MetricFamily,
    val model: String,
    val modality: String = "",
    val name: String = "",
    val sub: String = "",
) {
    fun encode(): String = listOf(family.name, model, modality, name, sub).joinToString(SEP)

    companion object {
        private const val SEP = "|"

        fun parse(text: String): MetricKey? {
            val p = text.split(SEP)
            if (p.size != 5) return null
            val f = MetricFamily.entries.firstOrNull { it.name == p[0] } ?: return null
            return MetricKey(f, p[1], p[2], p[3], p[4])
        }
    }
}

/** [t] is when the photo was taken. */
data class MetricPoint(val t: Long, val value: Double, val report: String)

data class MetricSeries(val key: MetricKey, val points: List<MetricPoint>) {
    /** The reports this series draws on; discarding the series deletes these. */
    val reports: Set<String> get() = points.mapTo(LinkedHashSet()) { it.report }
}

/** A stored report with its decoded outcome; [outcome] is null when its record does not decode. */
class DecodedReport(val report: Report, val outcome: Outcome?)

object ReportMetrics {
    fun decode(r: Report): DecodedReport =
        DecodedReport(r, runCatching { AnalyzeController.decode(r.job, r.y, resumed = false) }.getOrNull())

    /** S(T) only under a PROBABILITY reading; a ranking or risk score is not a trackable number. */
    fun values(o: Outcome): List<Pair<MetricKey, Double>> = when (o) {
        is Outcome.Face -> buildList {
            val r = o.result
            add(MetricKey(MetricFamily.AGE, FACE) to r.ageYears)
            o.cov.age?.let { add(MetricKey(MetricFamily.AGE_GAP, FACE) to r.ageYears - it) }
            add(MetricKey(MetricFamily.BMI, FACE) to r.bmi)
            if (r.survReading == SurvReading.PROBABILITY) {
                r.survival.forEach { (t, s) -> add(MetricKey(MetricFamily.SURV, FACE, sub = horizon(t)) to s) }
            }
            r.health.forEach { add(MetricKey(MetricFamily.HEALTH, FACE, name = it.group) to it.logit) }
            r.spec.forEach { add(MetricKey(MetricFamily.SPEC, FACE, name = it.group) to it.logit) }
        }
        is Outcome.Specialist -> o.tasks.flatMap { t ->
            fun key(sub: String = "") = MetricKey(MetricFamily.TASK, o.model, o.token, t.task, sub)
            when (t.kind) {
                "ordinal" -> listOfNotNull(t.expected?.let { key() to it })
                "categorical" -> t.values.map { (k, v) -> key(k) to v }
                else -> listOf(key() to t.values[0].second)
            }
        }
    }.filter { it.second.isFinite() }

    /** Every series with at least one point, points oldest first. */
    fun series(reports: List<DecodedReport>): List<MetricSeries> {
        val by = LinkedHashMap<MetricKey, MutableList<MetricPoint>>()
        for (d in reports.sortedWith(compareBy({ it.report.takenAt }, { it.report.at }))) {
            val o = d.outcome ?: continue
            for ((k, v) in values(o)) by.getOrPut(k) { ArrayList() }.add(MetricPoint(d.report.takenAt, v, d.report.id))
        }
        return by.map { MetricSeries(it.key, it.value) }
    }

    fun horizon(t: Double): String = t.toInt().toString()

    private const val FACE = "face"
}
