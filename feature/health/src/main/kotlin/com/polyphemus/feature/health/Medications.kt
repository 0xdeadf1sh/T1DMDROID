package com.polyphemus.feature.health

import com.polyphemus.core.model.IntakeStatus
import com.polyphemus.core.model.Medication
import com.polyphemus.core.model.MedicationIntake
import com.polyphemus.core.model.MedicationPlan
import com.polyphemus.core.model.MedicationSchedule
import com.polyphemus.core.model.MedicationSlot
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** A slot today and its answer, if any. */
data class DoseRow(val med: Medication, val slot: MedicationSlot, val answer: MedicationIntake?)

/** Every active medication's slots on [date], in ring order. */
fun doseRows(meds: List<Medication>, intakes: List<MedicationIntake>, date: LocalDate, zone: ZoneId): List<DoseRow> {
    val answers = intakes.filter { it.scheduledMs != null }.associateBy { it.medicationId to it.scheduledMs }
    return meds.filter { it.active }
        .flatMap { m -> MedicationPlan.slotsOn(m, date, zone).map { s -> DoseRow(m, s, answers[m.id to s.atMs]) } }
        .sortedWith(compareBy<DoseRow> { it.slot.atMs }.thenBy { it.med.name })
}

/** As-needed doses taken on [date], local to [zone]. */
fun takenOn(m: Medication, intakes: List<MedicationIntake>, date: LocalDate, zone: ZoneId): Int = intakes.count {
    it.medicationId == m.id && it.scheduledMs == null && it.status == IntakeStatus.TAKEN &&
        MedicationPlan.localOf(it.atMs, zone).toLocalDate() == date
}

internal val HHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
internal val DAY_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE HH:mm")

fun minutesText(m: Int): String = "%02d:%02d".format(Locale.ROOT, m / 60, m % 60)

/** "08:00, 20:00" then the weekdays when not every day; empty for as-needed. */
fun scheduleText(s: MedicationSchedule, locale: Locale): String {
    if (s.asNeeded) return ""
    val times = s.timesMin.joinToString(", ", transform = ::minutesText)
    if (s.weekdays == MedicationSchedule.EVERY_DAY) return times
    val days = DayOfWeek.entries.filter { s.on(it) }.joinToString(" ") { it.getDisplayName(TextStyle.SHORT, locale) }
    return "$times | $days"
}

/** The edit form as typed. */
data class MedicationDraft(
    val name: String = "",
    val dose: String = "",
    val note: String = "",
    val timesMin: List<Int> = emptyList(),
    val weekdays: Int = MedicationSchedule.EVERY_DAY,
    val remind: Boolean = true,
) {
    /** Null until it can be saved: a name, and some weekday when there are times. */
    fun toMedication(base: Medication?): Medication? {
        val n = name.trim().takeIf { it.isNotEmpty() } ?: return null
        val schedule = MedicationSchedule.of(timesMin, weekdays)
        if (!schedule.asNeeded && schedule.weekdays == 0) return null
        val b = base ?: Medication(
            id = 0, clientId = "", name = n, dose = null, note = null, schedule = schedule, active = true,
            remind = remind, scheduleFromMs = 0, createdAtMs = 0, updatedAtMs = 0,
        )
        return b.copy(
            name = n,
            dose = dose.trim().takeIf { it.isNotEmpty() },
            note = note.trim().takeIf { it.isNotEmpty() },
            schedule = schedule,
            remind = remind,
        )
    }

    companion object {
        fun of(m: Medication) = MedicationDraft(
            m.name, m.dose.orEmpty(), m.note.orEmpty(), m.schedule.timesMin, m.schedule.weekdays, m.remind,
        )
    }
}
