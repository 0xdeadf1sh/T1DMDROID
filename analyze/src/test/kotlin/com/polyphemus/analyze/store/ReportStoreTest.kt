package com.polyphemus.analyze.store

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ReportStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private class XorSealer : Sealer {
        override fun seal(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5a).toByte() }
        override fun open(sealed: ByteArray) = seal(sealed)
        override fun destroy() = Unit
    }

    private fun job(capture: String = "c1") =
        PendingJob(id = "j", model = "eye", outputs = 3, meta = "{}", token = "external", submittedAt = 10, capture = capture)

    private fun store(dir: File, migrate: suspend (suspend (LegacyResult) -> Unit) -> Unit = {}): ReportStore {
        var t = 100L
        return ReportStore(dir, XorSealer(), migrate, clock = { t++ })
    }

    @Test
    fun `a stored report and its thumbnail read back from a fresh store`() = runTest {
        val dir = tmp.newFolder("reports")
        val y = doubleArrayOf(0.25, -1.5, 3.0)
        val added = store(dir).add(job(), y, takenAt = 7, thumb = byteArrayOf(1, 2, 3), persist = true)

        val again = store(dir)
        again.load()
        val r = again.items.value!!.single()
        assertEquals(added.id, r.id)
        assertArrayEquals(y, r.y, 0.0)
        assertEquals(7, r.takenAt)
        assertEquals("eye", r.model)
        assertEquals("external", r.modality)
        assertEquals("c1", r.capture)
        assertArrayEquals(byteArrayOf(1, 2, 3), again.thumb(r.id))
    }

    @Test
    fun `an unpersisted report is listed and leaves no file`() = runTest {
        val dir = tmp.newFolder("reports")
        val s = store(dir)
        val r = s.add(job(), doubleArrayOf(1.0), takenAt = 7, thumb = byteArrayOf(1), persist = false)
        assertFalse(r.stored)
        assertEquals(r.id, s.items.value!!.single().id)
        assertTrue(dir.listFiles { f -> f.name.endsWith(".rep") || f.name.endsWith(".thumb") }!!.isEmpty())
        assertNull(s.thumb(r.id))
    }

    @Test
    fun `reports list newest first and delete removes the files`() = runTest {
        val dir = tmp.newFolder("reports")
        val s = store(dir)
        val a = s.add(job(), doubleArrayOf(1.0), 1, null, persist = true)
        val b = s.add(job(), doubleArrayOf(2.0), 2, byteArrayOf(9), persist = true)
        assertEquals(listOf(b.id, a.id), s.items.value!!.map { it.id })
        s.delete(setOf(b.id))
        assertEquals(listOf(a.id), s.items.value!!.map { it.id })
        assertFalse(File(dir, "${b.id}.rep").exists())
        assertFalse(File(dir, "${b.id}.thumb").exists())
    }

    @Test
    fun `legacy results are written once under their stable ids`() = runTest {
        val dir = tmp.newFolder("reports")
        val legacy = LegacyResult("c1-0", job(), doubleArrayOf(4.0), at = 50, takenAt = 40, thumb = byteArrayOf(7))
        repeat(2) {
            val s = store(dir) { sink -> sink(legacy) }
            s.load()
            val r = s.items.value!!.single()
            assertEquals("c1-0", r.id)
            assertEquals(50, r.at)
            assertEquals(40, r.takenAt)
            assertArrayEquals(byteArrayOf(7), s.thumb("c1-0"))
        }
    }

    @Test
    fun `a failed migration still loads what is stored`() = runTest {
        val dir = tmp.newFolder("reports")
        store(dir).add(job(), doubleArrayOf(1.0), 1, null, persist = true)
        val s = store(dir) { error("capture store unreadable") }
        s.load()
        assertEquals(1, s.items.value!!.size)
    }

    @Test
    fun `wipe leaves nothing`() = runTest {
        val dir = tmp.newFolder("reports")
        val s = store(dir)
        s.add(job(), doubleArrayOf(1.0), 1, byteArrayOf(1), persist = true)
        s.wipe()
        assertTrue(s.items.value!!.isEmpty())
        assertTrue(dir.listFiles()!!.isEmpty())
    }
}
