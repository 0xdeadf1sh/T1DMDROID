package com.polyphemus.analyze.store

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KeyInfoTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `round-trips, and an unused key set reads as never used`() {
        val fresh = KeyInfo(1_000, mapOf("cc" to "ab", "mult" to "cd", "rot" to "ef"))
        assertEquals(fresh, KeyInfo.parse(fresh.toJson()))
        val used = fresh.copy(committedAt = 2_000, lastUsedAt = 3_000, jobs = 4)
        assertEquals(used, KeyInfo.parse(used.toJson()))
    }

    @Test
    fun `sha256 is the file's digest`() {
        val f = tmp.newFile().apply { writeText("abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", KeyInfo.sha256(f))
    }

    @Test
    fun `the record lives in the key set and goes with it`() {
        val files = AnalyzeFiles(tmp.newFolder())
        files.prepareKeyDirs()
        files.keyInfo = KeyInfo(1, mapOf("cc" to "00"))
        assertEquals(1L, files.keyInfo?.createdAt)
        files.dropKeySet()
        assertEquals(null, files.keyInfo)
    }
}
