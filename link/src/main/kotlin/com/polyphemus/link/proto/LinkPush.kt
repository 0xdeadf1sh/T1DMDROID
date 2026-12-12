package com.polyphemus.link.proto

import com.polyphemus.core.model.AlertBand
import com.polyphemus.core.model.ForecastStatus

/** The glance, SPEC/link.md §5.3; [LinkCodec] serialises it, the session seals it. */
data class LinkPush(
    /** mg/dL. */
    val bgMgdl: Int?,
    /** 0.1 mg/dL/min. */
    val trendTenths: Int?,
    /** The direction the phone draws beside the reading; null when it draws none. */
    val bgTrend: LinkTrend?,
    /** [bgTrend] is the phone's fit, the sensor having reported no rate. */
    val bgTrendFitted: Boolean,
    /** Age of the last MEASURED reading, ms. */
    val readingAgeMs: Long,
    val alertBand: AlertBand?,
    val forecastStatus: ForecastStatus?,
    /** Median at the horizon end, mg/dL. */
    val fcEndMgdl: Int?,
    /** 5-min steps. */
    val fcHorizonSteps: Int,
    val fcTrend: LinkTrend,
    /** At most [MAX_SUMMARY] bytes. */
    val summary: String,
    val status: LinkStatus,
    /** Sealed as its own record, just before the glance. */
    val outlook: LinkOutlook,
) {
    companion object {
        const val MAX_SUMMARY = 40
    }
}

/** Ordinal is the wire value. */
enum class LinkTrend { FLAT, RISING, FALLING, RISING_FAST, FALLING_FAST }

/** SPEC/link.md §5.8; [etaMs] runs from the push to the first step out, HYPO and HYPER only. */
data class LinkOutlook(val state: State, val etaMs: Long = 0L) {
    /** Ordinal is the wire value. */
    enum class State { VOID, STABLE, UNSURE, HYPO, HYPER }
}

/** lowPowerSuspending: phone suspended the 5-min scheduler, a frozen glance is expected. */
data class LinkStatus(
    val stale: Boolean = false,
    val signalLoss: Boolean = false,
    val warmup: Boolean = false,
    val predictedLowCrossing: Boolean = false,
    val predictedHighCrossing: Boolean = false,
    val alarmActive: Boolean = false,
    val forecastUnavailable: Boolean = false,
    val lowPowerSuspending: Boolean = false,
)
