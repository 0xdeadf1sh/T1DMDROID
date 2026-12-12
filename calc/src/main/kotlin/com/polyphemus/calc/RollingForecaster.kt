package com.polyphemus.calc

import com.polyphemus.core.common.NativeCore
import com.polyphemus.core.common.PolyphemusDispatchers
import com.polyphemus.core.model.CurveEvent
import com.polyphemus.core.model.Forecast
import com.polyphemus.core.model.ForecastStatus
import com.polyphemus.core.model.RolledForecast
import com.polyphemus.core.model.UiText
import com.polyphemus.data.curve.ChannelBuilder
import com.polyphemus.inference.BgHistoryProvider
import com.polyphemus.inference.InferenceControllerDefaults
import com.polyphemus.inference.backend.GraphIo
import kotlinx.coroutines.withContext
import timber.log.Timber

/** Median re-feed (INFERENCE.md §9), gated by degeneracy guard (§3.6-B); never throws. */
class RollingForecaster(
    private val native: NativeCore,
    private val dispatchers: PolyphemusDispatchers,
    private val channels: ChannelBuilder,
    private val history: BgHistoryProvider,
    private val selected: SelectedModelProvider,
    /** Must track the display cycle's window or the roll's last_bg drifts (INFERENCE.md §7.1). */
    private val smoothingWindowProvider: suspend () -> Int = { InferenceControllerDefaults.SAVGOL_WINDOW },
) : ForecastPort {

    override suspend fun roll(request: ForecastRequest): PredFan {
        val r = rollInternal(request)
        return when (r.eligibility) {
            ForecastEligibility.MISSING -> missing(request, r.predSteps, r.reason ?: UNAVAILABLE)
            else -> PredFan(request.candidateU, r.steps, STEP_MS, r.predSteps, r.status, r.eligibility)
        }
    }

    /** DISPLAY-ONLY: keeps valid prefix on degeneracy, .missing on no model. Never throws. */
    suspend fun rollForDisplay(nowMs: Long, requestedHours: Double): RolledForecast {
        val fullRollSteps = Math.round(requestedHours * HorizonPolicy.STEPS_PER_HOUR).toInt().coerceAtLeast(1)
        val request = ForecastRequest(
            rollStartMs = nowMs,
            fullRollSteps = fullRollSteps,
            validatedSteps = 0,
            announced = emptyList(),
            candidate = null,
            candidateU = 0.0,
        )
        val r = rollInternal(request)
        val validatedSteps = r.predSteps
        val requestedRolls = if (validatedSteps > 0) (fullRollSteps + validatedSteps - 1) / validatedSteps else 0
        val anchor = r.anchorTsMs
        if (anchor == null || (r.eligibility == ForecastEligibility.MISSING)) {
            return RolledForecast.missing(requestedHours, requestedRolls, r.reason ?: UNAVAILABLE)
        }
        val n = r.steps.size
        val median = DoubleArray(n) { r.steps[it].medianBg }
        val lower = DoubleArray(n) { r.steps[it].lowerBg }
        val upper = DoubleArray(n) { r.steps[it].upperBg }
        // Step-major; only if every step has a fan, else ragged draws mixed band counts.
        val nq = r.steps.firstOrNull()?.bandsMgdl?.size ?: 0
        val bands = if (nq > 0 && r.steps.all { it.bandsMgdl.size == nq }) {
            DoubleArray(n * nq) { i -> r.steps[i / nq].bandsMgdl[i % nq] }
        } else {
            DoubleArray(0)
        }
        val degenerate = r.eligibility == ForecastEligibility.DEGENERATE
        val eligible = r.eligibility == ForecastEligibility.ELIGIBLE
        val validHours = r.completedRolls * (validatedSteps / HorizonPolicy.STEPS_PER_HOUR.toDouble())
        val reason = when {
            degenerate -> UiText.res(R.string.calc_roll_degenerated, "%.1f".format(validHours))
            else -> null
        }
        return RolledForecast(
            anchorTsMs = anchor,
            stepMs = STEP_MS,
            medianBg = median,
            lowerBg = lower,
            upperBg = upper,
            bandsMgdl = bands,
            validatedSteps = validatedSteps,
            requestedHours = requestedHours,
            eligible = eligible,
            degenerate = degenerate,
            reason = reason,
            completedRolls = r.completedRolls,
            requestedRolls = requestedRolls,
        )
    }

    /** [anchorTsMs] is null only when no context series could be obtained. */
    private data class Rolled(
        val anchorTsMs: Long?,
        val steps: List<FanStep>,
        val status: ForecastStatus,
        val eligibility: ForecastEligibility,
        val reason: UiText?,
        val completedRolls: Int,
        /** The descriptor's validated window, one roll; 0 without a usable model. */
        val predSteps: Int,
    )

    /** Shared by dose and display paths; stops at first degeneracy, keeps the valid prefix. */
    private suspend fun rollInternal(request: ForecastRequest): Rolled {
        val model = selected.current()
            ?: return Rolled(null, emptyList(), ForecastStatus.OK, ForecastEligibility.MISSING, UiText.res(R.string.calc_roll_no_model), 0, 0)
        val desc = model.descriptor
        // Every dose would draw the same fan; refused rather than shown as a response.
        if (desc.blind && (request.candidate != null || request.announced.isNotEmpty())) {
            return Rolled(null, emptyList(), ForecastStatus.OK, ForecastEligibility.MISSING, BLIND_MODEL_REFUSAL, 0, 0)
        }
        // PREDICTION_PATCHES isn't a descriptor field; derive it from the validated horizon.
        val predPatches = desc.predictionHorizonHours * HorizonPolicy.STEPS_PER_HOUR / desc.patchSize
        val predSteps = predPatches * desc.patchSize
        if (predSteps <= 0) return Rolled(null, emptyList(), ForecastStatus.OK, ForecastEligibility.MISSING, UiText.res(R.string.calc_roll_zero_window), 0, 0)

        val minSteps = desc.minContextPatches * desc.patchSize
        val maxSteps = desc.maxContextPatches * desc.patchSize
        val series = history.dosingBgSeries(maxSteps, minSteps)
            ?: return Rolled(null, emptyList(), ForecastStatus.OK, ForecastEligibility.MISSING, UiText.plural(R.plurals.calc_roll_collecting, minSteps), 0, predSteps)

        val nCtx = series.mgdl.size
        if (nCtx % desc.patchSize != 0 || nCtx < minSteps) {
            return Rolled(series.anchorTsMs, emptyList(), ForecastStatus.OK, ForecastEligibility.MISSING, UiText.res(R.string.calc_roll_bad_context, nCtx), 0, predSteps)
        }

        // Re-anchors on the pred-zone start, else bucketize rounds to idx<0 (curve.rs), fail-open.
        val predZoneStartMs = series.gridStartMs + nCtx.toLong() * STEP_MS
        val candShift = predZoneStartMs - request.rollStartMs
        val shiftedCandidate = request.candidate?.map { it.copy(startMs = it.startMs + candShift) }
        val future = channels.futureOverrides(predZoneStartMs, request.fullRollSteps, request.announced, shiftedCandidate)
        val ctx0 = channels.contextChannels(series.gridStartMs, nCtx)

        // mg/dL BG; raw dose series per step, in the model's feat order.
        val bg = ArrayDeque<Double>(series.mgdl.toList())
        val doses = ctx0.series(desc.inputLayout).map { ArrayDeque<Double>(it.toList()) }
        val futureDoses = future.series(desc.inputLayout)

        val outSteps = ArrayList<FanStep>(request.fullRollSteps)
        var carrySpread = emptyList<Double>()
        val nRolls = (request.fullRollSteps + predSteps - 1) / predSteps
        // Fixed for the whole roll, else the re-fed median crosses a filter discontinuity.
        val smoothingWindow = InferenceControllerDefaults.nearestSmoothingStop(
            request.smoothingWindow
                ?: runCatching { smoothingWindowProvider() }.getOrNull()
                ?: InferenceControllerDefaults.SAVGOL_WINDOW,
        )

        for (r in 0 until nRolls) {
            val base = r * predSteps
            val pred = futureDoses.map { sliceOrPad(it, base, predSteps) }
            // The window slides by a whole horizon per roll; a gap slides out of it.
            val gaps = series.gapPatches.map { it - r * (predSteps / desc.patchSize) }.filter { it >= 0 }

            val forecast: Forecast = try {
                withContext(dispatchers.default) {
                    val built = native.buildGraphInput(
                        desc, bg.toList(), doses.map { it.toList() },
                        pred.takeUnless { desc.blind }, gaps, smoothingWindow,
                    )
                    val out = withContext(dispatchers.inference) { model.run(GraphIo.tensors(built)) }
                    // Not a fallback: `adapt` throws if an attached adapter cannot be applied.
                    val head = model.adapt(out, built) ?: out.headRaw.map { it.toDouble() }
                    native.assembleDecode(desc, head, built.anchor, carrySpread)
                }
            } catch (t: Throwable) {
                Timber.tag(TAG).w(t, "roll %d failed for candidate %s U", r, request.candidateU)
                return Rolled(series.anchorTsMs, outSteps.toList(), ForecastStatus.OK, ForecastEligibility.MISSING, UiText.res(R.string.calc_roll_forward_failed, t.message.toString()), r, predSteps)
            }

            val status = withContext(dispatchers.default) { native.forecastDegeneracyCheck(desc, forecast) }
            if (status != ForecastStatus.OK) {
                // §3.6-B: keep the valid prefix for display, but never re-feed roll r.
                return Rolled(series.anchorTsMs, outSteps.toList(), status, ForecastEligibility.DEGENERATE, null, r, predSteps)
            }

            appendWindow(forecast, predSteps, outSteps, desc.patchSize, predPatches)

            // A blind model reads these doses here, as context, once their roll is past.
            repeat(predSteps) { i ->
                if (bg.isNotEmpty()) {
                    bg.removeFirst()
                    doses.forEach { it.removeFirst() }
                }
                bg.addLast(forecast.medianBg.getOrElse(i) { forecast.medianBg.lastOrNull() ?: 120.0 })
                doses.forEachIndexed { k, q -> q.addLast(pred[k].getOrElse(i) { 0.0 }) }
            }
            // REPLACES carrySpread; folding would double-count the carry (SPEC/inference.md §9).
            carrySpread = terminalOffsets(forecast)
        }

        val trimmed = if (outSteps.size > request.fullRollSteps) outSteps.subList(0, request.fullRollSteps).toList() else outSteps.toList()
        return Rolled(series.anchorTsMs, trimmed, ForecastStatus.OK, ForecastEligibility.ELIGIBLE, null, nRolls, predSteps)
    }

    /** [f] is step-major: mg/dL median + a P·S·7 band fan. */
    private fun appendWindow(f: Forecast, predSteps: Int, out: ArrayList<FanStep>, patchSize: Int, predPatches: Int) {
        val nq = 7
        val steps = predPatches * patchSize
        for (i in 0 until minOf(predSteps, steps)) {
            if (i !in f.medianBg.indices) break
            val median = f.medianBg[i]
            // One read: the outer pair is columns 0 and 6 of these same seven.
            val fan = if (f.bandsMgdl.size >= (i + 1) * nq) {
                List(nq) { k -> f.bandsMgdl[i * nq + k] }
            } else {
                emptyList()
            }
            val lower = fan.firstOrNull() ?: median       // τ=.05
            val upper = fan.lastOrNull() ?: median        // τ=.95
            out.add(FanStep(median, lower, upper, fan))
        }
    }

    /** Per-level terminal spread `[up .75 .9 .95 | dn .25 .1 .05]` (SPEC/inference.md §9.4). */
    private fun terminalOffsets(f: Forecast): List<Double> {
        val nq = 7
        val nSpreads = nq / 2
        val steps = f.medianRisk.size
        if (steps == 0 || f.qTauRisk.size < steps * nq) return emptyList()
        val row = (steps - 1) * nq
        val med = f.qTauRisk[row + nSpreads]
        return List(nSpreads) { k -> (f.qTauRisk[row + nSpreads + 1 + k] - med).coerceAtLeast(0.0) } +
            List(nSpreads) { k -> (med - f.qTauRisk[row + nSpreads - 1 - k]).coerceAtLeast(0.0) }
    }

    private fun sliceOrPad(src: DoubleArray, from: Int, len: Int): List<Double> =
        List(len) { src.getOrElse(from + it) { 0.0 } }

    private fun missing(request: ForecastRequest, predSteps: Int, why: UiText): PredFan {
        Timber.tag(TAG).i("forecast MISSING for %s U: %s", request.candidateU, why)
        return PredFan(request.candidateU, emptyList(), STEP_MS, predSteps, ForecastStatus.OK, ForecastEligibility.MISSING)
    }

    private companion object {
        const val TAG = "DoseCalc"
        const val STEP_MS = 300_000L
        val UNAVAILABLE: UiText = UiText.res(R.string.calc_roll_unavailable)
    }
}
