package com.t1dm.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.lifecycleScope
import com.t1dm.alerts.ActiveAlarm
import com.t1dm.alerts.OverTemperature
import com.t1dm.alerts.kind
import com.t1dm.app.di.AppContainer
import com.t1dm.app.notify.AlarmActionReceiver
import com.t1dm.app.privacy.AppLockAuth
import com.t1dm.app.privacy.AppLockScreen
import com.t1dm.app.service.BackgroundControls
import com.t1dm.app.service.CgmScanService
import com.t1dm.app.service.stepsGranted
import com.t1dm.app.settings.SettingsStore
import com.t1dm.core.design.HapticStrength
import com.t1dm.core.design.T1dmFontId
import com.t1dm.core.design.T1dmTheme
import com.t1dm.core.design.resolvePalette
import com.t1dm.feature.settings.BackgroundFix
import kotlinx.coroutines.launch
import timber.log.Timber

/** Alarm and notification taps open BG, not the start screen. */
fun bgIntent(context: Context): Intent =
    Intent(context, MainActivity::class.java).putExtra(EXTRA_ROUTE, ROUTE_BG)

/** A medication reminder's tap opens the medication list. */
fun medsIntent(context: Context): Intent =
    Intent(context, MainActivity::class.java).putExtra(EXTRA_ROUTE, ROUTE_MEDS)

private const val EXTRA_ROUTE = "com.t1dm.app.ROUTE"
private const val ROUTE_BG = "dashboard"
private const val ROUTE_MEDS = "meds"
private val OPENABLE_ROUTES = setOf(ROUTE_BG, ROUTE_MEDS)

/** AppCompat, not ComponentActivity: setApplicationLocales reaches only AppCompat delegates. */
class MainActivity : AppCompatActivity() {

    private val container: AppContainer get() = (application as T1dmApplication).container

    /** Exported activity: only [OPENABLE_ROUTES] are honoured, whatever the extra says. */
    private val requestedRoute = mutableStateOf<String?>(null)

    private fun takeRoute(intent: Intent?) {
        intent?.getStringExtra(EXTRA_ROUTE)?.takeIf { it in OPENABLE_ROUTES }?.let { requestedRoute.value = it }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeRoute(intent)
    }

    /** True when it navigated; false leaves the key as the system volume. */
    internal var volumeShortcut: ((up: Boolean) -> Boolean)? = null

    /** The key claimed on ACTION_DOWN, so its ACTION_UP is consumed by that same decision. */
    private var claimedKeyCode: Int? = null

    private lateinit var biometricPrompt: BiometricPrompt
    private var authResult: ((Boolean) -> Unit)? = null
    private val deviceSecure = mutableStateOf(false)

    /** True while a cover hides the content; volume keys must not navigate what is hidden. */
    private var covered = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            grants.forEach { (perm, granted) -> Timber.tag(TAG).i("perm %s granted=%b", perm, granted) }
            CgmScanService.start(this)
            promptBatteryOnce()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A recreation replays the launch intent; only the first creation may navigate.
        if (savedInstanceState == null) takeRoute(intent)

