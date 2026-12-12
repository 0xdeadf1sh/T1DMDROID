package com.polyphemus.app

import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.StrictMode
import androidx.work.WorkManager
import com.polyphemus.app.backup.AutoBackupWorker
import com.polyphemus.app.di.AppContainer
import com.polyphemus.app.privacy.AppLockAuth
import com.polyphemus.app.privacy.SecureWindows
import com.polyphemus.app.privacy.SystemBackupMirror
import com.polyphemus.app.privacy.SystemBackupPolicy
import com.polyphemus.app.privacy.UiForeground
import com.polyphemus.app.service.CgmWatchdog
import com.polyphemus.app.sync.SyncDrainWorker
import com.polyphemus.core.i18n.AppLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File

class PolyphemusApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        AppLocale.init(this)

        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debuggable) {
            Timber.plant(Timber.DebugTree())
            installStrictMode()
        }

        container = AppContainer(this)
        registerActivityLifecycleCallbacks(
            UiForeground(
                onForeground = { container.appLock.onUiStarted(container.appLockTimeoutSnapshot) },
                onBackground = { container.appLock.onUiStopped(container.appLockTimeoutSnapshot) },
            ),
        )
        val secureWindows = SecureWindows()
        registerActivityLifecycleCallbacks(secureWindows)
        val ss = container.settingsStore
        container.appScope.launch(Dispatchers.Main) {
            combine(
                ss.blockScreenshots,
                ss.hideRecents,
                ss.appLockEnabled,
                container.appLock.unlocked,
            ) { block, hide, lock, unlocked ->
                val locked = lock && !unlocked && AppLockAuth.available(this@PolyphemusApplication)
                (block || locked) to hide
            }.distinctUntilChanged().collect { (secure, hide) -> secureWindows.update(secure, hideRecents = hide) }
        }
        container.appScope.launch(Dispatchers.IO) {
            combine(ss.systemBackup, ss.systemBackupE2eOnly, ::SystemBackupPolicy)
                .distinctUntilChanged()
                .collect { SystemBackupMirror.write(this@PolyphemusApplication, it) }
        }
        RetiredThemeMigration.run(this)
        container.startInference()
        container.startBuilders() // off-main, idempotent
        // Boot, update and any cold start land here; an alarm dies with a force-stop.
        container.appScope.launch {
            container.migrateTrackers()
            container.medicationReminders.sync()
        }
        // WorkManager stored com.t1dm.* worker classes; cancel so the enqueues rebuild them.
        val migrations = getSharedPreferences("polyphemus.migrations", MODE_PRIVATE)
        if (!migrations.getBoolean("workers_repackaged", false)) {
            val wm = WorkManager.getInstance(this)
            listOf("t1dm.cgm.watchdog", "t1dm.sync.drain", "t1dm.backup.auto").forEach { wm.cancelUniqueWork(it) }
            migrations.edit().putBoolean("workers_repackaged", true).apply()
        }
        CgmWatchdog.enqueue(this)
        SyncDrainWorker.enqueue(this) // fallback; the FGS drains opportunistically
        // Installs from before the widget's removal still hold its periodic job.
        WorkManager.getInstance(this).cancelUniqueWork("t1dm.widget.refresh")
        // Installs from before the meal photo models' removal still hold their files.
        container.appScope.launch(Dispatchers.IO) {
            File(getExternalFilesDir(null), "meal_models").deleteRecursively()
            File(cacheDir, "meal_photos").deleteRecursively()
        }
        // Reconciled every start, not only on edit — upgrade/force-stop cancels pending work.
        container.appScope.launch {
            AutoBackupWorker.sync(this@PolyphemusApplication, container.settingsStore.currentBackupCadenceHours())
        }
    }

    private fun installStrictMode() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectCustomSlowCalls()
                .detectNetwork()
                // No penaltyFlashScreen: its red border on a kv touch was the press-flash.
                .penaltyLog()
                .build(),
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectLeakedClosableObjects()
                .detectLeakedSqlLiteObjects()
                .penaltyLog()
                .build(),
        )
    }
}
