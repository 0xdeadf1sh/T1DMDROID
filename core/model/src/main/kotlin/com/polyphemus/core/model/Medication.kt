package com.polyphemus.core.model

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** [timesMin]: minutes after local midnight, ascending; none = as needed. Bit 0 = Monday. */
data class MedicationSchedule(val timesMin: List<Int>, val weekdays: Int = EVERY_DAY) {
    val asNeeded: Boolean get() = timesMin.isEmpty()

    fun on(day: DayOfWeek): Boolean = weekdays and (1 shl (day.value - 1)) != 0

    fun encodeTimes(): String = timesMin.joinToString(",")

    /** One instant per time: a DST gap moves a slot forward, an overlap takes the earlier pass. */
    fun slotsOn(date: LocalDate, zone: ZoneId): List<MedicationSlot> {
        if (!on(date.dayOfWeek)) return emptyList()
        return timesMin
            .map { m -> ZonedDateTime.of(date, LocalTime.of(m / 60, m % 60), zone) }
            .map { MedicationSlot(it.toLocalDateTime(), it.toInstant().toEpochMilli()) }
            .distinctBy { it.atMs }
    }

    companion object {
        const val EVERY_DAY = 0x7F

        fun of(times: Collection<Int>, weekdays: Int): MedicationSchedule =
            MedicationSchedule(times.filter { it in 0 until MINUTES_PER_DAY }.distinct().sorted(), weekdays and EVERY_DAY)

        fun decode(times: String, weekdays: Int): MedicationSchedule =
            of(times.split(',').mapNotNull { it.trim().toIntOrNull() }, weekdays)

        private const val MINUTES_PER_DAY = 24 * 60
    }
}

/** [local] is the wall time the slot rings at, after DST resolution. */
data class MedicationSlot(val local: LocalDateTime, val atMs: Long)

/** A record and a reminder only: no dose arithmetic, and no path into the insulin log. */
data class Medication(
    val id: Long,
    val clientId: String,
    val name: String,
    val dose: String?,
    val note: String?,
    val schedule: MedicationSchedule,
    val active: Boolean,
    val remind: Boolean,
    val scheduleFromMs: Long,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

/** Raw TEXT in storage. */
object IntakeStatus {
    const val TAKEN = "taken"
    const val SKIPPED = "skipped"
}

/** [scheduledMs] is the slot it answers, null for an as-needed dose. */
data class MedicationIntake(
    val id: Long,
    val clientId: String,
    val medicationId: Long,
    val scheduledMs: Long?,
    val atMs: Long,
    val tzOffsetMin: Int,
    val status: String,
    val note: String?,
    val updatedAtMs: Long,
)

/** [sinceMs] is where counting began: the window start, or the last schedule change if later. */
data class Adherence(val taken: Int, val scheduled: Int, val sinceMs: Long)

/** Slot arithmetic in the zone passed in, so 08:00 is 08:00 wherever the phone is. */
object MedicationPlan {
    /** Days a weekday mask can leave between two slots, plus one. */
    private const val LOOKAHEAD_DAYS = 8L

    fun localOf(ms: Long, zone: ZoneId): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)

    private fun reminding(meds: List<Medication>) = meds.filter { it.active && it.remind && !it.schedule.asNeeded }

    private fun slotsFrom(m: Medication, from: LocalDate, days: Long, zone: ZoneId): Sequence<MedicationSlot> =
        (0..days).asSequence()
            .flatMap { m.schedule.slotsOn(from.plusDays(it), zone) }
            .filter { it.atMs >= m.scheduleFromMs }

    /** Per medication, the newest slot past [handled] that has rung by [nowMs]. */
    fun due(
        meds: List<Medication>,
        handled: LocalDateTime,
        nowMs: Long,
        zone: ZoneId,
    ): List<Pair<Medication, MedicationSlot>> {
        val nowLocal = localOf(nowMs, zone)
        if (!nowLocal.isAfter(handled)) return emptyList()
        val today = nowLocal.toLocalDate()
        val from = maxOf(handled.toLocalDate(), today.minusDays(LOOKAHEAD_DAYS)).minusDays(1)
        val days = ChronoUnit.DAYS.between(from, today)
        return reminding(meds).mapNotNull { m ->
            slotsFrom(m, from, days, zone)
                .filter { it.local.isAfter(handled) && !it.local.isAfter(nowLocal) && it.atMs <= nowMs }
                .lastOrNull()
                ?.let { m to it }
        }
    }

    /** When the next reminder rings, never before [nowMs]; null when none is scheduled. */
    fun next(meds: List<Medication>, handled: LocalDateTime, nowMs: Long, zone: ZoneId): Long? {
        val nowLocal = localOf(nowMs, zone)
        return reminding(meds).mapNotNull { m ->
            val s = slotsFrom(m, handled.toLocalDate().minusDays(1), LOOKAHEAD_DAYS + 1, zone)
                .firstOrNull { it.local.isAfter(handled) } ?: return@mapNotNull null
            when {
                s.atMs > nowMs -> s.atMs
                !s.local.isAfter(nowLocal) -> nowMs
                // The repeated hour of a DST overlap: ring at the second pass of that wall time.
                else -> ZonedDateTime.of(s.local, zone).withLaterOffsetAtOverlap().toInstant().toEpochMilli()
                    .coerceAtLeast(nowMs)
            }
        }.minOrNull()
    }

    /** The first slot after [nowMs], for the list; null for as-needed or archived. */
    fun nextDue(m: Medication, nowMs: Long, zone: ZoneId): MedicationSlot? {
        if (!m.active || m.schedule.asNeeded) return null
        val today = localOf(nowMs, zone).toLocalDate()
        return slotsFrom(m, today, LOOKAHEAD_DAYS, zone).firstOrNull { it.atMs > nowMs }
    }

    fun slotsOn(m: Medication, date: LocalDate, zone: ZoneId): List<MedicationSlot> =
        m.schedule.slotsOn(date, zone).filter { it.atMs >= m.scheduleFromMs }

    /** Taken against the slots the current schedule set since [fromMs]; null for as-needed. */
    fun adherence(
        m: Medication,
        intakes: List<MedicationIntake>,
        fromMs: Long,
        nowMs: Long,
        zone: ZoneId,
    ): Adherence? {
        if (m.schedule.asNeeded) return null
        val since = maxOf(fromMs, m.scheduleFromMs)
        val first = localOf(since, zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(first, localOf(nowMs, zone).toLocalDate()).coerceAtLeast(0)
        val scheduled = (0..days).sumOf { d ->
            m.schedule.slotsOn(first.plusDays(d), zone).count { it.atMs in since..nowMs }
        }
        val taken = intakes.count {
            val at = it.scheduledMs
            it.medicationId == m.id && it.status == IntakeStatus.TAKEN && at != null && at in since..nowMs
        }
        return Adherence(taken, scheduled, since)
    }
}
