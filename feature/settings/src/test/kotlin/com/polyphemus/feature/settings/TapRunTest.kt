package com.polyphemus.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TapRunTest {

    private fun TapRun.fired(vararg atMs: Long): List<Boolean> = atMs.map { tap(it) }

    @Test
    fun `the fifth quick tap fires and only that one`() {
        assertEquals(listOf(false, false, false, false, true), TapRun().fired(0, 300, 600, 900, 1_200))
    }

    @Test
    fun `a slow tap starts the count over`() {
        val r = TapRun()
        assertFalse(r.fired(0, 300, 600, 900).any { it })
        assertFalse("the gap broke the run", r.tap(3_000))
        assertTrue(r.fired(3_300, 3_600, 3_900, 4_200).last())
    }

    @Test
    fun `a sixth tap starts a new run rather than firing again`() {
        val r = TapRun()
        r.fired(0, 100, 200, 300, 400)
        assertFalse(r.tap(500))
    }

    @Test
    fun `the games are withheld from search until found`() {
        assertTrue(SettingsIndex.visible(true, gamesFound = false).none { it.screen == SettingsScreenKey.GAMES })
        assertTrue(SettingsIndex.visible(true, gamesFound = true).any { it.screen == SettingsScreenKey.GAMES })
    }
}
