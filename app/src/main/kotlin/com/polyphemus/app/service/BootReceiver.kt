package com.polyphemus.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import timber.log.Timber

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when {
            resumesMonitoring(intent.action) -> resumeMonitoring(context)
            intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED -> armUnlockResume(context)
        }
    }
}

/** MY_PACKAGE_REPLACED: an update kills the process and restarts no sticky service. */
internal fun resumesMonitoring(action: String?): Boolean = action != null && action in RESUME_ACTIONS

private val RESUME_ACTIONS = setOf(
    Intent.ACTION_BOOT_COMPLETED,
    Intent.ACTION_USER_UNLOCKED,
    Intent.ACTION_MY_PACKAGE_REPLACED,
)

/** An extension: `goAsync` is only legal on the receiver currently inside `onReceive`. */
private fun BroadcastReceiver.resumeMonitoring(context: Context) {
    Timber.tag("CgmScan").i("boot/unlock/update - restarting CgmScanService")
    runCatching { CgmScanService.start(context) }
        .onFailure { Timber.tag("CgmScan").w(it, "boot restart failed") }
    CgmWatchdog.enqueue(context)
}

// Unreached: LOCKED_BOOT_COMPLETED never fires here, this receiver is not directBootAware.
private fun armUnlockResume(context: Context) {
    val app = context.applicationContext
    val onUnlock = object : BroadcastReceiver() {
        override fun onReceive(unlockedContext: Context, unlockedIntent: Intent) {
            runCatching { app.unregisterReceiver(this) }
            resumeMonitoring(app)
        }
    }
    runCatching {
        ContextCompat.registerReceiver(
            app,
            onUnlock,
            IntentFilter(Intent.ACTION_USER_UNLOCKED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }.onFailure { Timber.tag("CgmScan").w(it, "could not arm the unlock resume") }
}
