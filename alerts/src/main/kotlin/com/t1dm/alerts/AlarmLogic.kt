package com.t1dm.alerts

import com.t1dm.core.model.isRealMeasurement
import com.t1dm.core.model.AlertBand
import com.t1dm.core.model.AlertThresholds
import com.t1dm.core.model.CgmReading
import com.t1dm.core.model.ReadingFlag
import com.t1dm.core.model.ReadingProvenance
import com.t1dm.core.model.UiText

/** §3.6-A: only MEASURED, warm-up-cleared readings raise or clear an alarm; gap-fill never does. */
internal fun CgmReading.isEligibleMeasured(): Boolean =
    isRealMeasurement(provenance, flag) && bgMgdl != null

internal fun AlertBand.severity(): AlarmSeverity = when (this) {
    AlertBand.URGENT_LOW, AlertBand.URGENT_HIGH -> AlarmSeverity.CRITICAL
    AlertBand.LOW, AlertBand.HIGH, AlertBand.IN_RANGE -> AlarmSeverity.WARNING
}

internal fun isLowOrFalling(reading: CgmReading, config: AlarmConfig): Boolean {
    val low = reading.bgMgdl
        ?.let { config.thresholds.bandFor(it) }
        ?.let { it == AlertBand.URGENT_LOW || it == AlertBand.LOW }
        ?: false
    val falling = reading.trendTenthsPerMin
        ?.let { it <= config.fallingTrendThresholdTenths }
        ?: false
    return low || falling
}

internal fun thresholdMessage(band: AlertBand, bgMgdl: Int, t: AlertThresholds): UiText = when (band) {
    AlertBand.URGENT_LOW -> UiText.res(R.string.alerts_msg_below, bgMgdl, t.urgentLowMgdl)
    AlertBand.LOW -> UiText.res(R.string.alerts_msg_below, bgMgdl, t.lowMgdl)
    AlertBand.HIGH -> UiText.res(R.string.alerts_msg_at_above, bgMgdl, t.highMgdl)
    AlertBand.URGENT_HIGH -> UiText.res(R.string.alerts_msg_at_above, bgMgdl, t.urgentHighMgdl)
    AlertBand.IN_RANGE -> UiText.res(R.string.alerts_msg_bg, bgMgdl)
}

internal fun overTempMessage(tempC: Double, clearC: Double): UiText =
    UiText.res(R.string.alerts_msg_overtemp, "%.1f".format(tempC), "%.0f".format(clearC))

internal fun weakSignalMessage(rssiDbm: Int, thresholdDbm: Int): UiText =
    UiText.res(R.string.alerts_msg_weak_signal, rssiDbm, thresholdDbm)

internal fun signalLossMessage(windowMin: Int, escalated: Boolean, lastBgMgdl: Int?): UiText = when {
    escalated && lastBgMgdl != null -> UiText.res(R.string.alerts_msg_loss_escalated_last, windowMin, lastBgMgdl)
    escalated -> UiText.res(R.string.alerts_msg_loss_escalated, windowMin)
    lastBgMgdl != null -> UiText.res(R.string.alerts_msg_loss_last, windowMin, lastBgMgdl)
    else -> UiText.res(R.string.alerts_msg_loss, windowMin)
}
