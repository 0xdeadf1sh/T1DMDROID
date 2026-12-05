package com.t1dm.app.notify

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import com.t1dm.core.model.AlertBand
import com.t1dm.core.model.PredictedTime
import com.t1dm.core.model.UnitSpace
import kotlin.math.roundToInt

/** Predictive gated in [BgGlanceComputer]: ineligible forecast shows BG+trend, not an ETA. */
class LiveNotificationPresenter(
    context: Context,
    private val channelId: String,
    private val contentIntent: PendingIntent?,
) {
    private val app = context.applicationContext

    fun build(
        glance: BgGlance,
        unit: UnitSpace,
        accentArgb: Int,
        predictedTime: PredictedTime?,
        /** Wall ms of the next TIMED cycle; null in ADAPTIVE, which has no schedule to count to. */
        nextForecastAtMs: Long?,
    ): Notification {
        val title = titleLine(glance, unit)
        val body = bodyLine(glance, predictedTime, nextForecastAtMs)
        return Notification.Builder(app, channelId)
            .setSmallIcon(NotificationIcons.res())
            .setColor(accentArgb)
            .setColorized(false)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setOngoing(true)
            .setOnlyAlertOnce(true) // the alarm path owns sound
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(contentIntent)
            .build()
    }

    private fun titleLine(glance: BgGlance, unit: UnitSpace): String {
        if (!glance.hasReading) return "No reading yet"
        val v = BgFormat.value(glance.bgMgdl, unit)
        val arrow = BgFormat.arrow(glance.trend).let { if (it.isEmpty()) "" else "$it " }
        return "${statusToken(glance)} | $v $arrow${BgFormat.unitLabel(unit)}"
    }

    private fun bodyLine(glance: BgGlance, predictedTime: PredictedTime?, nextForecastAtMs: Long?): String {
        val age = when {
            glance.signalLoss -> "Signal lost ${BgFormat.ageShort(glance.readingAgeMs)}"
            !glance.hasReading -> "Scanning"
            else -> "Updated ${BgFormat.ageShort(glance.readingAgeMs)}"
        }
        val forecast = when {
            glance.approaching != null -> BgFormat.crossingLine(glance.approaching)
            glance.warmup -> "Collecting context"
            glance.forecastEligible && glance.fcEndMgdl != null -> "Forecast: ${glance.summary}"
            glance.forecastUnavailable -> "Forecast unavailable"
            else -> null
        }
        val circadian = predictedTime?.let { circadianLine(it) }
        val next = nextForecastAtMs?.let { nextForecastLine(it) }
        return listOfNotNull(age, forecast, circadian, next).joinToString("\n")
    }

    private fun nextForecastLine(atMs: Long): String {
        val remSec = ((atMs - System.currentTimeMillis()).coerceAtLeast(0L) / 1000L).toInt()
        val m = remSec / 60
        val s = remSec % 60
        val rem = if (m >= 1) "${m}m ${s}s" else "${s}s"
        return "Next forecast in $rem"
    }

    private fun circadianLine(t: PredictedTime): String {
        val hf = ((t.predictedHour % 24.0) + 24.0) % 24.0
        val h = hf.toInt()
        val m = ((hf - h) * 60.0).toInt().coerceIn(0, 59)
        val conf = (t.resultantR.coerceIn(0.0, 1.0) * 100.0).roundToInt()
        return "Model clock ~%02d:%02d (%d%%)".format(h, m, conf)
    }
}

/** Fail-closed: warmup/ineligible forecast reads VOID; matches [BgGlanceComputer.status]. */
internal fun statusToken(glance: BgGlance): String = when {
    !glance.stale && (glance.band == AlertBand.LOW || glance.band == AlertBand.URGENT_LOW) -> "HYPO NOW"
    !glance.stale && (glance.band == AlertBand.HIGH || glance.band == AlertBand.URGENT_HIGH) -> "HYPER NOW"
    glance.warmup || glance.forecastUnavailable || !glance.forecastEligible -> "VOID"
    glance.unsure -> "UNSURE"
    glance.approaching != null ->
        if (glance.approaching!!.kind == PredictiveCrossing.Kind.HYPO) "HYPO" else "HYPER"
    else -> "STABLE"
}
