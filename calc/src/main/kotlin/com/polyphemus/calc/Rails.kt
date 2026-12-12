package com.polyphemus.calc

import com.polyphemus.core.model.UiText

/** §3.6-C: an enabled rail BLOCKS on bad input; a disabled one no-ops, the only way it passes. */
sealed interface RailVerdict {
    data object Pass : RailVerdict

    data class Block(val rail: String, val reason: UiText) : RailVerdict

    data class RequireConfirm(val rail: String, val reason: UiText) : RailVerdict

    val blocking: Boolean get() = this is Block
    val needsConfirm: Boolean get() = this is RequireConfirm
}

object Rails {

    /** §3.6-B/-C: gates the whole recommendation, never disableable; degenerate is unscoreable. */
    fun baselineDegeneracy(baseline: PredFan): RailVerdict {
        val name = "degeneracy"
        return when (baseline.eligibility) {
            ForecastEligibility.ELIGIBLE -> RailVerdict.Pass
            ForecastEligibility.MISSING ->
                RailVerdict.Block(name, UiText.res(R.string.calc_rail_no_forecast))
            ForecastEligibility.STALE ->
                RailVerdict.Block(name, UiText.res(R.string.calc_rail_stale))
            ForecastEligibility.DEGENERATE ->
                RailVerdict.Block(name, UiText.res(R.string.calc_rail_degenerate, baseline.worstStatus.toString()))
        }
    }

    /** §3.6-C: reads MEDIAN over VALIDATED window, less cautious; hypo term/gate remain. */
    fun predictedLowVeto(fan: PredFan, config: CalcConfig): RailVerdict {
        val name = "predicted-low"
        if (!config.rails.predictedLowVeto) return RailVerdict.Pass
        if (!fan.eligible) {
            return RailVerdict.Block(name, UiText.res(R.string.calc_rail_unverified_low, fan.eligibility.toString()))
        }
        val window = fan.validatedWindow()
        if (window.isEmpty()) {
            return RailVerdict.Block(name, UiText.res(R.string.calc_rail_no_validated_window))
        }
        val idx = fan.firstMedianBelow(config.predictedLowThresholdMgdl)
        if (idx != null) {
            val mins = (idx.toLong() * fan.stepMs) / 60_000L
            val low = window[idx].medianBg.toInt()
            val floor = config.predictedLowThresholdMgdl.toInt()
            return RailVerdict.Block(name, UiText.res(R.string.calc_rail_predicted_low, low, mins, floor))
        }
        return RailVerdict.Pass
    }

    /** §3.6-C: fail-closed, unknown IOB with nonzero dose blocks, a forgotten log under-counts. */
    fun iobCeiling(iob: IobSnapshot?, candidateU: Double, config: CalcConfig): RailVerdict {
        val name = "iob-ceiling"
        if (!config.rails.iobCeiling) return RailVerdict.Pass
        if (candidateU <= 0.0) return RailVerdict.Pass
        val iobU = iob?.bolusIobU
            ?: return RailVerdict.Block(name, UiText.res(R.string.calc_rail_iob_unknown))
        val total = iobU + candidateU
        if (total > config.iobCeilingU) {
            return RailVerdict.Block(
                name,
                UiText.res(R.string.calc_rail_iob_ceiling, fmt(iobU), fmt(candidateU), fmt(total), fmt(config.iobCeilingU)),
            )
        }
        return RailVerdict.Pass
    }

    /** §3.6-F. IOB comes from logged doses only, so a stale log silently under-counts. */
    fun mandatoryConfirmation(iob: IobSnapshot?, candidateU: Double, nowMs: Long, config: CalcConfig): RailVerdict {
        val name = "log-gap"
        if (!config.rails.mandatoryConfirmation) return RailVerdict.Pass
        if (candidateU <= 0.0) return RailVerdict.Pass
        val lastTs = iob?.lastLoggedDoseTsMs
        if (lastTs == null) {
            return RailVerdict.RequireConfirm(name, UiText.res(R.string.calc_rail_no_dose_logged))
        }
        val gap = nowMs - lastTs
        if (gap > config.longGapSinceLogMs) {
            val mins = gap / 60_000L
            return RailVerdict.RequireConfirm(name, UiText.res(R.string.calc_rail_log_gap, mins))
        }
        return RailVerdict.Pass
    }

    private fun fmt(u: Double): String = ((u * 100).toLong() / 100.0).toString()
}
