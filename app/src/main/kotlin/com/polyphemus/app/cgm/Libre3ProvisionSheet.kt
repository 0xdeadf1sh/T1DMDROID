package com.polyphemus.app.cgm

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.polyphemus.app.R
import com.polyphemus.core.design.text
import com.polyphemus.core.model.UiText
import com.polyphemus.cgm.AndroidLibre3NfcVLink
import com.polyphemus.cgm.Libre3NfcProvision
import com.polyphemus.cgm.Libre3Region
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ACCOUNT_SHAPE = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

/**
 * NFC provision flow for a Libre 3 sighting: account ID + region → fold confirmation → listening.
 * Listening retries until the phone finds the sensor's tag, so Start can be pressed anywhere and
 * the phone brought to the arm afterwards. Account/region persist for the next sensor.
 */
@Composable
fun Libre3ProvisionSheet(
    name: String,
    onDismiss: () -> Unit,
    prefs: suspend () -> Pair<String?, String?>,
    onPersist: suspend (accountId: String, region: String) -> Unit,
    provision: suspend (accountId: String, region: Libre3Region, Libre3NfcProvision.NfcVLink) ->
        Libre3NfcProvision.Outcome,
) {
    val scope = rememberCoroutineScope()
    val activity = LocalContext.current as? android.app.Activity
    // The phone rests on the sensor's back for a minute; the screen must not sleep there.
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    var accountId by remember { mutableStateOf("") }
    var regionEu by remember { mutableStateOf(true) }
    var listening by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<UiText?>(null) }
    LaunchedEffect(Unit) {
        val (savedId, savedRegion) = prefs()
        if (!savedId.isNullOrBlank()) accountId = savedId
        if (savedRegion == "us") regionEu = false
    }
    val normalized = accountId.trim().lowercase()
    val idValid = ACCOUNT_SHAPE.matches(normalized)
    val region = if (regionEu) Libre3Region.Eu else Libre3Region.Us
    val fold = if (idValid) {
        remember(normalized, regionEu) {
            com.polyphemus.cgm.UniffiLibre3Native().receiverId(normalized, region)
        }
    } else {
        null
    }

    LaunchedEffect(listening, idValid, regionEu) {
        if (!listening || !idValid) return@LaunchedEffect
        val act = activity ?: return@LaunchedEffect
        while (isActive && !done) {
            status = UiText.res(R.string.app_l3_hold_phone)
            val outcome = withContext(Dispatchers.IO) {
                provision(normalized, region, AndroidLibre3NfcVLink(act))
            }
            when (outcome) {
                is Libre3NfcProvision.Outcome.Provisioned -> {
                    status = UiText.res(
                        R.string.app_l3_provisioned,
                        outcome.state.serial,
                        outcome.state.bleAddressDisplay,
                    )
                    done = true
                    onPersist(normalized, region.name)
                }
                Libre3NfcProvision.Outcome.AccountMismatch -> {
                    status = UiText.res(R.string.app_l3_account_mismatch)
                    listening = false
                }
                is Libre3NfcProvision.Outcome.Failed ->
                    status = UiText.res(R.string.app_l3_failed_retry, outcome.reason)
            }
            if (!done && listening) delay(4_000L)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!listening) onDismiss() },
        title = { Text(stringResource(R.string.app_l3_title, name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = accountId,
                    onValueChange = { accountId = it },
                    label = { Text(stringResource(R.string.app_l3_account_label)) },
                    singleLine = true,
                    enabled = !listening && !done,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = regionEu,
                        onClick = { regionEu = true },
                        enabled = !listening && !done,
                        label = { Text("EU") },
                    )
                    FilterChip(
                        selected = !regionEu,
                        onClick = { regionEu = false },
                        enabled = !listening && !done,
                        label = { Text("US") },
                    )
                }
                if (idValid && fold != null) {
                    Text(
                        stringResource(R.string.app_l3_fold, "%08x".format(fold.toInt())),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Button(
                    onClick = { listening = true },
                    enabled = idValid && !listening && !done && activity != null,
                ) {
                    Text(stringResource(if (listening) R.string.app_l3_listening else R.string.app_l3_start))
                }
                status?.let {
                    Text(it.text(), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (done) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.app_l3_done)) }
            }
        },
        dismissButton = {
            TextButton(
                onClick = { listening = false },
                enabled = if (listening) true else !done,
            ) {
                Text(
                    stringResource(
                        when {
                            listening -> R.string.app_l3_stop
                            done -> R.string.app_l3_close
                            else -> R.string.app_l3_cancel
                        },
                    ),
                )
            }
        },
    )
}