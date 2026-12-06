package com.t1dm.core.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.t1dm.core.model.InsulinKind
import com.t1dm.core.model.UiText
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The confirm-then-commit gate every log passes (§3.6-G); friction, additive to §3.6-F. */

/** The 5-min event grid, round-to-nearest (§4-#1); a literal, :core:design can't reach :data. */
private const val GRID_MS = 300_000L

/** Re-read the wall clock this often, so the restated time is still true when Log is pressed. */
private const val CLOCK_TICK_MS = 10_000L

private val HHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** What a pending log will write, carried by value from the screen that raised the dialog. */
sealed interface PendingLog {
    /** gi is null for a multi-food builder meal, whose Ra curve combines its components. */
    data class Meal(
        val grams: Double,
        val gi: Double?,
        val detail: String? = null,
        val note: String? = null,
    ) : PendingLog

    /** typeLabel must be the writer's RESOLVED curve, or the dialog restates it wrong. */
    data class Dose(
        val units: Double,
        val kind: InsulinKind,
        val typeLabel: String,
    ) : PendingLog
}

internal fun confirmTitle(pending: PendingLog): UiText = when (pending) {
    is PendingLog.Meal -> UiText.res(R.string.design_confirm_meal)
    is PendingLog.Dose -> when (pending.kind) {
        InsulinKind.BOLUS -> UiText.res(R.string.design_confirm_bolus)
        InsulinKind.BASAL -> UiText.res(R.string.design_confirm_basal)
    }
}

/** Pure, so wording is unit-testable without a composition; nowMs is the wall clock at the ask. */
internal fun confirmFields(pending: PendingLog, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): List<Pair<UiText, UiText>> {
    val slot = Math.floorDiv(nowMs + GRID_MS / 2, GRID_MS) * GRID_MS
    val time = UiText.res(R.string.design_confirm_time, hhmm(nowMs, zone), hhmm(slot, zone))
    val timeLabel = UiText.res(R.string.design_field_time)
    return when (pending) {
        is PendingLog.Meal -> buildList {
            add(UiText.res(R.string.design_field_carbs) to UiText.raw("${fmtNum(pending.grams)} g"))
            val gi = pending.gi?.let { UiText.raw(fmtGi(it)) } ?: UiText.res(R.string.design_confirm_gi_combined)
            add(UiText.res(R.string.design_field_gi) to gi)
            pending.detail?.takeIf { it.isNotBlank() }?.let { add(UiText.res(R.string.design_field_foods) to UiText.raw(it)) }
            pending.note?.takeIf { it.isNotBlank() }?.let { add(UiText.res(R.string.design_field_note) to UiText.raw(it)) }
            add(timeLabel to time)
        }
        is PendingLog.Dose -> listOf(
            UiText.res(R.string.design_field_dose) to doseWords(pending.units, pending.kind),
            UiText.res(R.string.design_field_insulin) to UiText.raw(pending.typeLabel),
            timeLabel to time,
        )
    }
}

private fun doseWords(units: Double, kind: InsulinKind): UiText = UiText.res(
    if (kind == InsulinKind.BOLUS) R.string.design_log_insulin_bolus else R.string.design_log_insulin_basal,
    fmtNum(units),
)

private fun hhmm(ms: Long, zone: ZoneId): String =
    HHMM.format(Instant.ofEpochMilli(ms).atZone(zone))

internal fun fmtNum(v: Double): String =
    if (v == Math.rint(v) && !v.isInfinite()) v.toLong().toString() else "%.1f".format(v)

/** onConfirm writes and clears the entry field; clearing first lets Cancel wipe what's typed. */
@Composable
fun ConfirmLogDialog(
    pending: PendingLog,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = LocalT1dmHaptics.current

    // Biohacker mode fails OPEN: friction goes with the rails. The receipt and Undo still post.
    if (LocalBiohackerMode.current) {
        LaunchedEffect(pending) {
            haptics.perform(HapticEvent.Confirm)
            onConfirm()
        }
        return
    }

    LaunchedEffect(pending) { haptics.perform(HapticEvent.Warn) }

    val nowMs by produceState(System.currentTimeMillis(), pending) {
        while (true) {
            value = System.currentTimeMillis()
            delay(CLOCK_TICK_MS)
        }
    }
    val fields = confirmFields(pending, nowMs)

    AlertDialog(
        onDismissRequest = { haptics.perform(HapticEvent.Reject); onDismiss() },
        title = { Text(confirmTitle(pending).text()) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                fields.forEach { (label, value) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            label.text(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        )
                        Text(value.text(), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { haptics.perform(HapticEvent.Confirm); onConfirm() }) {
                Text(stringResource(R.string.design_log))
            }
        },
        dismissButton = {
            TextButton(onClick = { haptics.perform(HapticEvent.Reject); onDismiss() }) {
                Text(stringResource(R.string.design_cancel))
            }
        },
    )
}
