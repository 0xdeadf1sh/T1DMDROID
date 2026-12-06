package com.t1dm.app.lab

import com.t1dm.app.R
import com.t1dm.core.common.NativeCore
import com.t1dm.core.model.UiText
import com.t1dm.core.model.LoraConfig
import com.t1dm.core.model.targetBits
import com.t1dm.core.model.LoraGuardVerdict
import com.t1dm.inference.loraAttachRefusal
import com.t1dm.core.model.MaskGeometry
import com.t1dm.core.model.LoraObjective
import com.t1dm.core.model.LoraTrainOpts
import com.t1dm.core.model.MaskSpan
import com.t1dm.data.PromoteResult
import com.t1dm.data.T1dmRepository
import com.t1dm.data.db.BgInfillEntity
import com.t1dm.data.db.toBlob
import com.t1dm.data.db.toDoubleList
import com.t1dm.data.db.LoraEntity
import com.t1dm.core.model.SpanLinePreview
import com.t1dm.inference.R as InfR
import com.t1dm.feature.models.LoraAdapter
import com.t1dm.feature.models.LoraFitSpec
import com.t1dm.feature.models.loraMetricLine
import com.t1dm.inference.BgHistoryProvider
import com.t1dm.inference.BgSeries
import com.t1dm.inference.InferenceController
import com.t1dm.inference.ModelChannels
import java.io.File
import kotlin.math.min

