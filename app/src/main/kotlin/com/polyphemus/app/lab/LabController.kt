package com.polyphemus.app.lab

import com.polyphemus.app.R
import com.polyphemus.core.common.NativeCore
import com.polyphemus.core.model.UiText
import com.polyphemus.core.model.LoraConfig
import com.polyphemus.core.model.targetBits
import com.polyphemus.core.model.LoraGuardVerdict
import com.polyphemus.inference.loraAttachRefusal
import com.polyphemus.core.model.LoraObjective
import com.polyphemus.core.model.LoraTrainOpts
import com.polyphemus.data.PolyphemusRepository
import com.polyphemus.data.db.LoraEntity
import com.polyphemus.inference.R as InfR
import com.polyphemus.feature.models.LoraAdapter
import com.polyphemus.feature.models.LoraFitSpec
import com.polyphemus.feature.models.loraMetricLine
import com.polyphemus.inference.InferenceController
import java.io.File

/** Forecast adapters. Writes lora rows, their verdicts, and exports. */
class LabController(
    private val native: NativeCore,
    private val controller: InferenceController,
    private val repository: PolyphemusRepository,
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
        val windows = controller.loraSamples(modelId, spec.windows, onReplay)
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
            objective = spec.objective,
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
        repository.attachLora(id, modelId, clock())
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
        val samples = controller.loraSamples(modelId, windows, onReplay).samples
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
    )

    private fun LoraEntity.attachRefusal(): UiText? = loraAttachRefusal(
        verdict = runCatching { LoraGuardVerdict.valueOf(guardVerdict) }.getOrDefault(LoraGuardVerdict.ABSENT),
        overrideAtMs = guardOverrideAtMs,
        historyMutatedAtMs = historyMutatedAtMs,
        fittedAtMs = fittedAtMs,
        why = guardWhy,
    )

    private companion object {
        const val EXT = ".t1dmlora"
    }
}
