package com.polyphemus.app.privacy

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.polyphemus.alerts.ActiveAlarm
import com.polyphemus.alerts.isDismissable
import com.polyphemus.app.R
import com.polyphemus.core.design.text

object AppLockAuth {
    const val AUTHENTICATORS =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL

    /** False without a secure screen lock: the prompt would have nothing to check against. */
    fun available(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
}

/** Opaque and input-eating; an alarm stays acknowledgeable through the same receiver path. */
@Composable
internal fun AppLockScreen(
    alarm: ActiveAlarm?,
    snoozeMin: Int,
    onUnlock: () -> Unit,
    onAlarmAction: (ActiveAlarm, dismiss: Boolean) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    LaunchedEffect(Unit) { if (alarm == null) onUnlock() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            alarm?.let { a ->
                Text(a.message.text(), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { onAlarmAction(a, false) }) {
                        Text(stringResource(com.polyphemus.alerts.R.string.alerts_action_snooze, snoozeMin))
                    }
                    if (a.isDismissable()) {
                        OutlinedButton(onClick = { onAlarmAction(a, true) }) {
                            Text(stringResource(com.polyphemus.alerts.R.string.alerts_action_dismiss))
                        }
                    }
                }
            }
            Button(onClick = onUnlock) { Text(stringResource(R.string.app_lock_unlock)) }
        }
    }
}
