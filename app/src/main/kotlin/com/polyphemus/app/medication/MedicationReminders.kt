package com.polyphemus.app.medication

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.polyphemus.app.R
import com.polyphemus.app.bgIntent
import com.polyphemus.app.notify.NotificationIcons
import com.polyphemus.core.i18n.localized
import com.polyphemus.core.model.IntakeStatus
import com.polyphemus.core.model.MeasurementType
import com.polyphemus.core.model.Medication
import com.polyphemus.core.model.MedicationPlan
import com.polyphemus.data.PolyphemusRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One pending snooze: [slotMs] is the slot it re-presents. */
data class Snooze(val medicationId: Long, val slotMs: Long, val untilMs: Long)

/** One exact alarm for the next slot or snooze; nothing shared with the glucose alarms. */
class MedicationReminders(
    context: Context,
    private val repository: PolyphemusRepository,
    private val hideNames: suspend () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** The Medications tracker; off rings and posts nothing. */
    private val enabled: suspend () -> Boolean = { true },
) {
    private val app = context.applicationContext
    private val am = app.getSystemService(AlarmManager::class.java)
    private val nm = app.getSystemService(NotificationManager::class.java)
    private val lock = Mutex()

    /** Posts what is due since the last pass, then arms the next ring. Idempotent. */
    suspend fun sync() = lock.withLock {
        val now = clock()
        val z = zone()
        val meds = repository.medications()
        val nowLocal = MedicationPlan.localOf(now, z)
        if (!enabled()) {
            // Switched back on, nothing missed while off is owed a reminder.
            meds.forEach { cancel(it.id) }
            repository.putKv(K_HANDLED, encodeHandled(nowLocal), now)
            repository.putKv(K_SNOOZES, encodeSnoozes(emptyList()), now)
            arm(null)
            return@withLock
        }
        // First run: nothing before now is owed a reminder.
        val handled = decodeHandled(repository.getKv(K_HANDLED)) ?: nowLocal
        val (ripe, waiting) = decodeSnoozes(repository.getKv(K_SNOOZES)).partition { it.untilMs <= now }
        val byId = meds.associateBy { it.id }
        for ((m, slot) in MedicationPlan.due(meds, handled, now, z)) {
            if (repository.intakeForSlot(m.id, slot.atMs) == null) post(m, slot.atMs)
        }
        for (s in ripe) {
            val m = byId[s.medicationId]?.takeIf { it.active && it.remind } ?: continue
            if (repository.intakeForSlot(m.id, s.slotMs) == null) post(m, s.slotMs)
        }
        val nextHandled = if (nowLocal.isAfter(handled)) nowLocal else handled
        repository.putKv(K_HANDLED, encodeHandled(nextHandled), now)
        repository.putKv(K_SNOOZES, encodeSnoozes(waiting), now)
        arm(listOfNotNull(MedicationPlan.next(meds, nextHandled, now, z), waiting.minOfOrNull { it.untilMs }).minOrNull())
    }

    /** A notification action: Taken or Skip answers the slot; Snooze re-presents it later. */
    suspend fun act(action: String, medicationId: Long, slotMs: Long) {
        val now = clock()
        cancel(medicationId)
        lock.withLock {
            val rest = decodeSnoozes(repository.getKv(K_SNOOZES)).filter { it.medicationId != medicationId }
            val next = if (action == ACTION_SNOOZE) rest + Snooze(medicationId, slotMs, now + SNOOZE_MS) else rest
            repository.putKv(K_SNOOZES, encodeSnoozes(next), now)
        }
        val status = when (action) {
            ACTION_TAKEN -> IntakeStatus.TAKEN
            ACTION_SKIP -> IntakeStatus.SKIPPED
            else -> null
        }
        if (status != null) {
            repository.recordIntake(medicationId, slotMs, now, MeasurementType.tzOffsetMin(now, zone()), status, now)
        }
        sync()
    }

    /** The slot was answered in the app: its notification and any snooze go. */
    suspend fun answered(medicationId: Long) {
        cancel(medicationId)
        lock.withLock {
            val rest = decodeSnoozes(repository.getKv(K_SNOOZES)).filter { it.medicationId != medicationId }
            repository.putKv(K_SNOOZES, encodeSnoozes(rest), clock())
        }
    }

    fun cancel(medicationId: Long) {
        runCatching { nm.cancel(TAG, medicationId.toInt()) }
    }

    private suspend fun post(m: Medication, slotMs: Long) {
        ensureChannel()
        val res = app.localized().resources
        val time = MedicationPlan.localOf(slotMs, zone()).format(TIME)
        val generic = builder(m, slotMs)
            .setContentTitle(res.getString(R.string.app_med_due))
            .setContentText(time)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()
        val shown = if (hideNames()) {
            generic
        } else {
            builder(m, slotMs)
                .setContentTitle(m.name)
                .setContentText(listOfNotNull(m.dose?.takeIf { it.isNotBlank() }, time).joinToString(" | "))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(generic)
                .build()
        }
        runCatching { nm.notify(TAG, m.id.toInt(), shown) }
            .onFailure { Timber.tag(LOG).w(it, "medication reminder not posted") }
    }

    private fun builder(m: Medication, slotMs: Long): Notification.Builder {
        val res = app.localized().resources
        fun act(label: String, name: String) = Notification.Action.Builder(null, label, action(name, m.id, slotMs)).build()
        return Notification.Builder(app, CHANNEL)
            .setSmallIcon(NotificationIcons.res())
            .setCategory(Notification.CATEGORY_REMINDER)
            .setWhen(slotMs)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(open(m.id))
            .addAction(act(res.getString(R.string.app_med_taken), ACTION_TAKEN))
            .addAction(act(res.getString(R.string.app_med_skip), ACTION_SKIP))
            .addAction(act(res.getString(R.string.app_med_snooze, (SNOOZE_MS / 60_000L).toInt()), ACTION_SNOOZE))
    }

    private fun action(name: String, medicationId: Long, slotMs: Long): PendingIntent {
        val i = Intent(app, MedicationReminderReceiver::class.java)
            .setAction(name)
            .putExtra(EXTRA_MEDICATION, medicationId)
            .putExtra(EXTRA_SLOT, slotMs)
        val code = RQ_BASE + (medicationId.toInt() and 0xFFFF) * 4 + ACTIONS.indexOf(name)
        return PendingIntent.getBroadcast(app, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun open(medicationId: Long): PendingIntent = PendingIntent.getActivity(
        app, RQ_OPEN + (medicationId.toInt() and 0xFFFF), bgIntent(app),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun ringIntent(): PendingIntent = PendingIntent.getBroadcast(
        app, RQ_RING, Intent(app, MedicationReminderReceiver::class.java).setAction(ACTION_RING),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun arm(atMs: Long?) {
        runCatching {
            if (atMs == null) {
                am.cancel(ringIntent())
            } else if (am.canScheduleExactAlarms()) {
                // Wall-clock slots; a time or zone change re-arms via MedicationClockReceiver.
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, ringIntent())
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, ringIntent())
            }
        }.onFailure { Timber.tag(LOG).w(it, "medication reminder not armed") }
    }

    private fun ensureChannel() {
        val res = app.localized().resources
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, res.getString(R.string.app_med_channel), NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = res.getString(R.string.app_med_channel_desc) },
        )
    }

    companion object {
        const val CHANNEL = "t1dm.meds.reminder"
        const val TAG = "t1dm.med"
        const val ACTION_RING = "com.t1dm.app.MED_RING"
        const val ACTION_TAKEN = "com.t1dm.app.MED_TAKEN"
        const val ACTION_SKIP = "com.t1dm.app.MED_SKIP"
        const val ACTION_SNOOZE = "com.t1dm.app.MED_SNOOZE"
        const val EXTRA_MEDICATION = "medicationId"
        const val EXTRA_SLOT = "slotMs"
        const val SNOOZE_MS = 10 * 60_000L
        private val ACTIONS = listOf(ACTION_TAKEN, ACTION_SKIP, ACTION_SNOOZE)
        private const val RQ_RING = 0x4D00
        private const val RQ_OPEN = 0x10000
        private const val RQ_BASE = 0x20000
        private const val K_HANDLED = "med.reminder.handled"
        private const val K_SNOOZES = "med.reminder.snoozes"
        private const val LOG = "Medication"
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        internal fun encodeHandled(t: LocalDateTime): String = t.toString()

        internal fun decodeHandled(raw: String?): LocalDateTime? =
            raw?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }

        internal fun encodeSnoozes(s: List<Snooze>): String =
            s.joinToString(";") { "${it.medicationId}:${it.slotMs}:${it.untilMs}" }

        internal fun decodeSnoozes(raw: String?): List<Snooze> =
            raw.orEmpty().split(';').mapNotNull { part ->
                val f = part.split(':').mapNotNull { it.toLongOrNull() }
                if (f.size == 3) Snooze(f[0], f[1], f[2]) else null
            }
    }
}
