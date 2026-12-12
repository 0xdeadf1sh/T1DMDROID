package com.polyphemus.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.polyphemus.core.common.cleartextHostOf
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.KeyValueRow
import com.polyphemus.core.design.rememberHapticDetent
import com.polyphemus.core.design.rememberPolyphemusHaptics
import kotlin.math.roundToInt

/** One-way mirror to Nightscout /api/v1. Secret field write-only: blank save keeps stored one. */
@Composable
fun NightscoutSettingsScreen(
    initialUrl: String,
    hasSecret: Boolean,
    initialEnabled: Boolean,
    busy: Boolean,
    status: String?,
    lastError: String?,
    holdMin: Int,
    holdMaxMin: Int,
    /** The host plain http is allowed to; null = https only. */
    cleartextHost: String?,
    /** Privacy › Offline: nothing is sent and rows stay queued. */
    offline: Boolean,
    onSave:(url: String, secret: String, enabled: Boolean, allowCleartext: Boolean) -> Unit,
    onTest: () -> Unit,
    onSetHoldMin: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    var url by remember(initialUrl) { mutableStateOf(initialUrl) }
    var secret by remember { mutableStateOf("") }
    var enabled by remember(initialEnabled) { mutableStateOf(initialEnabled) }
    // Bound to a host: editing the URL to another host turns the switch off.
    var allowedHost by remember(cleartextHost) { mutableStateOf(cleartextHost) }
    var confirmingRemove by remember { mutableStateOf(false) }
    val urlHost = cleartextHostOf(url)
    val allowCleartext = urlHost != null && urlHost == allowedHost
    val haptics = rememberPolyphemusHaptics()

    SettingsScaffold(SettingsScreenKey.NIGHTSCOUT) {
        SettingsAnchor(nsEnabled) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(nsEnabled.label), style = MaterialTheme.typography.bodyMedium)
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }
            SettingsNote(R.string.settings_ns_note_one_way)
        }

        SettingsAnchor(nsUrl) {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text(stringResource(nsUrl.label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (urlHost != null) {
            SettingsAnchor(nsCleartext) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(stringResource(nsCleartext.label), style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = allowCleartext,
                        onCheckedChange = { on -> allowedHost = if (on) urlHost else null },
                    )
                }
                SettingsNote(R.string.settings_ns_cleartext_note)
            }
        }

        SettingsAnchor(nsSecret) {
            OutlinedTextField(
                value = secret,
                onValueChange = { secret = it },
                label = { Text(stringResource(if (hasSecret) R.string.settings_ns_secret_stored else nsSecret.label)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            SettingsNote(R.string.settings_ns_note_secret)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SettingsAnchor(nsSave, modifier = Modifier) {
                Button(
                    onClick = {
                        haptics.perform(HapticEvent.Confirm)
                        onSave(url.trim(), secret.trim(), enabled, allowCleartext)
                    },
                    enabled = !busy && url.isNotBlank(),
                ) { Text(stringResource(nsSave.label)) }
            }
            SettingsAnchor(nsTest, modifier = Modifier) {
                OutlinedButton(
                    onClick = { haptics.perform(HapticEvent.Tap); onTest() },
                    enabled = !busy,
                ) { Text(stringResource(if (busy) R.string.settings_ns_testing else nsTest.label)) }
            }
            if (initialUrl.isNotBlank() || hasSecret) {
                SettingsAnchor(nsRemove, modifier = Modifier) {
                    TextButton(
                        onClick = { haptics.perform(HapticEvent.Tap); confirmingRemove = true },
                        enabled = !busy,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(nsRemove.label)) }
                }
            }
        }

        if (confirmingRemove) {
            AlertDialog(
                onDismissRequest = { haptics.perform(HapticEvent.Reject); confirmingRemove = false },
                title = { Text(stringResource(R.string.settings_ns_remove_title)) },
                text = { Text(stringResource(nsRemove.subtitle)) },
                confirmButton = {
                    Button(
                        onClick = {
                            haptics.perform(HapticEvent.Commit)
                            confirmingRemove = false
                            url = ""
                            secret = ""
                            enabled = false
                            allowedHost = null
                            onRemove()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(nsRemove.label)) }
                },
                dismissButton = {
                    TextButton(onClick = { haptics.perform(HapticEvent.Reject); confirmingRemove = false }) {
                        Text(stringResource(R.string.settings_ns_remove_cancel))
                    }
                },
            )
        }

        val shown = if (offline) stringResource(R.string.settings_ns_offline) else status
        if (shown != null) {
            KeyValueRow(
                label = stringResource(R.string.settings_ns_status),
                value = shown,
                labelStyle = MaterialTheme.typography.bodyMedium,
                valueStyle = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        if (initialEnabled && !offline && lastError != null) {
            KeyValueRow(
                label = stringResource(R.string.settings_ns_upload_error),
                value = lastError,
                labelStyle = MaterialTheme.typography.bodyMedium,
                valueStyle = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        // Written on release, not by Save: the slider owns the setting outright.
        SettingsAnchor(nsHold) { PushHoldSection(holdMin, holdMaxMin, onSetHoldMin) }
    }
}

/** Minutes; the app's five-minute event quantum. */
private const val HOLD_STEP_MIN = 5

@Composable
private fun PushHoldSection(holdMin: Int, maxMin: Int, onSet: (Int) -> Unit) {
    Text(stringResource(nsHold.label), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 16.dp))
    SettingsNote(R.string.settings_ns_note_hold)
    Text(
        if (holdMin == 0) stringResource(R.string.settings_ns_hold_off) else stringResource(R.string.settings_ns_hold_min, holdMin),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
    )
    // Fed the quantised value, not Material's continuous Float, so it ticks once per stop.
    val detent = rememberHapticDetent()
    if (maxMin >= HOLD_STEP_MIN) {
        Slider(
            value = holdMin.toFloat(),
            onValueChange = {
                val minutes = ((it / HOLD_STEP_MIN).roundToInt() * HOLD_STEP_MIN).coerceIn(0, maxMin)
                detent.at(minutes)
                onSet(minutes)
            },
            valueRange = 0f..maxMin.toFloat(),
            steps = maxMin / HOLD_STEP_MIN - 1,
        )
    }
}

private val NS_SECTION = R.string.settings_ns_sec

private val nsEnabled = SettingsKnob(
    id = "nightscout.enabled",
    screen = SettingsScreenKey.NIGHTSCOUT,
    section = NS_SECTION,
    label = R.string.settings_ns_enabled_label,
    subtitle = R.string.settings_ns_enabled_sub,
    synonyms = listOf(
        "nightscout", "bridge", "mirror", "upload", "share", "xdrip", "sync",
        "third party", "logbook", "export",
    ),
)

private val nsUrl = SettingsKnob(
    id = "nightscout.url",
    screen = SettingsScreenKey.NIGHTSCOUT,
    section = NS_SECTION,
    label = R.string.settings_ns_url_label,
    subtitle = R.string.settings_ns_url_sub,
    synonyms = listOf("url", "site", "address", "host", "endpoint", "nightscout"),
)

private val nsCleartext = SettingsKnob(
    id = "nightscout.allow_http",
    screen = SettingsScreenKey.NIGHTSCOUT,
    section = NS_SECTION,
    label = R.string.settings_ns_cleartext_label,
    subtitle = R.string.settings_ns_cleartext_sub,
    synonyms = listOf("http", "cleartext", "unencrypted", "plain", "insecure", "tls", "ssl", "https"),
)

private val nsSecret = SettingsKnob(
    id = "nightscout.secret",
    screen = SettingsScreenKey.NIGHTSCOUT,
    section = NS_SECTION,
    label = R.string.settings_ns_secret_label,
    subtitle = R.string.settings_ns_secret_sub,
    synonyms = listOf(
        "secret", "api secret", "api-secret", "token", "credential", "password", "key", "sha1",
        "sha-1", "auth", "keystore",
    ),
)

private val nsSave = SettingsKnob(
    id = "nightscout.save",
    screen = SettingsScreenKey.NIGHTSCOUT,
    section = NS_SECTION,
    label = R.string.settings_ns_save_label,
    subtitle = R.string.settings_ns_save_sub,
    synonyms = listOf("save", "apply", "commit", "store"),
)

private val nsTest = SettingsKnob(
    id = "nightscout.test",
    screen = SettingsScreenKey.NIGHTSCOUT,
    section = NS_SECTION,
    label = R.string.settings_ns_test_label,
    subtitle = R.string.settings_ns_test_sub,
    synonyms = listOf("test", "probe", "check", "ping", "status", "reachable", "connection", "diagnose"),
)

private val nsHold = SettingsKnob(
    id = "nightscout.push_hold",
    screen = SettingsScreenKey.NIGHTSCOUT,
    section = NS_SECTION,
    label = R.string.settings_ns_hold_label,
    subtitle = R.string.settings_ns_hold_sub,
    synonyms = listOf(
        "hold", "delay", "defer", "withdraw", "undo", "grace", "window", "queue", "outbox",
        "wait", "before sending",
    ),
)

private val nsRemove = SettingsKnob(
    id = "nightscout.remove",
    screen = SettingsScreenKey.NIGHTSCOUT,
    section = NS_SECTION,
    label = R.string.settings_ns_remove_label,
    subtitle = R.string.settings_ns_remove_sub,
    synonyms = listOf("remove", "delete", "forget", "disconnect", "unlink", "remove server", "clear secret"),
)

internal val settingsNightscoutKnobs = listOf(nsEnabled, nsUrl, nsCleartext, nsSecret, nsSave, nsTest, nsHold, nsRemove)
