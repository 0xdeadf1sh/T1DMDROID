package com.polyphemus.feature.health

import com.polyphemus.core.model.MeasureUnit
import com.polyphemus.core.model.MeasureUnits
import com.polyphemus.core.model.Measurement
import com.polyphemus.core.model.MeasurementForm
import com.polyphemus.core.model.MeasurementRefusal
import com.polyphemus.core.model.MeasurementSource
import com.polyphemus.core.model.MeasurementType
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** The form's text as typed; [tsMs] is the instant for every form but sleep. */
data class EntryDraft(
    val primary: String = "",
    val secondary: String = "",
    val pulse: String = "",
    val volumeMl: String = "",
    val abvPct: String = "",
    val note: String = "",
    val tsMs: Long,
    val wakeDate: LocalDate,
    val bed: LocalTime,
    val wake: LocalTime,
) {
    companion object {
        fun now(nowMs: Long, zone: ZoneId): EntryDraft {
            val at = Instant.ofEpochMilli(nowMs).atZone(zone).truncatedTo(ChronoUnit.MINUTES)
            return EntryDraft(
                tsMs = at.toInstant().toEpochMilli(),
                wakeDate = at.toLocalDate(),
                bed = LocalTime.of(23, 0),
                wake = at.toLocalTime(),
            )
        }

        /** From a stored row in [unit]; a sleep row wakes at its bed plus its minutes. */
        fun of(row: Measurement, type: MeasurementType, unit: MeasureUnit, zone: ZoneId): EntryDraft {
            val bedAt = Instant.ofEpochMilli(row.tsMs).atZone(zone)
            val wakeAt = Instant.ofEpochMilli(row.tsMs + (row.value * 60_000.0).toLong()).atZone(zone)
            val isSleep = type.form == MeasurementForm.SLEEP
            return EntryDraft(
                primary = if (isSleep) "" else unit.format(row.value),
                secondary = row.value2?.let { unit.format(it) }.orEmpty(),
                note = row.note.orEmpty(),
                tsMs = row.tsMs,
                wakeDate = if (isSleep) wakeAt.toLocalDate() else bedAt.toLocalDate(),
                bed = bedAt.toLocalTime(),
                wake = if (isSleep) wakeAt.toLocalTime() else bedAt.toLocalTime(),
            )
        }
    }
}

enum class EntryProblem { RANGE, RANGE2, BP_ORDER, PULSE_RANGE, ABV_RANGE, FUTURE }

sealed interface EntryResult {
    /** Canonical units; [pulse] lands as its own row at [tsMs]. */
    data class Ok(val tsMs: Long, val value: Double, val value2: Double?, val pulse: Double?, val note: String?) :
        EntryResult

    /** [lo], [hi] and [unit] are display text for the refused field's range. */
    data class Refused(val problem: EntryProblem, val lo: String = "", val hi: String = "", val unit: String = "") :
        EntryResult

    data object Incomplete : EntryResult
}

/** Accepts a decimal comma, since de, fr and tr keyboards type one. */
internal fun number(text: String): Double? =
    text.trim().replace(',', '.').takeIf { it.isNotEmpty() }?.toDoubleOrNull()

private fun rangeOf(problem: EntryProblem, r: ClosedFloatingPointRange<Double>, unit: MeasureUnit) =
    EntryResult.Refused(problem, unit.format(r.start), unit.format(r.endInclusive), unit.symbol)

/** A typo guard, never a judgement: the registry's range, a future instant, BP order. */
fun parseEntry(type: MeasurementType, unit: MeasureUnit, d: EntryDraft, zone: ZoneId, nowMs: Long): EntryResult {
    val note = d.note.trim().takeIf { it.isNotEmpty() }
    var tsMs = d.tsMs
    val value: Double
    var value2: Double? = null
    var pulse: Double? = null
    when (type.form) {
        MeasurementForm.SINGLE -> value = unit.toCanonical(number(d.primary) ?: return EntryResult.Incomplete)
        MeasurementForm.BLOOD_PRESSURE -> {
            value = unit.toCanonical(number(d.primary) ?: return EntryResult.Incomplete)
            value2 = unit.toCanonical(number(d.secondary) ?: return EntryResult.Incomplete)
            if (d.pulse.isNotBlank()) {
                val pt = MeasurementType.PULSE
                val p = number(d.pulse)
                if (p == null || pt.refusal(p, null) != null) {
                    return rangeOf(EntryProblem.PULSE_RANGE, pt.range, pt.canonical)
                }
                pulse = p
            }
        }
        MeasurementForm.SLEEP -> {
            val (bed, wake) = MeasurementType.sleepSpan(d.wakeDate, d.wake, d.bed, zone)
            if (wake > nowMs) return EntryResult.Refused(EntryProblem.FUTURE)
            tsMs = bed
            value = MeasurementType.minutesBetween(bed, wake)
        }
        MeasurementForm.ALCOHOL -> {
            val vol = number(d.volumeMl)
            val abv = number(d.abvPct)
            value = if (vol != null && abv != null) {
                if (abv !in MeasurementType.ABV_RANGE) {
                    return rangeOf(EntryProblem.ABV_RANGE, MeasurementType.ABV_RANGE, MeasureUnits.ABV)
                }
                MeasurementType.ethanolGrams(vol, abv)
            } else {
                unit.toCanonical(number(d.primary) ?: return EntryResult.Incomplete)
            }
        }
    }
    if (tsMs > nowMs) return EntryResult.Refused(EntryProblem.FUTURE)
    return when (type.refusal(value, value2)) {
        null -> EntryResult.Ok(tsMs, value, value2, pulse, note)
        MeasurementRefusal.BP_ORDER -> EntryResult.Refused(EntryProblem.BP_ORDER)
        MeasurementRefusal.SECOND_OUT_OF_RANGE, MeasurementRefusal.SECOND_MISSING ->
            rangeOf(EntryProblem.RANGE2, type.range2!!, unit)
        MeasurementRefusal.OUT_OF_RANGE, MeasurementRefusal.NOT_FINITE -> rangeOf(EntryProblem.RANGE, type.range, unit)
    }
}

/** "128/84" for a pair; the unit symbol is the caller's. */
fun formatValue(m: Measurement, unit: MeasureUnit): String =
    unit.format(m.value) + (m.value2?.let { "/" + unit.format(it) } ?: "")

/** A camera row is not the user's own entry: it may be deleted, not edited. */
fun editable(m: Measurement): Boolean = m.source == MeasurementSource.MANUAL

/** Marks every row once any row of the type came from somewhere other than the form. */
fun showsSource(rows: List<Measurement>): Boolean = rows.any { it.source != MeasurementSource.MANUAL }

enum class HealthWindow(val days: Int?) {
    D7(7), D30(30), D90(90), Y1(365), ALL(null);

    val ms: Long? get() = days?.let { it * 86_400_000L }
}

/** Age bucket: (unit, count); unit 0 = now, 1 = min, 2 = h, 3 = d. */
fun ageOf(tsMs: Long, nowMs: Long): Pair<Int, Long> {
    val min = (nowMs - tsMs).coerceAtLeast(0L) / 60_000L
    return when {
        min < 1 -> 0 to 0L
        min < 60 -> 1 to min
        min < 48 * 60 -> 2 to min / 60
        else -> 3 to min / (24 * 60)
    }
}
