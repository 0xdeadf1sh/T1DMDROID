package com.polyphemus.feature.security

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.runtime.LaunchedEffect
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.PolyphemusHaptics
import com.polyphemus.core.design.fadingEdges
import com.polyphemus.core.design.panelCardColors
import com.polyphemus.core.design.rememberPolyphemusHaptics
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.polyphemus.core.design.LocalPolyphemusFonts
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** No raw key bytes reach here: fingerprint, counters and SAS only. One card per pairing. */
@Composable
fun SecurityScreen(
    state: SecurityPanelState = SecurityPanelState(),
    onPair: () -> Unit = {},
    onCancelPairing: () -> Unit = {},
    /** Null for the pairing in progress, else the device whose rotation shows the code. */
    onConfirmSas: (String?) -> Unit = {},
    onRotate: (String) -> Unit = {},
    onUnpair: (String) -> Unit = {},
) {
    val scroll = rememberScrollState()
    val haptics = rememberPolyphemusHaptics()
    Column(
        Modifier.fillMaxSize().fadingEdges(scroll).verticalScroll(scroll).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        state.devices.forEach { d ->
            DeviceCard(
                d, haptics,
                onConfirmSas = { onConfirmSas(d.id) },
                onRotate = { onRotate(d.id) },
                onUnpair = { onUnpair(d.id) },
            )
        }

        state.pairing?.let { p ->
            DeviceCard(
                p, haptics,
                onConfirmSas = { onConfirmSas(null) },
                onRotate = null,
                onUnpair = null,
                onCancel = onCancelPairing,
            )
        }

        if (state.pairing == null) {
            Button(onClick = { haptics.perform(HapticEvent.Tap); onPair() }) { Text(stringResource(R.string.security_pair_device)) }
        }
    }
}

@Composable
private fun DeviceCard(
    d: LinkPanelDevice,
    haptics: PolyphemusHaptics,
    onConfirmSas: () -> Unit,
    onRotate: (() -> Unit)?,
    onUnpair: (() -> Unit)?,
    onCancel: (() -> Unit)? = null,
) {
    LaunchedEffect(d.sas) { if (d.sas != null) haptics.perform(HapticEvent.Warn) }
    LaunchedEffect(d.lastError) { if (d.lastError != null) haptics.perform(HapticEvent.Warn) }
    Card(Modifier.fillMaxWidth(), colors = panelCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Kv(stringResource(R.string.security_device), d.name ?: "-")
            Kv(stringResource(R.string.security_link), d.phase)
            Kv(
                stringResource(R.string.security_records),
                stringResource(if (d.extended) R.string.security_records_all else R.string.security_records_glance),
            )
            Kv(stringResource(R.string.security_session), d.sessionState)
            Kv(stringResource(R.string.security_epoch), d.epoch.toString())
            Kv(stringResource(R.string.security_key_fingerprint), d.keyFingerprint ?: "-")
            Kv(stringResource(R.string.security_send_nonce), d.sendSeq.toString())
            Kv(stringResource(R.string.security_recv_nonce), d.recvSeq.toString())
            d.lastAckSeq?.let { Kv(stringResource(R.string.security_last_push_ack), it.toString()) }
            d.lastPush?.let { Kv(stringResource(R.string.security_last_push), it) }
            Kv(
                stringResource(R.string.security_signal),
                d.rssiDbm?.let { stringResource(R.string.security_rssi_dbm, it) }
                    ?: stringResource(R.string.security_no_signal),
            )
            if (d.lowPowerSuspended) {
                Kv(stringResource(R.string.security_low_power), stringResource(R.string.security_pusher_suspended))
            }

            d.sas?.let { sas ->
                Text(stringResource(R.string.security_compare_on_device), style = MaterialTheme.typography.labelLarge)
                Text(
                    sas,
                    style = MaterialTheme.typography.displaySmall,
                    fontFamily = LocalPolyphemusFonts.current.mono,
                    fontWeight = FontWeight.Bold,
                )
                d.sasWords?.let { Text(it, fontFamily = LocalPolyphemusFonts.current.mono) }
            }

            d.lastError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Commit, not Confirm: cannot be walked back without a rotation.
                if (d.canConfirmSas) {
                    Button(onClick = { haptics.perform(HapticEvent.Commit); onConfirmSas() }) {
                        Text(stringResource(R.string.security_codes_match))
                    }
                }
                if (d.canRotate && onRotate != null) {
                    OutlinedButton(onClick = { haptics.perform(HapticEvent.Confirm); onRotate() }) {
                        Text(stringResource(R.string.security_rotate_keys))
                    }
                }
                if (d.canReset && onUnpair != null) {
                    OutlinedButton(onClick = { haptics.perform(HapticEvent.Reject); onUnpair() }) {
                        Text(stringResource(R.string.security_unpair))
                    }
                }
                onCancel?.let { cancel ->
                    OutlinedButton(onClick = { haptics.perform(HapticEvent.Reject); cancel() }) {
                        Text(stringResource(R.string.security_cancel))
                    }
                }
            }
        }
    }
}

@Composable
private fun Kv(key: String, value: String) {
    com.polyphemus.core.design.KeyValueRow(
        key, value, numeric = false,
        labelStyle = MaterialTheme.typography.bodyMedium,
        valueStyle = MaterialTheme.typography.bodyMedium,
    )
}

/** Keeps :feature:security free of a :link dependency; :app maps each link's state onto it. */
data class LinkPanelDevice(
    /** STATUS device_id; empty on a pairing that has not read it yet. */
    val id: String = "",
    val name: String? = null,
    val phase: String = "unpaired",
    val extended: Boolean = false,
    val sessionState: String = "unpaired",
    val epoch: Int = 0,
    val keyFingerprint: String? = null,
    val sendSeq: Long = 0,
    val recvSeq: Long = 0,
    val sas: String? = null,
    val sasWords: String? = null,
    val lastPush: String? = null,
    val lastAckSeq: Long? = null,
    val lowPowerSuspended: Boolean = false,
    val rssiDbm: Int? = null,
    val lastError: String? = null,
    val canConfirmSas: Boolean = false,
    val canRotate: Boolean = false,
    val canReset: Boolean = false,
)

data class SecurityPanelState(
    val devices: List<LinkPanelDevice> = emptyList(),
    /** The pairing in progress; null when none. */
    val pairing: LinkPanelDevice? = null,
)
