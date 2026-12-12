package com.polyphemus.feature.analyze

import com.polyphemus.analyze.face.CaptureDate
import java.time.LocalDate

/** A number typed into a field: nothing yet, a value in range, or text that is neither. */
internal sealed interface Typed<out T> {
    object Empty : Typed<Nothing>

    data class Ok<T>(val value: T) : Typed<T>

    object Bad : Typed<Nothing>
}

/** Year and month typed for a capture date; [date] is set only when both are valid. */
internal data class DateEntry(val date: CaptureDate?, val yearBad: Boolean, val monthBad: Boolean)

/** Free-text numbers; no character is dropped, so `45,5` is 45.5 and `4a5` is [Typed.Bad]. */
internal object NumberText {
    private val DECIMAL = Regex("""^(\d+([.,]\d*)?|[.,]\d+)$""")
    private val INTEGER = Regex("""^\d+$""")

    /** `,` and `.` both mark the decimals: keyboards of different locales send either. */
    fun decimal(text: String, range: ClosedFloatingPointRange<Double>): Typed<Double> {
        val t = text.trim()
        if (t.isEmpty()) return Typed.Empty
        if (!DECIMAL.matches(t)) return Typed.Bad
        val v = t.replace(',', '.').toDoubleOrNull() ?: return Typed.Bad
        return if (v in range) Typed.Ok(v) else Typed.Bad
    }

    fun integer(text: String, range: IntRange): Typed<Int> {
        val t = text.trim()
        if (t.isEmpty()) return Typed.Empty
        if (!INTEGER.matches(t)) return Typed.Bad
        val v = t.toIntOrNull() ?: return Typed.Bad
        return if (v in range) Typed.Ok(v) else Typed.Bad
    }

    /** A year from 1826 to [today]'s, and optionally a month not after [today]'s. */
    fun date(year: String, month: String, today: LocalDate): DateEntry {
        val y = integer(year, CaptureDate.FIRST_YEAR..today.year)
        val lastMonth = if ((y as? Typed.Ok)?.value == today.year) today.monthValue else 12
        val m = integer(month, 1..lastMonth)
        val date = (y as? Typed.Ok)?.value?.takeIf { m !is Typed.Bad }
            ?.let { CaptureDate.ofUser(it, (m as? Typed.Ok)?.value, today) }
        return DateEntry(date, y is Typed.Bad, m is Typed.Bad)
    }
}
