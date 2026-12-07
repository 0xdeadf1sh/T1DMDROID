package com.t1dm.core.model

/** Which Health trackers exist for this user; off hides one, never deletes its rows. */
object Trackers {
    /** Each [MeasurementType.key] is a tracker id too. Steps is the Record steps switch. */
    const val MEDICATIONS = "medications"

    val ALL: List<String> = MeasurementType.entries.map { it.key } + MEDICATIONS

    val NEW_INSTALL: Set<String> = setOf(
        MeasurementType.WEIGHT.key, MeasurementType.SLEEP.key, MeasurementType.BLOOD_PRESSURE.key, MEDICATIONS,
    )

    /** First resolution: what holds data if anything does, else [NEW_INSTALL]. */
    fun initial(typesWithData: Set<String>, hasMedications: Boolean): Set<String> {
        val held = typesWithData.filter { it in ALL }.toSet() + (if (hasMedications) setOf(MEDICATIONS) else emptySet())
        return held.ifEmpty { NEW_INSTALL }
    }

    fun encode(on: Set<String>): String = ALL.filter { it in on }.joinToString(",")

    /** Unknown ids drop; an empty string is a valid all-off choice. */
    fun decode(raw: String): Set<String> = raw.split(',').map { it.trim() }.filter { it in ALL }.toSet()
}
