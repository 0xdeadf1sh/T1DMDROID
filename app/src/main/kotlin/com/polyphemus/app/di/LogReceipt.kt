package com.polyphemus.app.di

import com.polyphemus.app.R
import com.polyphemus.core.model.UiText
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class LoggedEventKind { MEAL, DOSE }

/** tsMs is grid-snapped, not the press. */
data class LogHandle(
    val kind: LoggedEventKind,
    val rowId: Long,
    val clientId: String,
    val tsMs: Long,
    val label: UiText,
    val caveats: List<UiText> = emptyList(),
)

private val HHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

internal fun hhmm(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    HHMM.format(Instant.ofEpochMilli(ms).atZone(zone))

fun logReceipt(handle: LogHandle, zone: ZoneId = ZoneId.systemDefault()): UiText =
    UiText.res(R.string.app_log_receipt, handle.label, hhmm(handle.tsMs, zone))

fun undoReceipt(handle: LogHandle): UiText =
    UiText.Join(listOf(UiText.res(R.string.app_log_removed, handle.label)) + handle.caveats, " ")
