package com.t1dm.analyze.face

import kotlin.math.max

enum class Sex { FEMALE, MALE }

/** Capture date as far as known; all null = unknown capture year. */
data class CaptureDate(val year: Int? = null, val month: Int? = null, val day: Int? = null) {
    /** Fractional year per contract.md §4; null when the year is unknown. */
    fun fractional(): Double? {
        val y = year ?: return null
        return when {
            month != null && day != null -> y + (month - 1) / 12.0 + (day - 1) / 365.25
            month != null -> y + (month - 0.5) / 12.0
            else -> y + 0.5
        }
    }
}

/** User-stated covariates. [revealed] maps a revealable group to its known status. */
data class FaceCovariates(
    val age: Double? = null,
    val sex: Sex? = null,
    val capture: CaptureDate = CaptureDate(),
    val revealed: Map<String, Boolean> = emptyMap(),
)

/** The plaintext input of contract.md §4, D values long. */
object FaceInput {
    fun build(meta: FaceMeta, embedding: FloatArray, cov: FaceCovariates): DoubleArray {
        require(embedding.size == meta.dEmbed) { "embedding has ${embedding.size} values, want ${meta.dEmbed}" }
        require(embedding.all { it.isFinite() }) { "embedding is not finite" }
        val age = cov.age?.takeIf { it.isFinite() && it >= 0 }
        require(cov.age == null || age != null) { "age must be a finite non-negative number" }
        val unknownReveal = cov.revealed.keys - meta.revealable
        require(unknownReveal.isEmpty()) { "not revealable: $unknownReveal" }

        val x = DoubleArray(meta.d)
        for (i in 0 until meta.dEmbed) x[i] = embedding[i].toDouble()
        val known = if (age != null) 1.0 else 0.0
        val a = age ?: 0.0
        x[meta.ageSlot] = a / 100.0 * known
        x[meta.ageSlot + 1] = known
        x[meta.ageSlot + 2] = if (cov.sex == Sex.FEMALE) 1.0 else 0.0
        x[meta.ageSlot + 3] = if (cov.sex != null) 1.0 else 0.0
        val year = boundedYear(meta, cov.capture)
        x[meta.yearSlot] = (year - 2000.0) / 50.0
        meta.groups.forEachIndexed { i, g ->
            val status = cov.revealed[g] ?: return@forEachIndexed
            x[meta.conditionSlot + i] = if (status) 1.0 else 0.0
            x[meta.revealSlot + i] = 1.0
        }
        meta.ageKnots.forEachIndexed { i, k -> x[meta.ageHingeSlot + i] = max(0.0, a - k) / 50.0 * known }
        meta.yearKnots.forEachIndexed { i, k -> x[meta.yearHingeSlot + i] = max(0.0, year - k) / 50.0 }
        return x
    }

    /** year = min(capture year, year_max); an unknown capture year enters as year_max. */
    fun boundedYear(meta: FaceMeta, capture: CaptureDate): Double =
        capture.fractional()?.coerceAtMost(meta.yearMax) ?: meta.yearMax
}
