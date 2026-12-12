package com.polyphemus.calc

import com.polyphemus.core.model.CurveEvent
import com.polyphemus.core.model.UiText
import com.polyphemus.inference.InferenceControllerDefaults
import kotlin.math.ceil
import kotlin.math.max

/** null ⇒ no selected model. */
fun interface BackendInfoSource {
    suspend fun current(): BackendInfo?
}

/** Sequences the §3.6 fail-closed bolus pipeline; terminal value is advice, nothing actuates. */
class DoseAdvisor(
    private val bolus: BolusCalculator,
    private val anchorSource: AnchorInfoSource,
    private val iobSource: IobSource,
    private val backendSource: BackendInfoSource,
    /** Read once per recommendation, pinned onto every roll; disclosed provenance, not a gate. */
    private val smoothingWindowSource: suspend () -> Int = { InferenceControllerDefaults.SAVGOL_WINDOW },
) {

    suspend fun recommendBolus(
        nowMs: Long,
        announced: List<CurveEvent>,
        config: CalcConfig,
        // Off by default; the app engages it only for its user-acknowledged total-silence mode.
        bypassDegeneracyGate: Boolean = false,
    ): AdviceResult {
        val anchor = anchorSource.current(nowMs)
        val iob = iobSource.snapshot(nowMs)
        val backend = backendSource.current()

        // §3.6-E: a missing or disagreeing backend fails closed.
        if (backend == null) {
            return AdviceResult.Refused(listOf(UiText.res(R.string.calc_no_selected_model)))
        }
        if (backend.blind) {
            return AdviceResult.Refused(listOf(BLIND_MODEL_REFUSAL))
        }
        if (!backend.trustworthy) {
            return AdviceResult.Refused(
                listOf(UiText.res(R.string.calc_backend_untrusted, backend.backend.toString())),
            )
        }

        // Resolved here, not at construction: a mid-search Settings edit could split last_bg.
        val smoothing = InferenceControllerDefaults.nearestSmoothingStop(
            runCatching { smoothingWindowSource() }.getOrNull() ?: InferenceControllerDefaults.SAVGOL_WINDOW,
        )
        val result = bolus.search(rollStartMs = nowMs, announced = announced, config = config, smoothingWindow = smoothing)

        val degen = Rails.baselineDegeneracy(result.baseline)
        if (!bypassDegeneracyGate && degen is RailVerdict.Block) return AdviceResult.Refused(listOf(degen.reason))

        val notes = ArrayList<UiText>()

        if (config.rails.hypoTreatment && inHypoTerritory(anchor, result.baseline, config)) {
            val grams = rescueCarbs(anchor, config)
            notes.add(UiText.res(R.string.calc_hypo_path, grams.toInt()))
            val zero = result.ranked.firstOrNull { it.doseU == 0.0 } ?: Candidate(0.0, 0.0, result.baseline)
            return AdviceResult.Recommended(
                best = zero,
                ranked = result.ranked,
                card = buildCard(anchor, iob, backend, zero, nowMs, false, emptyList(), smoothing),
                railNotes = notes,
                requiresConfirmation = true, // a hypo recommendation is always acknowledged
                rescueCarbsG = grams,
            )
        }

        val zeroCandidate = result.ranked.firstOrNull { it.doseU == 0.0 } ?: Candidate(0.0, 0.0, result.baseline)
        var chosen: Candidate? = null
        // Ineligible baseline (bypassed gate) is unverified, not low; candidates keep their veto.
        val baselineVeto = if (zeroCandidate.fan.eligible) Rails.predictedLowVeto(zeroCandidate.fan, config) else RailVerdict.Pass
        if (baselineVeto is RailVerdict.Block) {
            notes.add(UiText.res(R.string.calc_all_withheld, baselineVeto.reason))
            chosen = zeroCandidate
        }
        for (c in result.ranked) {
            if (chosen != null) break
            if (c.score == Double.POSITIVE_INFINITY) continue
            val veto = Rails.predictedLowVeto(c.fan, config)
            val ceiling = Rails.iobCeiling(iob, c.doseU, config)
            if (veto is RailVerdict.Block) {
                if (c.doseU > 0.0) notes.add(UiText.res(R.string.calc_skipped_dose, fmt(c.doseU), veto.reason))
                continue
            }
            if (ceiling is RailVerdict.Block) {
                notes.add(UiText.res(R.string.calc_skipped_dose, fmt(c.doseU), ceiling.reason))
                continue
            }
            chosen = c
            break
        }
        if (chosen == null) {
            notes.add(UiText.res(R.string.calc_all_vetoed))
            chosen = zeroCandidate
        }

        val confirm = Rails.mandatoryConfirmation(iob, chosen.doseU, nowMs, config)
        val confirmReasons = ArrayList<UiText>()
        if (confirm is RailVerdict.RequireConfirm) { confirmReasons.add(confirm.reason); notes.add(confirm.reason) }
        val requiresConfirmation = confirmReasons.isNotEmpty()

        val card = buildCard(anchor, iob, backend, chosen, nowMs, requiresConfirmation, confirmReasons, smoothing)
        return AdviceResult.Recommended(
            best = chosen,
            ranked = result.ranked,
            card = card,
            railNotes = notes,
            requiresConfirmation = requiresConfirmation,
        )
    }

    private fun inHypoTerritory(anchor: AnchorInfo?, baseline: PredFan, config: CalcConfig): Boolean {
        val nowLow = anchor?.currentBgMgdl?.let { it < config.hypoNowThresholdMgdl } ?: false
        // Off the median, like every dose-path read — band edges kept diverting to carb rescue.
        val nearLow = baseline.eligible && baseline.validatedWindow()
            .any { it.medianBg < config.hypoNowThresholdMgdl }
        return nowLow || nearLow
    }

    /** Whole grams, rounded up; no COB discount: the low was detected with that COB on board. */
    private fun rescueCarbs(anchor: AnchorInfo?, config: CalcConfig): Double {
        val current = anchor?.currentBgMgdl ?: config.target.lowMgdl
        val liftNeeded = max(config.rescueTargetLiftMgdl, config.target.targetMgdl - current)
        return max(0.0, ceil(liftNeeded / config.carbSensitivityMgdlPerG))
    }

    private fun buildCard(
        anchor: AnchorInfo?,
        iob: IobSnapshot?,
        backend: BackendInfo,
        chosen: Candidate,
        nowMs: Long,
        requiresConfirmation: Boolean,
        confirmReasons: List<UiText>,
        smoothing: Int,
    ): DecisionCard {
        val bandWidth = chosen.fan.steps.getOrNull(chosen.fan.validatedSteps - 1)?.bandWidth
            ?: chosen.fan.steps.lastOrNull()?.bandWidth
        return DecisionCard(
            ageOfLastRealReadingMin = anchor?.ageMs(nowMs)?.let { it / 60_000L },
            interpolatedFraction = anchor?.interpolatedFraction ?: 1.0,
            warmup = anchor?.warmup ?: false,
            backend = backend.backend,
            assumedIobU = iob?.iobU,
            minSinceLastLoggedDose = iob?.minSinceLastDose(nowMs),
            bandWidthMgdl = bandWidth,
            smoothingWindow = smoothing,
            requiresConfirmation = requiresConfirmation,
            confirmationReasons = confirmReasons,
        )
    }

    private fun fmt(u: Double): String = ((u * 100).toLong() / 100.0).toString()
}
