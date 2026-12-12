package com.polyphemus.core.model

/** One exportable table; a measurement kind carries its [MeasurementType] and shares its key. */
class ExportKind private constructor(val key: String, val measurement: MeasurementType? = null) {
    override fun toString(): String = key

    companion object {
        val GLUCOSE = ExportKind("glucose")
        val MEALS = ExportKind("meals")
        val INSULIN = ExportKind("insulin")
        val EXERCISE = ExportKind("exercise")
        val LOGGED_EXERCISE = ExportKind("logged_exercise")
        val STEPS = ExportKind("steps")
        val MEDICATIONS = ExportKind("medications")

        val ALL: List<ExportKind> = listOf(GLUCOSE, MEALS, INSULIN, EXERCISE, LOGGED_EXERCISE, STEPS) +
            MeasurementType.entries.map { ExportKind(it.key, it) } + MEDICATIONS

        private val BY_KEY = ALL.associateBy { it.key }

        fun forKey(key: String): ExportKind? = BY_KEY[key]

        /** Unknown keys drop; order follows [ALL]. */
        fun decode(raw: String): List<ExportKind> {
            val keys = raw.split(',').map { it.trim() }.toSet()
            return ALL.filter { it.key in keys }
        }

        fun encode(kinds: Collection<ExportKind>): String = ALL.filter { it in kinds }.joinToString(",") { it.key }
    }
}

enum class ExportFormat(val extension: String, val mime: String) {
    CSV("csv", "text/csv"),
    JSON("json", "application/json"),
}

/** Inclusive local dates as epoch days; [includeRoute] adds exercise GPS fixes. */
data class ExportRequest(
    val kinds: List<ExportKind>,
    val format: ExportFormat,
    val fromDay: Long,
    val toDay: Long,
    val includeRoute: Boolean = false,
) {
    /** Several CSV tables travel as one zip, one file per table. */
    val zipped: Boolean get() = format == ExportFormat.CSV && tableCount > 1

    val tableCount: Int
        get() = kinds.sumOf { k ->
            val n: Int = when {
                k == ExportKind.MEDICATIONS -> 2
                k == ExportKind.EXERCISE && includeRoute -> 2
                else -> 1
            }
            n
        }

    val mime: String get() = if (zipped) "application/zip" else format.mime

    val extension: String get() = if (zipped) "zip" else format.extension
}