        deviceSecure.value = AppLockAuth.available(this)
        biometricPrompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = finishAuth(true)
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = finishAuth(false)
            },
        )

        requestRuntimePermissions()

        setContent {
            val ss = container.settingsStore
            val themeId by ss.themeId.collectAsState(SettingsStore.DEFAULT_THEME)
            val fontKey by ss.fontId.collectAsState(SettingsStore.DEFAULT_FONT)
            val animations by ss.animationsEnabled.collectAsState(true)
            val biohacker by ss.biohackerMode.collectAsState(false)
            val hapticsKey by ss.hapticsLevel.collectAsState(HapticStrength.DEFAULT.name)
            val palette = remember(themeId) { resolvePalette(themeId) }
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !palette.dark
                    isAppearanceLightNavigationBars = !palette.dark
                }
            }
            T1dmTheme(
                palette = palette,
                font = T1dmFontId.forKey(fontKey),
                animationsEnabled = animations,
                biohackerMode = biohacker,
                hapticStrength = HapticStrength.forKey(hapticsKey),
            ) {
                LockGate { T1dmApp(container, requestedRoute.value) { requestedRoute.value = null } }
            }
        }
    }

    /** Content stays composed under the cover, so nav state and pending results survive a lock. */
    @Composable
    private fun LockGate(content: @Composable () -> Unit) {
        val ss = container.settingsStore
        val lockOn by ss.appLockEnabled.collectAsState<Boolean, Boolean?>(null)
        val unlocked by container.appLock.unlocked.collectAsState()
        val locked = lockOn == true && deviceSecure.value && !unlocked
        val gateOn = lockOn == null || locked
        SideEffect { covered = gateOn }
        Box(Modifier.fillMaxSize()) {
            Box(if (gateOn) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()) { content() }
            if (locked) {
                val alarm by container.alarmState.collectAsState()
                val snoozeMin by ss.snoozeMin.collectAsState(container.snoozeMinSnapshot)
                AppLockScreen(
                    alarm = alarm.primary?.takeIf { it !is OverTemperature },
                    snoozeMin = snoozeMin,
                    onUnlock = { authenticate() },
                    onAlarmAction = ::sendAlarmAction,
                    onBack = { moveTaskToBack(true) },
                )
            } else if (gateOn) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}
            }
        }
    }

    private fun sendAlarmAction(alarm: ActiveAlarm, dismiss: Boolean) {
        val action = if (dismiss) AlarmActionReceiver.ACTION_ALARM_DISMISS else AlarmActionReceiver.ACTION_ALARM_SNOOZE
        sendBroadcast(
            Intent(this, AlarmActionReceiver::class.java)
                .setAction(action)
                .putExtra(AlarmActionReceiver.EXTRA_ALARM_KIND, alarm.kind().name),
        )
    }

    /** [onResult] is lost if the activity is recreated mid-prompt; the lock state is not. */
    internal fun authenticate(onResult: (Boolean) -> Unit = {}) {
        if (!AppLockAuth.available(this)) {
            onResult(false)
            return
        }
        authResult = onResult
        container.appLock.beginAuth()
        biometricPrompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(getString(R.string.app_name))
                .setAllowedAuthenticators(AppLockAuth.AUTHENTICATORS)
                .build(),
        )
    }

    private fun finishAuth(ok: Boolean) {
        container.appLock.endAuth(ok)
        authResult?.invoke(ok)
        authResult = null
    }

    override fun onStart() {
        super.onStart()
        deviceSecure.value = AppLockAuth.available(this)
    }

    /** Volume up navigates to Meals, volume down to Insulin. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (covered || code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return super.dispatchKeyEvent(event)
        }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount > 0) return claimedKeyCode == code
                val claimed = volumeShortcut?.invoke(code == KeyEvent.KEYCODE_VOLUME_UP) ?: false
                claimedKeyCode = if (claimed) code else null
                if (claimed) return true
            }
            KeyEvent.ACTION_UP -> if (claimedKeyCode == code) {
                claimedKeyCode = null
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onResume() {
        super.onResume()
        // Serialised and gated inside the controller; this never bypasses a §3.6 gate.
        container.reevaluateInferenceNow()
        // A grant revoked in system settings turns Record steps off instead of leaving it idle.
        lifecycleScope.launch {
            val ss = container.settingsStore
            ss.migrateRecordSteps(stepsGranted())
            if (!stepsGranted() && ss.currentRecordSteps()) ss.setRecordSteps(false)
        }
    }

    private fun requestRuntimePermissions() {
        val wanted = buildList {
            add(Manifest.permission.BLUETOOTH_SCAN)
            // Granted independently of BLUETOOTH_SCAN on 12+; without it connectGatt() fails.
            add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        val missing = wanted.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            CgmScanService.start(this)
            promptBatteryOnce()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    /** Once per install; Settings › Background reopens it. */
    private fun promptBatteryOnce() {
        if (BackgroundControls.batteryUnrestricted(this)) return
        lifecycleScope.launch {
            val ss = container.settingsStore
            if (ss.batteryPromptShown()) return@launch
            ss.setBatteryPromptShown()
            BackgroundControls.open(this@MainActivity, BackgroundFix.BATTERY)
        }
    }

    private companion object {
        const val TAG = "CgmScan"
    }
}
