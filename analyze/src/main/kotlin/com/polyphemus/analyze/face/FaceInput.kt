package com.polyphemus.analyze.face

import java.time.LocalDate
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

    /** ISO form as far as known (`1995-03-01`, `1995-03`, `1995`); null when unknown. */
    fun iso(): String? {
        val y = year ?: return null
        fun n(v: Int, w: Int) = v.toString().padStart(w, '0')
        return listOfNotNull(n(y, 4), month?.let { n(it, 2) }, day?.let { n(it, 2) }).joinToString("-")
    }

    companion object {
        const val FIRST_YEAR = 1826
        private val EXIF = Regex("""^(\d{4}):(\d{2}):(\d{2}) (\d{2}):(\d{2}):(\d{2})""")
        private val CLOCK_DEFAULT_YEARS = setOf(1970, 1980, 2000, 2001, 2002)

        /** EXIF `DateTimeOriginal`; unknown if malformed, before 1826, future or clock default. */
        fun fromExif(value: String?, today: LocalDate): CaptureDate {
            val m = EXIF.find(value?.trim().orEmpty()) ?: return CaptureDate()
            val (y, mo, d, hh, mi, ss) = m.destructured
            val date = runCatching { LocalDate.of(y.toInt(), mo.toInt(), d.toInt()) }.getOrNull() ?: return CaptureDate()
            if (date.year < FIRST_YEAR || date.isAfter(today)) return CaptureDate()
            val midnight = hh == "00" && mi == "00" && ss == "00"
            if (midnight && date.dayOfYear == 1 && date.year in CLOCK_DEFAULT_YEARS) return CaptureDate()
            return CaptureDate(date.year, date.monthValue, date.dayOfMonth)
        }

        /** A date the user entered: a year, optionally its month; null when out of range. */
        fun ofUser(year: Int?, month: Int?, today: LocalDate): CaptureDate? {
            val y = year?.takeIf { it in FIRST_YEAR..today.year } ?: return null
            if (month == null) return CaptureDate(y)
            if (month !in 1..12 || (y == today.year && month > today.monthValue)) return null
            return CaptureDate(y, month)
        }
    }
}

/** User-stated covariates. [revealed] maps a revealable group to its known status. */
data class FaceCovariates(
    val age: Double? = null,
    val sex: Sex? = null,
    val capture: CaptureDate = CaptureDate(),
    val revealed: Map<String, Boolean> = emptyMap(),
) {
    companion object {
        /** Ages accepted on the screen and by the face and skin input builders. */
        val AGE_RANGE = 0.0..120.0
    }
}

/** The plaintext input of contract.md §4, D values long. */
object FaceInput {
    fun build(meta: FaceMeta, embedding: FloatArray, cov: FaceCovariates): DoubleArray {
        require(embedding.size == meta.dEmbed) { "embedding has ${embedding.size} values, want ${meta.dEmbed}" }
        require(embedding.all { it.isFinite() }) { "embedding is not finite" }
        val age = cov.age?.takeIf { it in FaceCovariates.AGE_RANGE }
        require(cov.age == null || age != null) { "age ${cov.age} outside ${FaceCovariates.AGE_RANGE}" }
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