/** Adapters and BG-panel fills. Writes lora rows, verdicts, bg_infill, cgm_reading, exports. */
class LabController(
    private val native: NativeCore,
    private val controller: InferenceController,
    private val repository: T1dmRepository,
    private val history: BgHistoryProvider,
    private val channels: suspend (Long, Int) -> ModelChannels,
    private val adaptersDir: () -> File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun adaptersOf(modelId: String): List<LoraAdapter> =
        runCatching { repository.lorasFor(modelId).map { it.toUi() } }.getOrElse { emptyList() }

    /** Stores the adapter DETACHED; [onReplay]/[onEpoch] run on this coroutine's own thread. */
    suspend fun fit(
        modelId: String,
        spec: LoraFitSpec,
        onReplay: ((done: Int, total: Int) -> Unit)? = null,
        onEpoch: ((epoch: Int, epochs: Int) -> Unit)? = null,
    ): UiText {
        val desc = controller.descriptorOf(modelId) ?: return UiText.res(R.string.app_lab_model_not_loaded)
        val head = desc.head ?: return UiText.res(R.string.app_lab_no_head_fit)
        // RMSE and DTS read horizons only a forecast has; a fill fits on pinball alone.
        val objective = if (spec.kind == MaskGeometry.FORECAST) spec.objective else LoraObjective.DOSE_RESPONSE
        val windows = controller.loraSamples(modelId, spec.windows, spec.kind, onReplay)
        val samples = windows.samples
        if (samples.size < 16) return UiText.plural(R.plurals.app_lab_too_few_windows, samples.size)
        val config = LoraConfig(
            rank = spec.rank,
            alpha = spec.rank * 2.0,
            targetHidden = spec.targetHidden,
            targetL0 = spec.targetL0,
            targetL1 = spec.targetL1,
            targetL2 = spec.targetL2,
        )
        val opts = LoraTrainOpts(
            epochs = spec.epochs,
            lr = 3e-3,
            holdoutFrac = 0.25,
            weightDecay = 1e-4,
            seed = clock(),
            objective = objective,
        )
        val result = controller.trainLora(modelId, samples, config, opts) { epoch, epochs, _, _ ->
            onEpoch?.invoke(epoch, epochs)
        }
        check(result.weights.headSha256 == head.sha256) {
            "the fit produced an adapter for another head"
        }
        val now = clock()
        repository.saveLora(
            LoraEntity(
                modelId = modelId,
                name = spec.name,
                blob = native.loraSerialize(result.weights),
                rank = config.rank,
                alpha = config.alpha,
                targets = config.targetBits(),
                nParams = result.weights.params.size,
                nTrain = result.report.nTrain,
                nHoldout = result.report.nHoldout,
                epochs = result.report.epochsRun,
                holdoutBefore = result.report.holdoutLossBefore,
                holdoutAfter = result.report.holdoutLossAfter,
                improved = result.report.improved,
                attached = false,
                createdAtMs = now,
                updatedAtMs = now,
                // Every input to the verdict, not just the verdict: a ratio hides which side moved.
                guardVerdict = (result.report.guard?.verdict ?: LoraGuardVerdict.ABSENT).name,
                guardWindows = result.report.guard?.nWindows ?: 0,
                guardFrozenMgdl = result.report.guard?.frozenResponseMgdl ?: 0.0,
                guardAdaptedMgdl = result.report.guard?.adaptedResponseMgdl ?: 0.0,
                guardRetention = result.report.guard?.retention ?: 0.0,
                guardSignAgreement = result.report.guard?.signAgreement ?: 0.0,
                guardWhy = result.report.guard?.why.orEmpty(),
                nPaired = result.report.nPaired,
                distillScale = result.report.distillScale,
                fittedAtMs = now,
                objective = result.report.objective.name,
                // SQLite stores NaN as NULL; say so here rather than let the column decide.
                metricBefore = result.report.metricBefore.takeIf { it.isFinite() },
                metricAfter = result.report.metricAfter.takeIf { it.isFinite() },
                kind = spec.kind.name,
            ),
        )
        val r = result.report
        val parts = mutableListOf(
            UiText.res(R.string.app_lab_fit_windows, r.nTrain, r.nHoldout, windows.nAtEvent),
            UiText.raw(loraMetricLine(r.objective, r.metricBefore, r.metricAfter)),
        )
        if (r.improved) {
            parts[1] = UiText.Join(listOf(parts[1], UiText.res(R.string.app_lab_fit_best_epoch, r.bestEpoch)), " ")
        } else {
            parts += UiText.res(R.string.app_lab_fit_no_gain)
        }
        if (r.nEpochsGated > 0) parts += UiText.plural(R.plurals.app_lab_fit_epochs_gated, r.nEpochsGated)
        return UiText.Join(parts, " | ")
    }

    suspend fun attach(modelId: String, id: Long): UiText? {
        val row = repository.loraById(id) ?: return UiText.res(InfR.string.inference_lora_gone)
        // Checked before the gate: an unloadable blob attaches clean, then runs as NOTHING.
        val head = controller.descriptorOf(modelId)?.head
            ?: return UiText.res(InfR.string.inference_lora_no_head)
        val w = native.loraDeserialize(row.blob) ?: return UiText.res(InfR.string.inference_lora_wont_load)
        if (w.headSha256 != head.sha256) return UiText.res(InfR.string.inference_lora_other_head)
        // Sites are written with the weights; a mismatch means edited/restored without them.
        if (w.config.targetBits() != row.targets) return UiText.res(InfR.string.inference_lora_sites_mismatch)
        // Structural, not a disabled button: a composable-only gate is one deeplink from bypass.
        val refusal = row.attachRefusal()
        if (refusal != null) return refusal
        repository.attachLora(id, modelId, row.kindOf().name, clock())
        return null
    }

    /** Only writer of a verdict besides fit; else an imported adapter sits ABSENT forever. */
    suspend fun probe(
        modelId: String,
        id: Long,
        windows: Int = 200,
        onReplay: ((done: Int, total: Int) -> Unit)? = null,
    ): UiText {
        val row = repository.loraById(id) ?: return UiText.res(InfR.string.inference_lora_gone)
        val desc = controller.descriptorOf(modelId) ?: return UiText.res(R.string.app_lab_model_not_loaded)
        val head = desc.head ?: return UiText.res(R.string.app_lab_no_head_fit)
        val w = native.loraDeserialize(row.blob) ?: return UiText.res(InfR.string.inference_lora_wont_load)
        // A verdict measured against another head describes an adapter that can never run here.
        if (w.headSha256 != head.sha256) return UiText.res(InfR.string.inference_lora_other_head)
        // The probe is a forecast whatever the adapter's kind: the guard reads a horizon.
        val samples = controller.loraSamples(modelId, windows, MaskGeometry.FORECAST, onReplay).samples
        val report = controller.guardAdapter(modelId, w, samples)
        repository.setLoraGuard(
            id = id,
            verdict = report.verdict.name,
            windows = report.nWindows,
            frozenMgdl = report.frozenResponseMgdl,
            adaptedMgdl = report.adaptedResponseMgdl,
            retention = report.retention,
            signAgreement = report.signAgreement,
            why = report.why,
            nowMs = clock(),
        )
        if (report.why.isNotBlank()) return UiText.raw(report.why)
        return UiText.plural(R.plurals.app_lab_probe_verdict, report.nWindows, report.verdict.name.lowercase(), report.nWindows)
    }

    /** [typedName] checked here, not the dialog: composable-only confirm is one deeplink away. */
    suspend fun overrideGuard(id: Long, typedName: String): UiText? {
        val row = repository.loraById(id) ?: return UiText.res(InfR.string.inference_lora_gone)
        if (typedName.trim() != row.name) return UiText.res(R.string.app_lab_type_name_to_override)
        repository.setLoraGuardOverride(id, clock())
        return null
    }

    suspend fun detach(modelId: String) {
        repository.detachLoras(modelId, clock())
    }

    suspend fun rename(id: Long, name: String) {
        repository.renameLora(id, name, clock())
    }

    suspend fun delete(id: Long) {
        repository.deleteLora(id)
    }

    suspend fun export(id: Long): UiText {
        val row = repository.loraById(id) ?: return UiText.res(InfR.string.inference_lora_gone)
        val dir = adaptersDir().apply { mkdirs() }
        // A model id comes from a descriptor the app did not write; `../` in one would escape.
        fun safe(v: String) = v.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "adapter" }
        val file = File(dir, "${safe(row.modelId)}-${safe(row.name)}$EXT")
        return runCatching {
            file.writeBytes(row.blob)
            UiText.raw(file.absolutePath)
        }.getOrElse { UiText.res(R.string.app_lab_export_failed, it.message.toString()) }
    }

    suspend fun import(modelId: String): UiText {
        val head = controller.descriptorOf(modelId)?.head
            ?: return UiText.res(InfR.string.inference_lora_no_head)
        val files = adaptersDir().listFiles { f -> f.isFile && f.name.endsWith(EXT) }.orEmpty()
        if (files.isEmpty()) return UiText.res(R.string.app_lab_no_files, EXT, adaptersDir().absolutePath)
        val have = repository.lorasFor(modelId).map { it.blob.toList() }.toSet()
        var added = 0
        var refused = 0
        for (f in files) {
            val bytes = runCatching { f.readBytes() }.getOrNull() ?: continue
            // Refused here rather than stored to fail silently at the next forecast.
            val w = native.loraDeserialize(bytes)
            if (w == null) { refused++; continue }
            // Same-shaped weights from another head would decode plausibly wrong.
            if (w.headSha256 != head.sha256) { refused++; continue }
            if (bytes.toList() in have) continue
            val now = clock()
            repository.saveLora(
                LoraEntity(
                    modelId = modelId,
                    name = f.name.removeSuffix(EXT).substringAfter("$modelId-", f.name.removeSuffix(EXT)),
                    blob = bytes,
                    rank = w.config.rank,
                    alpha = w.config.alpha,
                    // From the blob, not assumed: imported adapter touches only fitted sites.
                    targets = w.config.targetBits(),
                    nParams = w.params.size,
                    nTrain = 0,
                    nHoldout = 0,
                    epochs = 0,
                    holdoutBefore = Double.NaN,
                    holdoutAfter = Double.NaN,
                    improved = false,
                    attached = false,
                    createdAtMs = now,
                    updatedAtMs = now,
                ),
            )
            added++
        }
        return if (refused > 0) {
            UiText.res(R.string.app_lab_imported_refused, added, refused)
        } else {
            UiText.res(R.string.app_lab_imported, added)
        }
    }

    data class Gap(val startMs: Long, val endMs: Long, val steps: Int)

    /** Reconstructs one span, stores fill; [geometry] from caller (SPEC/inference.md §4). */
    suspend fun runSpan(modelId: String, startMs: Long, endMs: Long, geometry: MaskGeometry): UiText {
        val gap = Gap(startMs = startMs, endMs = endMs, steps = ((endMs - startMs) / STEP_MS).toInt())
        val desc = controller.descriptorOf(modelId) ?: return UiText.res(R.string.app_lab_model_not_loaded)
        // This shape's own adapter; refuse rather than fall back and store the wrong output.
        val attached = repository.attachedLora(modelId, geometry)
        val lora = if (attached == null) {
            null
        } else {
            // loraDeserialize returns null, not throws; unhandled, runMasked uses FROZEN silently.
            runCatching { native.loraDeserialize(attached.blob) }.getOrNull()
                ?: return UiText.res(R.string.app_lab_adapter_unreadable)
        }
        val s = desc.patchSize
        val nCtx = desc.minContextPatches
        val steps = nCtx * s
        val dense = history.recentBgSeries(steps * 3, steps) ?: return UiText.res(R.string.app_lab_not_enough_history)
        val gapStart = ((gap.startMs - dense.gridStartMs) / STEP_MS).toInt()
        val gapEnd = ((gap.endMs - dense.gridStartMs) / STEP_MS).toInt()
        if (gapStart < 0 || gapEnd > dense.mgdl.size) return UiText.res(R.string.app_lab_gap_outside)
        val trailing = min(dense.mgdl.size - gapEnd, steps / 3)
        // Align last, re-check after: clamping post-align undoes it when the window can't slide.
        val from = alignedWindowOrigin(
            preferred = gapEnd + trailing - steps,
            gridStartMs = dense.gridStartMs,
            size = dense.mgdl.size,
            steps = steps,
            patchSize = s,
        ) ?: return UiText.res(R.string.app_lab_not_enough_history)
        val to = from + steps
        if (gapStart < from || gapEnd > to) return UiText.res(R.string.app_lab_gap_no_fit)
        // A residue would mask a different stretch than the finger drew: refused, not rounded.
        if ((gapStart - from) % s != 0 || (gapEnd - from) % s != 0) {
            return UiText.res(R.string.app_lab_span_off_patch)
        }

        // Forecast != masked span: future zone masked by construction, never written.
        if (geometry == MaskGeometry.FORECAST) {
            val series = BgSeries(
                dense.mgdl.copyOfRange(from, to),
                anchorTsMs = dense.gridStartMs + (to - 1).toLong() * STEP_MS,
                gridStartMs = dense.gridStartMs + from.toLong() * STEP_MS,
            )
            val ch = runCatching { channels(series.gridStartMs, steps) }
                .getOrElse { ModelChannels.zero(steps) }
            val out = controller.runMasked(
                modelId = modelId,
                series = series,
                channels = ch,
                future = null,
                spans = emptyList(),
                withForecast = true,
                lora = lora,
                synthetic = false,
            )
            return if (out.status.name != "OK") {
                UiText.res(R.string.app_lab_refused, out.status.name.lowercase().replace('_', ' '))
            } else {
                UiText.res(R.string.app_lab_forecast_drawn)
            }
        }

        val firstPatch = (gapStart - from) / s
        val lastPatch = (gapEnd - 1 - from) / s
        // LEFT edge is a BACKCAST (SPEC/inference.md §7.4): drawable, refused at promotion.
        if (firstPatch < 0 || (firstPatch == 0 && geometry != MaskGeometry.BACKCAST)) {
            return UiText.res(R.string.app_lab_gap_at_edge)
        }
        if (lastPatch >= nCtx - 1) return UiText.res(R.string.app_lab_gap_at_edge)
        val span = MaskSpan(firstPatch, lastPatch - firstPatch + 1)
        if (span.length > desc.maxMaskedPatches) {
            return UiText.res(R.string.app_lab_gap_too_long, desc.maxMaskedPatches)
        }
        // Past the sampler's longest span, model still answers; fan hides off-distribution.
        if (span.length > desc.maskSpanMax) {
            return UiText.plural(R.plurals.app_lab_gap_spans, span.length, span.length, desc.maskSpanMax)
        }

        val series = BgSeries(
            dense.mgdl.copyOfRange(from, to),
            anchorTsMs = dense.gridStartMs + (to - 1).toLong() * STEP_MS,
            gridStartMs = dense.gridStartMs + from.toLong() * STEP_MS,
        )
        val ch = runCatching { channels(series.gridStartMs, steps) }
            .getOrElse { ModelChannels.zero(steps) }
        val out = controller.runMasked(
            modelId = modelId,
            series = series,
            channels = ch,
            future = null,
            spans = listOf(span),
            withForecast = false,
            lora = lora,
            synthetic = false,
        )
        if (out.status.name != "OK") {
            return UiText.res(R.string.app_lab_refused, out.status.name.lowercase().replace('_', ' '))
        }
        val rows = ArrayList<BgInfillEntity>(gap.steps)
        val now = clock()
        val spanStartStep = span.startPatch * s
        out.forecast.medianBg.forEachIndexed { i, v ->
            val step = from + spanStartStep + i
            val ts = dense.gridStartMs + step.toLong() * STEP_MS
            if (ts in gap.startMs until gap.endMs) {
                // Whole fan, both spaces: only place it survives; τ slider reads emitted level.
                val mgdlFan = List(N_QUANTILES) { k -> out.forecast.bandsMgdl[i * N_QUANTILES + k] }
                val riskFan = List(N_QUANTILES) { k -> out.forecast.qTauRisk[i * N_QUANTILES + k] }
                rows.add(
                    BgInfillEntity(
                        ts = ts,
                        mgdl = v,
                        // Central 90 % is the outer pair, columns 0 and 6; 1 and 5 are τ.10/τ.90.
                        lo90 = mgdlFan.first(),
                        hi90 = mgdlFan.last(),
                        modelId = modelId,
                        createdAtMs = now,
                        // One run is one span; promotion and demotion act on the span.
                        spanStartMs = gap.startMs,
                        bandsMgdl = mgdlFan.toBlob(),
                        bandsRisk = riskFan.toBlob(),
                        tau = 0.5,
                    ),
                )
            }
        }
        if (rows.isEmpty()) return UiText.res(R.string.app_lab_nothing_to_fill)
        if (!repository.saveInfill(rows)) return UiText.res(R.string.app_lab_span_already_promoted)
        return UiText.plural(R.plurals.app_lab_filled_steps, rows.size)
    }

    /** Moves the line to the fan's τ-th quantile; no re-run, traces the already-emitted fan. */
    suspend fun retau(spanStartMs: Long, tau: Double): UiText {
        val rows = repository.infillSpan(spanStartMs)
        if (rows.isEmpty()) return UiText.res(R.string.app_lab_span_gone)
        if (rows.any { it.promotedAtMs != null }) return UiText.res(R.string.app_lab_span_promoted_demote)
        val line = lineAt(rows, tau) ?: return UiText.res(R.string.app_lab_fill_predates_fan)
        if (!repository.retauInfillSpan(spanStartMs, tau, line)) return UiText.res(R.string.app_lab_span_gone)
        return UiText.res(R.string.app_lab_tau, "%.2f".format(tau))
    }

    /** [retau]'s line without storing it — what the slider draws while the thumb is down. */
    suspend fun previewTau(spanStartMs: Long, tau: Double): SpanLinePreview? {
        val rows = repository.infillSpan(spanStartMs)
        if (rows.isEmpty() || rows.any { it.promotedAtMs != null }) return null
        val line = lineAt(rows, tau) ?: return null
        return SpanLinePreview(
            spanStartMs = spanStartMs,
            tau = tau,
            mgdl = rows.mapIndexed { i, r -> r.ts to line[i] }.toMap(),
        )
    }

    /** Read a span's own fan at [tau], in risk space, through the descriptor that produced it. */
    private suspend fun lineAt(rows: List<BgInfillEntity>, tau: Double): List<Double>? {
        val desc = controller.descriptorOf(rows.first().modelId) ?: return null
        val fan = ArrayList<Double>(rows.size * N_QUANTILES)
        for (r in rows) {
            val slot = r.bandsRisk.toDoubleList()
            if (slot.size != N_QUANTILES) return null
            fan.addAll(slot)
        }
        val line = runCatching { native.bandLineAt(desc, fan, tau) }.getOrNull() ?: return null
        return line.takeIf { it.size == rows.size }
    }

    suspend fun discard(spanStartMs: Long): UiText = UiText.res(
        if (repository.discardInfillSpan(spanStartMs)) R.string.app_lab_fill_discarded else R.string.app_lab_span_promoted,
    )

    suspend fun promote(spanStartMs: Long): UiText =
        when (val r = repository.promoteInfillSpan(spanStartMs, clock())) {
            is PromoteResult.Promoted -> UiText.plural(R.plurals.app_lab_promoted_steps, r.steps)
            is PromoteResult.Refused -> r.why
        }

    suspend fun demote(spanStartMs: Long): UiText =
        when (val r = repository.demoteInfillSpan(spanStartMs, clock())) {
            is PromoteResult.Promoted -> UiText.plural(R.plurals.app_lab_demoted_steps, r.steps)
            is PromoteResult.Refused -> r.why
        }

    /** Newest first. */
    fun spans(fromMs: Long, toMs: Long) = repository.observeReconstructedSpans(fromMs, toMs)

    suspend fun spanSize(spanStartMs: Long): Int = repository.reconstructedSpanSize(spanStartMs)

    private fun LoraEntity.toUi() = LoraAdapter(
        id = id,
        modelId = modelId,
        name = name,
        rank = rank,
        nParams = nParams,
        nTrain = nTrain,
        nHoldout = nHoldout,
        holdoutBefore = holdoutBefore,
        holdoutAfter = holdoutAfter,
        improved = improved,
        attached = attached,
        updatedAtMs = updatedAtMs,
        // The same predicate [attach] enforces; the panel renders it, it does not decide it.
        attachRefusal = attachRefusal(),
        guardRetention = guardRetention,
        guardWindows = guardWindows,
        guardFrozenMgdl = guardFrozenMgdl,
        guardAdaptedMgdl = guardAdaptedMgdl,
        guardOverridden = guardOverrideAtMs != null,
        objective = objective?.let { runCatching { LoraObjective.valueOf(it) }.getOrNull() },
        metricBefore = metricBefore,
        metricAfter = metricAfter,
        kind = kindOf(),
    )

    // An unknown name fails closed to FORECAST, the one kind the dose check still gates.
    private fun LoraEntity.kindOf(): MaskGeometry =
        runCatching { MaskGeometry.valueOf(kind) }.getOrDefault(MaskGeometry.FORECAST)

    private fun LoraEntity.attachRefusal(): UiText? = loraAttachRefusal(
        verdict = runCatching { LoraGuardVerdict.valueOf(guardVerdict) }.getOrDefault(LoraGuardVerdict.ABSENT),
        overrideAtMs = guardOverrideAtMs,
        historyMutatedAtMs = historyMutatedAtMs,
        fittedAtMs = fittedAtMs,
        why = guardWhy,
        kind = kindOf(),
    )

    private companion object {
        const val STEP_MS = 300_000L
        const val EXT = ".t1dmlora"

        /** `SPEC/invariants.md` §6. */
        const val N_QUANTILES = 7
    }
}

/** Window origin on an ABSOLUTE patch boundary; gridStartMs need not align. Null if none fits. */
internal fun alignedWindowOrigin(
    preferred: Int,
    gridStartMs: Long,
    size: Int,
    steps: Int,
    patchSize: Int,
): Int? {
    if (steps <= 0 || patchSize <= 0 || size < steps) return null
    val stepMs = 300_000L
    val patchMs = patchSize.toLong() * stepMs
    fun slipSteps(f: Int): Int {
        val originMs = gridStartMs + f.toLong() * stepMs
        return ((((originMs % patchMs) + patchMs) % patchMs) / stepMs).toInt()
    }
    var from = preferred.coerceIn(0, size - steps)
    from -= slipSteps(from)
    if (from < 0) from += patchSize
    if (from + steps > size) from -= patchSize
    if (from < 0 || from + steps > size) return null
    return from
}
