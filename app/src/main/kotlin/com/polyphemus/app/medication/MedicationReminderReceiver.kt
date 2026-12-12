package com.polyphemus.app.medication

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.polyphemus.app.PolyphemusApplication
import kotlinx.coroutines.launch
import timber.log.Timber

/** App-internal: the reminder's own ring and its Taken / Skip / Snooze actions. */
class MedicationReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val medId = intent.getLongExtra(MedicationReminders.EXTRA_MEDICATION, -1L)
        val slotMs = intent.getLongExtra(MedicationReminders.EXTRA_SLOT, -1L)
        val acts = action == MedicationReminders.ACTION_TAKEN || action == MedicationReminders.ACTION_SKIP ||
            action == MedicationReminders.ACTION_SNOOZE
        if (action != MedicationReminders.ACTION_RING && !(acts && medId > 0 && slotMs > 0)) return
        runOnApp(context) { r -> if (acts) r.act(action, medId, slotMs) else r.sync() }
    }
}

/** A wall-clock or zone change moves every local slot, so the one alarm is re-armed. */
class MedicationClockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_TIME_CHANGED && intent.action != Intent.ACTION_TIMEZONE_CHANGED) return
        runOnApp(context) { it.sync() }
    }
}

/** An extension: `goAsync` is only legal on the receiver currently inside `onReceive`. */
private fun BroadcastReceiver.runOnApp(context: Context, body: suspend (MedicationReminders) -> Unit) {
    val container = (context.applicationContext as PolyphemusApplication).container
    val pending = goAsync()
    container.appScope.launch {
        try {
            body(container.medicationReminders)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Timber.tag("Medication").w(e, "medication reminder action failed")
        } finally {
            pending.finish()
        }
    }
}
