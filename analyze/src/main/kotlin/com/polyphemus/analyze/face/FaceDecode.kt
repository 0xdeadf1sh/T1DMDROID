package com.polyphemus.analyze.face

import kotlin.math.exp
import kotlin.math.max

/** How S(T) may be read, per the contract.md §7 reading table. */
enum class SurvReading { PROBABILITY, RANKING, RISK_SCORE }

data class Logit(val group: String, val logit: Double)

data class FaceResult(
    val ageYears: Double,
    val ageLogVar: Double,
    val pFemale: Double,
    val race: List<Pair<String, Double>>,
    val bmi: Double,
    val logBmiVar: Double,
    /** Horizon in years to S(T), for T in [FaceDecode.HORIZONS] within the calibrated span. */
    val survival: List<Pair<Double, Double>>,
    val survCalibrated: Boolean,
    val survReading: SurvReading,
    /** Live, unrevealed groups only; the rest carry no information. */
    val health: List<Logit>,
    val spec: List<Logit>,
)

object FaceDecode {
    val HORIZONS = listOf(1.0, 2.0, 3.0, 5.0, 7.0, 10.0)

    fun sigmoid(v: Double): Double = if (v >= 0) 1.0 / (1.0 + exp(-v)) else exp(v) / (1.0 + exp(v))

    fun softmax(v: List<Double>): List<Double> {
        val m = v.max()
        val e = v.map { exp(it - m) }
        val s = e.sum()
        return e.map { it / s }
    }

    fun decode(meta: FaceMeta, y: DoubleArray, cov: FaceCovariates): FaceResult {
        require(y.size >= meta.o) { "decrypted vector has ${y.size} values, want ${meta.o}" }
        require((0 until meta.o).all { y[it].isFinite() }) { "decrypted vector is not finite" }
        val d = meta.demo.start
        val race = softmax((3 until 10).map { y[d + it] })
        val b = meta.body.start

        val calibrate = meta.gate == "passed" && meta.calibration.size >= 2
        val logits = DoubleArray(meta.surv.size) { y[meta.surv.start + it] }
        if (calibrate) {
            val f = calibrationFeatures(cov.age).take(meta.calibration.size - 2)
            for (k in meta.calibrationIntervals) {
                if (k !in logits.indices) continue
                var v = meta.calibration[0] * logits[k] + meta.calibration[1]
                f.forEachIndexed { i, fi -> v += meta.calibration[2 + i] * fi }
                logits[k] = v
            }
        }
        val calibratedSpan = meta.calibrationIntervals.maxOrNull()?.let { meta.survEdges[it + 1] } ?: 0.0
        val survival = HORIZONS.filter { it <= calibratedSpan }.map { t -> t to survivalAt(meta, logits, t) }

        val revealed = cov.revealed.keys
        val health = meta.groups.mapIndexedNotNull { i, g ->
            if (g in meta.healthLive && g !in revealed) Logit(g, y[meta.health.start + i]) else null
        }
        val spec = meta.specGroups.mapIndexed { i, g -> Logit(g, y[meta.spec.start + i]) }
        return FaceResult(
            ageYears = y[d] * 20.0 + 40.0,
            ageLogVar = y[d + 1] + 4.0,
            pFemale = sigmoid(y[d + 2]),
            race = meta.race7.zip(race),
            bmi = exp(y[b] + 3.2),
            logBmiVar = exp(y[b + 1]) * 0.04 + 0.001,
            survival = survival,
            survCalibrated = calibrate,
            survReading = reading(meta, cov, calibrate),
            health = health,
            spec = spec,
        )
    }

    /** [f1, f2, f3] of contract.md §7 step 1, from the covariate age; all 0 when age is unknown. */
    fun calibrationFeatures(age: Double?): List<Double> {
        val a = age ?: return listOf(0.0, 0.0, 0.0)
        return listOf(max(0.0, 40.0 - a) / 10.0, max(0.0, a - 60.0) / 10.0, max(0.0, a - 75.0) / 10.0)
    }

    /** S(T) = 1 - prod sigma(-l_k) over intervals whose upper edge is <= T. */
    fun survivalAt(meta: FaceMeta, logits: DoubleArray, t: Double): Double {
        var alive = 1.0
        for (k in logits.indices) if (meta.survEdges[k + 1] <= t) alive *= sigmoid(-logits[k])
        return 1.0 - alive
    }

    fun reading(meta: FaceMeta, cov: FaceCovariates, calibrated: Boolean): SurvReading {
        val year = cov.capture.fractional() ?: return SurvReading.RISK_SCORE
        if (year > meta.claim.captureYearMax) return SurvReading.RISK_SCORE
        val anyRevealed = cov.revealed.isNotEmpty()
        val age = cov.age
        val ageOk = if (age == null) meta.claim.ageUnknownIsProbability else age >= meta.claim.minProbabilityAge
        return if (calibrated && !anyRevealed && ageOk) SurvReading.PROBABILITY else SurvReading.RANKING
    }
}
