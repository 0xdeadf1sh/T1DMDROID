package com.polyphemus.app.notify

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import com.polyphemus.app.R
import com.polyphemus.core.i18n.localized
import com.polyphemus.alerts.AlertActuatorConfig
import com.polyphemus.alerts.AlertChannels
import com.polyphemus.alerts.VibrationActuator

/** Suppresses itself during the deterministic alarm — adds an earlier warning, never mutes one. */
class PredictiveAlertPresenter(
    context: Context,
    private val fullScreenIntent: () -> PendingIntent?,
    private val contentIntent: () -> PendingIntent?,
) {
    private val app = context.applicationContext
    private val nm = app.getSystemService(NotificationManager::class.java)
    private val vibrations = VibrationActuator(app)

    /** The crossing last announced, so a steady prediction does not re-buzz each cycle. */
    private var lastKey: String? = null

    /** Returns true while the alert is showing. */
    fun update(
        glance: BgGlance,
        config: AlertActuatorConfig,
        alarmCriticalActive: Boolean,
        accentArgb: Int,
    ): Boolean {
        val urgent = glance.urgent
        if (urgent == null || alarmCriticalActive || !nm.areNotificationsEnabled()) {
            nm.cancel(TAG, ID)
            lastKey = null
            return false
        }
        val key = "${urgent.kind}:${urgent.thresholdMgdl}"
        val channels = AlertChannels.ensure(app, config)
        val res = app.localized().resources
        val title = res.getString(
            if (urgent.kind == PredictiveCrossing.Kind.HYPO) R.string.app_predict_urgent_low else R.string.app_predict_urgent_high,
        )
        val body = res.getString(
            R.string.app_predict_body,
            urgent.projectedMgdl,
            urgent.etaMin.coerceAtLeast(5),
            urgent.thresholdMgdl,
        )
        val builder = Notification.Builder(app, channels.critical)
            .setSmallIcon(NotificationIcons.res())
            .setColor(accentArgb)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent())
        fullScreenIntent()?.let { builder.setFullScreenIntent(it, true) }
        nm.notify(TAG, ID, builder.build())

        if (key != lastKey) {
            vibrations.buzz(config.criticalVibration)
            lastKey = key
        }
        return true
    }

    fun clear() {
        nm.cancel(TAG, ID)
        lastKey = null
    }

    private companion object {
        const val TAG = "predict"
        const val ID = 4103
    }
}
