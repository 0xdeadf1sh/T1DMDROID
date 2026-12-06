package com.t1dm.inference

import com.t1dm.core.model.LoraGuardVerdict
import com.t1dm.core.model.MaskGeometry
import com.t1dm.core.model.UiText

/** overrideAtMs clears ABSENT/BLOCKED/INCONCLUSIVE for its row only, never history-edit refusal. */
fun loraAttachRefusal(
    verdict: LoraGuardVerdict,
    overrideAtMs: Long?,
    historyMutatedAtMs: Long?,
    fittedAtMs: Long,
    why: String = "",
    kind: MaskGeometry = MaskGeometry.FORECAST,
): UiText? {
    // Never overridable (edit after override unweighed); fittedAtMs==0 means imported, not old.
    if (fittedAtMs > 0L && historyMutatedAtMs != null && historyMutatedAtMs > fittedAtMs) {
        return UiText.res(R.string.inference_lora_history_edited)
    }
    // The probe measures a forecast; a fill never reaches the dose calculator.
    if (overrideAtMs != null || kind != MaskGeometry.FORECAST) return null
    return when (verdict) {
        LoraGuardVerdict.PASS -> null
        LoraGuardVerdict.ABSENT -> UiText.res(R.string.inference_lora_unchecked)
        LoraGuardVerdict.BLOCKED ->
            if (why.isBlank()) UiText.res(R.string.inference_lora_blocked) else UiText.raw(why)
        LoraGuardVerdict.INCONCLUSIVE ->
            if (why.isBlank()) UiText.res(R.string.inference_lora_inconclusive) else UiText.raw(why)
    }
}
