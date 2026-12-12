package com.polyphemus.core.model

/** Split-conformal band recal, on device (§8.4); median never moves, fan is display-only. */

/** delta is steps*nQuantiles, step-major ascending τ, bandsMgdl layout; zeros if not sufficient. */
data class ConformalFit(
    val delta: List<Double>,
    val steps: Int,
    val nQuantiles: Int,
    val nWindows: Int,
    val nCal: Int,
    val nEval: Int,
    val nRejected: Int,
    val minCalWindows: Int,
    val sufficient: Boolean,
    val maxAbsDeltaMgdl: Double,
    val cov90Raw: Double?,
    val cov90Cal: Double?,
    val meanWidth90Raw: Double?,
    val meanWidth90Cal: Double?,
) {
    companion object {
        /** What the binding maps a core error to. */
        val NONE = ConformalFit(
            delta = emptyList(),
            steps = 0,
            nQuantiles = 0,
            nWindows = 0,
            nCal = 0,
            nEval = 0,
            nRejected = 0,
            minCalWindows = 0,
            sufficient = false,
            maxAbsDeltaMgdl = 0.0,
            cov90Raw = null,
            cov90Cal = null,
            meanWidth90Raw = null,
            meanWidth90Cal = null,
        )
    }
}

/** Only a sufficient fit is stored; a refusal leaves the previous correction untouched. */
data class BandCalibration(
    val modelId: String,
    val delta: List<Double>,
    val steps: Int,
    val nQuantiles: Int,
    val nCal: Int,
    val nEval: Int,
    val maxAbsDeltaMgdl: Double,
    val cov90Raw: Double?,
    val cov90Cal: Double?,
    val meanWidth90Raw: Double?,
    val meanWidth90Cal: Double?,
    val windowDays: Int,
    val fittedAtMs: Long,
    /** CGM source every window was scoped to; null never matches, unstamped correction stops. */
    val sourceId: String? = null,
) {
    /** Trusted only as long as the history it was fitted on; past it, the raw fan. */
    val expiresAtMs: Long get() = fittedAtMs + windowDays.toLong() * 86_400_000L

    fun expiredAt(nowMs: Long): Boolean = nowMs >= expiresAtMs

    /** By fit identity: one fit per model in flight; (modelId,fittedAtMs) decides, not delta. */
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        val o = other as? BandCalibration ?: return false
        return modelId == o.modelId && fittedAtMs == o.fittedAtMs
    }

    override fun hashCode(): Int = 31 * modelId.hashCode() + fittedAtMs.hashCode()
}

/** Conditions of the caller, not of the patient's history. */
enum class BandFitRefusal {
    /** A fit is already in flight; a second is refused outright, never queued. */
    BUSY,

    HORIZON_UNKNOWN,
}

/** refusal non-null: walk never ran, fit/counts absent not zero. Both null: walk scored nothing. */
data class BandCalibrationOutcome(
    val fit: ConformalFit?,
    val stored: Boolean,
    val nMatured: Int,
    val nIncomplete: Int,
    val refusal: BandFitRefusal? = null,
    /** The replay ran through an attached adapter, which may have trained on these windows. */
    val adapterAttached: Boolean = false,
)
