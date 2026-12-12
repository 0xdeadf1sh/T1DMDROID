package com.polyphemus.inference

import com.polyphemus.core.common.NativeCore
import com.polyphemus.core.common.NativeHead
import com.polyphemus.core.model.UiText
import timber.log.Timber
import kotlin.math.abs

/** Re-runnable BG heads, one per model, opened from the artifact's side file; only when adapted. */
class HeadCache(private val native: NativeCore) {

    sealed interface State {
        data class Ready(val head: NativeHead, val maxDelta: Double) : State

        /** No side file, or none declared: the model runs, adapters do not. */
        data object Absent : State

        data class Unusable(val why: UiText) : State
    }

    private val states = HashMap<String, State>()

    /** Opened on first use. Never throws. */
    @Synchronized
    fun stateOf(bundle: ModelBundle): State = states.getOrPut(bundle.id) { open(bundle) }

    /** Call when the artifact is replaced or deleted. */
    @Synchronized
    fun evict(modelId: String) {
        (states.remove(modelId) as? State.Ready)?.head?.close()
    }

    @Synchronized
    fun closeAll() {
        states.values.filterIsInstance<State.Ready>().forEach { it.head.close() }
        states.clear()
    }

    /** Releases any head it replaces; the native buffer is ours to free. */
    private fun set(modelId: String, next: State) {
        (states[modelId] as? State.Ready)
            ?.takeIf { (next as? State.Ready)?.head !== it.head }
            ?.head?.close()
        states[modelId] = next
    }

    private fun open(bundle: ModelBundle): State {
        val spec = bundle.descriptor.head ?: return State.Absent
        val file = bundle.head ?: return State.Absent
        val bytes = runCatching { file.readBytes() }.getOrElse {
            return State.Unusable(UiText.res(R.string.inference_head_unreadable, it.message.toString()))
        }
        val head = native.headOpen(bytes, spec)
            ?: return State.Unusable(UiText.res(R.string.inference_head_mismatch))
        return State.Ready(head, maxDelta = Double.NaN)
    }

    /** True while a model's head owes a parity check; caller pays step states only if needed. */
    @Synchronized
    fun needsVerify(bundle: ModelBundle): Boolean =
        (stateOf(bundle) as? State.Ready)?.maxDelta?.isNaN() == true

    /** Once per model; stepStates is the head's own over hidden. TOL: fp32-vs-fp64 only. */
    @Synchronized
    fun verify(bundle: ModelBundle, stepStates: List<Double>?, headRaw: FloatArray, nPatches: Int) {
        val state = stateOf(bundle) as? State.Ready ?: return
        if (!state.maxDelta.isNaN()) return // already verified
        val steps = stepStates ?: run {
            set(bundle.id, State.Unusable(UiText.res(R.string.inference_head_no_hidden)))
            return
        }
        val ours = runCatching { state.head.forward(steps, nPatches) }.getOrElse {
            set(bundle.id, State.Unusable(UiText.res(R.string.inference_head_forward_failed, it.message.toString())))
            return
        }
        var worst = 0.0
        if (ours.size != headRaw.size) {
            set(bundle.id, State.Unusable(UiText.res(R.string.inference_head_size, ours.size, headRaw.size)))
            return
        }
        for (i in ours.indices) worst = maxOf(worst, abs(ours[i] - headRaw[i].toDouble()))
        set(
            bundle.id,
            if (worst.isFinite() && worst <= TOL) {
                Timber.tag(TAG).i("head parity for %s: max|d| = %.3e", bundle.id, worst)
                State.Ready(state.head, worst)
            } else {
                State.Unusable(UiText.res(R.string.inference_head_disagrees, "%.3e".format(worst)))
            },
        )
    }

    private companion object {
        const val TAG = "HeadCache"
        const val TOL = 1e-3
    }
}
