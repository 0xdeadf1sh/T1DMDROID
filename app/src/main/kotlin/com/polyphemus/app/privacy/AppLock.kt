package com.polyphemus.app.privacy

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-scoped, so a new process starts locked. Holds no secret: the OS prompt decides. */
class AppLock(private val clock: () -> Long = SystemClock::elapsedRealtime) {

    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    // The credential screen stops our activity; that stop must not count as leaving.
    @Volatile private var authenticating = false
    private var stoppedAtMs: Long? = null

    fun beginAuth() {
        authenticating = true
    }

    fun endAuth(success: Boolean) {
        authenticating = false
        if (success) {
            stoppedAtMs = null
            _unlocked.value = true
        }
    }

    /** Immediate timeout locks here, so the overlay is drawn before the window returns. */
    fun onUiStopped(timeoutMin: Int) {
        if (authenticating || !_unlocked.value) return
        if (timeoutMin <= 0) _unlocked.value = false else stoppedAtMs = clock()
    }

    /** Clears a prompt whose callback never came, so it cannot disarm the lock for good. */
    fun onUiStarted(timeoutMin: Int) {
        authenticating = false
        val at = stoppedAtMs ?: return
        stoppedAtMs = null
        if (clock() - at >= timeoutMin * 60_000L) _unlocked.value = false
    }
}
