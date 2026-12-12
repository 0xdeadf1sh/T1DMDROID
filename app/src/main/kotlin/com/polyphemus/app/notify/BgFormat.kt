package com.polyphemus.app.notify

import com.polyphemus.app.R
import com.polyphemus.core.common.KovatchevScale
import com.polyphemus.core.model.UiText
import com.polyphemus.core.model.UnitSpace

/** Kovatchev goes through KovatchevScale (§5), not native f: headless surfaces carry no lambda. */
object BgFormat {

    fun value(bgMgdl: Int?, unit: UnitSpace): String {
        if (bgMgdl == null) return "--"
        return when (unit) {
            UnitSpace.MgDl -> bgMgdl.toString()
            UnitSpace.MmolL -> String.format("%.1f", bgMgdl / 18.0182)
            // Symmetrised about ~112.5 mg/dL, sign carries the meaning; 2 dp matches the axis.
            UnitSpace.Kovatchev -> String.format("%+.2f", KovatchevScale.f(bgMgdl.toDouble()))
        }
    }

    /** U+2007 FIGURE SPACE is digit-width: it holds Kovatchev's sign column open in the others. */
    private val SIGN_PAD = Char(0x2007).toString()

    fun valueSignAligned(bgMgdl: Int?, unit: UnitSpace): String {
        val v = value(bgMgdl, unit)
        return if (v.startsWith('+') || v.startsWith('-')) v else SIGN_PAD + v
    }

    fun unitLabel(unit: UnitSpace): UiText = when (unit) {
        UnitSpace.MgDl -> UiText.raw("mg/dL")
        UnitSpace.MmolL -> UiText.raw("mmol/L")
        UnitSpace.Kovatchev -> UiText.res(R.string.app_unit_risk)
    }

    /** Empty where no rate was measured; callers must not lay out a space around it. */
    fun arrow(trend: GlanceTrend?): String = when (trend) {
        GlanceTrend.RISING_FAST -> "⇈"
        GlanceTrend.RISING -> "↗"
        GlanceTrend.FLAT -> "→"
        GlanceTrend.FALLING -> "↘"
        GlanceTrend.FALLING_FAST -> "⇊"
        null -> ""
    }

    fun age(ageMs: Long): UiText {
        val totalMin = ageMs / 60_000L
        return when {
            totalMin <= 0L -> UiText.res(R.string.app_age_now)
            totalMin < 60L -> UiText.res(R.string.app_age_m, totalMin)
            else -> UiText.res(R.string.app_age_hm, totalMin / 60L, totalMin % 60L)
        }
    }

    fun ageShort(ageMs: Long): UiText {
        val s = ageMs / 1000L
        return when {
            s < 1 -> UiText.res(R.string.app_age_just_now)
            s < 60 -> UiText.res(R.string.app_age_s, s)
            s < 3600 -> UiText.res(R.string.app_age_m, s / 60)
            else -> UiText.res(R.string.app_age_hm, s / 3600, (s % 3600) / 60)
        }
    }

    fun crossingLine(c: PredictiveCrossing): UiText {
        val low = c.kind == PredictiveCrossing.Kind.HYPO
        val eta = if (c.etaMin <= 5) 5 else c.etaMin
        return UiText.res(if (low) R.string.app_crossing_low else R.string.app_crossing_high, eta)
    }
}
