package com.polyphemus.core.model

/** Which Health trackers exist for this user; off hides one, never deletes its rows. */
object Trackers {
    /** Each [MeasurementType.key] is a tracker id too. Steps is the Record steps switch. */
    const val MEDICATIONS = "medications"

    val ALL: List<String> = MeasurementType.entries.map { it.key } + MEDICATIONS

    /** An id the user never switched: every manual tracker off, medications on. */
    fun defaultOn(id: String): Boolean = id == MEDICATIONS

    /** What is on, from the explicit choices; an absent id takes [defaultOn]. */
    fun resolve(choices: Map<String, Boolean>): Set<String> = ALL.filter { choices[it] ?: defaultOn(it) }.toSet()

    fun encode(choices: Map<String, Boolean>): String =
        ALL.mapNotNull { id -> choices[id]?.let { "$id=${if (it) 1 else 0}" } }.joinToString(",")

    /** Unknown ids and malformed entries drop: they read as never switched. */
    fun decode(raw: String?): Map<String, Boolean> = raw.orEmpty().split(',').mapNotNull { entry ->
        val (id, v) = entry.trim().split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
        if (id !in ALL || v !in setOf("0", "1")) null else id to (v == "1")
    }.toMap()

    /** The old whole-set value mixed defaults with choices; only medications carry over. */
    fun fromLegacy(raw: String): Map<String, Boolean> =
        mapOf(MEDICATIONS to raw.split(',').any { it.trim() == MEDICATIONS })
}
