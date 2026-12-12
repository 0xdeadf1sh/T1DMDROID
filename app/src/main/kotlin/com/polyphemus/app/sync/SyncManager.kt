package com.polyphemus.app.sync

import com.polyphemus.core.common.PolyphemusDispatchers
import com.polyphemus.core.model.UiText
import com.polyphemus.sync.DrainResult
import com.polyphemus.sync.QueueDrainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber

/** Drain loop on io; drainNow serialised with grid tick; never blocks alarms (§2.3, §3.6-A). */
class SyncManager(
    private val drainer: QueueDrainer,
    private val dispatchers: PolyphemusDispatchers,
    private val drainIntervalMs: Long = 60_000L,
    /** After a pass that landed at least one row, with the time it finished. */
    private val onSent: suspend (Long) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _nightscoutError = MutableStateFlow<UiText?>(null)

    /** Process-scoped, never persisted. */
    val nightscoutError: StateFlow<UiText?> = _nightscoutError.asStateFlow()

    fun clearNightscoutError() {
        _nightscoutError.value = null
    }

    fun launch(scope: CoroutineScope) {
        scope.launch(dispatchers.io) {
            while (isActive) {
                drainNow()
                delay(drainIntervalMs)
            }
        }
    }

    /** Safe to call concurrently; the drainer holds a Mutex. */
    suspend fun drainNow() {
        val result = runCatching { drainer.drainOnce() }
            .onFailure { Timber.tag(TAG).w(it, "drain pass failed") }
            .getOrNull() ?: return
        _nightscoutError.update { nextNightscoutError(it, result) }
        if (result.sent > 0) {
            runCatching { onSent(clock()) }.onFailure { Timber.tag(TAG).w(it, "last-sent stamp not stored") }
        }
        if (result.sent > 0 || result.dropped > 0 || result.evicted > 0) {
            Timber.tag(TAG).i(
                "drain sent=%d retried=%d dropped=%d evicted=%d remaining=%d",
                result.sent, result.retried, result.dropped, result.evicted, result.remaining,
            )
        }
    }

    private companion object {
        const val TAG = "QueueDrainer"
    }
}

/** Held until a row lands: backed-off rows leave most passes with nothing due and no error. */
internal fun nextNightscoutError(previous: UiText?, result: DrainResult): UiText? = when {
    result.nightscoutError != null -> result.nightscoutError
    result.sent > 0 -> null
    else -> previous
}
