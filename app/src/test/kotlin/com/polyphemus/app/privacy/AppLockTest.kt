package com.polyphemus.app.privacy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockTest {

    private var now = 0L
    private val lock = AppLock { now }

    private fun unlock() {
        lock.beginAuth()
        lock.endAuth(true)
    }

    @Test
    fun `a new process starts locked`() {
        assertFalse(lock.unlocked.value)
    }

    @Test
    fun `immediate timeout locks on the way out`() {
        unlock()
        lock.onUiStopped(0)
        assertFalse(lock.unlocked.value)
    }

    @Test
    fun `a short absence keeps it open, a long one locks it`() {
        unlock()
        lock.onUiStopped(5)
        now += 4 * 60_000L
        lock.onUiStarted(5)
        assertTrue(lock.unlocked.value)
        lock.onUiStopped(5)
        now += 5 * 60_000L
        lock.onUiStarted(5)
        assertFalse(lock.unlocked.value)
    }

    @Test
    fun `the credential screen's own stop does not relock`() {
        unlock()
        lock.beginAuth()
        lock.onUiStopped(0)
        lock.onUiStarted(0)
        lock.endAuth(true)
        assertTrue(lock.unlocked.value)
    }

    @Test
    fun `a failed prompt leaves it locked`() {
        lock.beginAuth()
        lock.endAuth(false)
        assertFalse(lock.unlocked.value)
    }

    @Test
    fun `a prompt that never answered cannot disarm the next stop`() {
        unlock()
        lock.beginAuth()
        lock.onUiStarted(0)
        lock.onUiStopped(0)
        assertFalse(lock.unlocked.value)
    }
}
