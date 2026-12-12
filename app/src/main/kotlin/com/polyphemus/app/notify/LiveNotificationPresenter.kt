package com.polyphemus.app.notify

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import com.polyphemus.app.R
import com.polyphemus.core.i18n.localized
import com.polyphemus.core.i18n.resolve
import com.polyphemus.core.model.AlertBand
import com.polyphemus.core.model.PredictedTime
import com.polyphemus.core.model.UiText
import com.polyphemus.core.model.UnitSpace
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
        val res = app.localized().resources
        val title = titleLine(res, glance, unit)
        val body = bodyLine(res, glance, predictedTime, nextForecastAtMs)
        val chip = chipText(glance, unit)?.resolve(res)
        val promoted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
            app.getSystemService(NotificationManager::class.java).canPostPromotedNotifications()
        val b = Notification.Builder(app, channelId)
        if (promoted && chip != null) {
            // EXTRA_REQUEST_PROMOTED_ONGOING: constant and setter are 36.1, absent from 36 stubs.
            b.extras.putBoolean("android.requestPromotedOngoing", true)
            b.setSmallIcon(NotificationIcons.res()).setShortCriticalText(chip)
        } else if (glance.hasReading) {
            b.setSmallIcon(bgIcon(BgFormat.value(glance.bgMgdl, unit)))
        } else {
            b.setSmallIcon(NotificationIcons.res())
        }
        return b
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

    private var iconText: String? = null
    private var icon: Icon? = null

    /** Status-bar fallback where no chip shows: the BG number drawn as the small icon. */
    private fun bgIcon(text: String): Icon {
        icon?.takeIf { iconText == text }?.let { return it }
        val px = 96
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
            textSize = px.toFloat()
        }
        val w = paint.measureText(text)
        if (w > px) paint.textSize *= px / w
        val fm = paint.fontMetrics
        Canvas(bmp).drawText(text, px / 2f, px / 2f - (fm.ascent + fm.descent) / 2f, paint)
        return Icon.createWithBitmap(bmp).also { iconText = text; icon = it }
    }

    private fun titleLine(res: Resources, glance: BgGlance, unit: UnitSpace): String {
        if (!glance.hasReading) return res.getString(R.string.app_notif_no_reading_yet)
        val v = BgFormat.value(glance.bgMgdl, unit)
        val arrow = BgFormat.arrow(glance.trend).let { if (it.isEmpty()) "" else "$it " }
        return "${statusToken(glance).resolve(res)} | $v $arrow${BgFormat.unitLabel(unit).resolve(res)}"
    }

    private fun bodyLine(res: Resources, glance: BgGlance, predictedTime: PredictedTime?, nextForecastAtMs: Long?): String {
        val age = when {
            glance.signalLoss -> res.getString(R.string.app_notif_signal_lost, BgFormat.ageShort(glance.readingAgeMs).resolve(res))
            !glance.hasReading -> res.getString(R.string.app_notif_scanning)
            else -> res.getString(R.string.app_notif_updated, BgFormat.ageShort(glance.readingAgeMs).resolve(res))
        }
        val forecast = when {
            glance.approaching != null -> BgFormat.crossingLine(glance.approaching).resolve(res)
            glance.warmup -> res.getString(R.string.app_notif_collecting_context)
            glance.forecastEligible && glance.fcEndMgdl != null ->
                res.getString(R.string.app_notif_forecast, glance.summary.resolve(res))
            glance.forecastUnavailable -> res.getString(R.string.app_notif_forecast_unavailable)
            else -> null
        }
        val circadian = predictedTime?.let { circadianLine(res, it) }
        val next = nextForecastAtMs?.let { nextForecastLine(res, it) }
        return listOfNotNull(age, forecast, circadian, next).joinToString("\n")
    }

    private fun nextForecastLine(res: Resources, atMs: Long): String {
        val remSec = ((atMs - System.currentTimeMillis()).coerceAtLeast(0L) / 1000L).toInt()
        val m = remSec / 60
        val s = remSec % 60
        val rem = if (m >= 1) res.getString(R.string.app_notif_rem_ms, m, s) else res.getString(R.string.app_notif_rem_s, s)
        return res.getString(R.string.app_notif_next_forecast, rem)
    }

    private fun circadianLine(res: Resources, t: PredictedTime): String {
        val hf = ((t.predictedHour % 24.0) + 24.0) % 24.0
        val h = hf.toInt()
        val m = ((hf - h) * 60.0).toInt().coerceIn(0, 59)
        val conf = (t.resultantR.coerceIn(0.0, 1.0) * 100.0).roundToInt()
        return res.getString(R.string.app_notif_model_clock, "%02d:%02d".format(h, m), conf)
    }
}

/** Status-bar chip; forecast only if §3.6-eligible. HyperOS fits ~15 chars right of the camera. */
internal fun chipText(glance: BgGlance, unit: UnitSpace): UiText? {
    if (!glance.hasReading) return null
    val arrow = BgFormat.arrow(glance.trend)
    val bg = BgFormat.value(glance.bgMgdl, unit).let { if (arrow.isEmpty()) it else "$it $arrow" }
    val fc = glance.fcEndMgdl
    if (!glance.forecastEligible || fc == null || glance.horizonMin <= 0) return UiText.raw(bg)
    return UiText.Join(listOf(UiText.raw("$bg ${BgFormat.value(fc, unit)}"), horizonLabel(glance.horizonMin)), " ")
}

/** Fail-closed: warmup/ineligible forecast reads VOID; matches [BgGlanceComputer.status]. */
internal fun statusToken(glance: BgGlance): UiText = UiText.res(
    when {
        !glance.stale && (glance.band == AlertBand.LOW || glance.band == AlertBand.URGENT_LOW) -> R.string.app_gly_hypo_now
        !glance.stale && (glance.band == AlertBand.HIGH || glance.band == AlertBand.URGENT_HIGH) -> R.string.app_gly_hyper_now
        glance.warmup || glance.forecastUnavailable || !glance.forecastEligible -> R.string.app_gly_void
        glance.unsure -> R.string.app_gly_unsure
        glance.approaching != null ->
            if (glance.approaching!!.kind == PredictiveCrossing.Kind.HYPO) R.string.app_gly_hypo else R.string.app_gly_hyper
        else -> R.string.app_gly_stable
    },
)
