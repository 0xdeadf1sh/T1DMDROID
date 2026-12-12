package com.polyphemus.inference

import com.polyphemus.core.model.CgmReading
import com.polyphemus.core.model.CgmSourceId
import com.polyphemus.core.model.ReadingFlag
import com.polyphemus.core.model.ReadingProvenance
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BgSeriesAssemblyTest {

    @Test
    fun `a gap carries the last value and the series ends on whole patches`() {
        // 13 slots, slot 5 missing: 13 steps trims to 12, dropping the oldest.
        val rows = (0 until 13).filter { it != 5 }.map { reading(it, 100 + it) }.asReversed()

        val s = assembleBgSeries(rows, SRC, maxSteps = 100, minSteps = 6)!!

        assertEquals(slot(1), s.gridStartMs)
        assertArrayEquals(
            doubleArrayOf(101.0, 102.0, 103.0, 104.0, 104.0, 106.0, 107.0, 108.0, 109.0, 110.0, 111.0, 112.0),
            s.mgdl,
            0.0,
        )
        assertEquals("one missing slot leaves its patch measured", emptyList<Int>(), s.gapPatches)
    }

    @Test
    fun `a patch of interpolated slots is a gap and the anchor stays on the last measurement`() {
        // Patch 1 (slots 6..11) holds only interpolations; patch 2 ends on one measured row.
        val rows = ((0 until 6).map { reading(it, 100) } +
            (6 until 12).map { reading(it, 140, ReadingProvenance.INTERPOLATED) } +
            reading(12, 150) +
            (13 until 18).map { reading(it, 160, ReadingProvenance.INTERPOLATED) }).asReversed()

        val s = assembleBgSeries(rows, SRC, 18, 6)!!

        assertEquals(listOf(1), s.gapPatches)
        assertEquals(slot(12), s.anchorTsMs)
    }

    @Test
    fun `the last patch is never a gap`() {
        val rows = ((0 until 6).map { reading(it, 100) } +
            (6 until 12).map { reading(it, 140, ReadingProvenance.INTERPOLATED) }).asReversed()

        val s = assembleBgSeries(rows, SRC, 12, 6)!!

        assertEquals(emptyList<Int>(), s.gapPatches)
    }

    @Test
    fun `an empty first slot carries a margin row, never a later reading`() {
        // maxSteps 12 puts slot 0 before the window; slot 1 opens it empty.
        val rows = (listOf(reading(0, 180)) + (2..12).map { reading(it, 90) }).asReversed()

        val s = assembleBgSeries(rows, SRC, maxSteps = 12, minSteps = 6)!!

        assertEquals(slot(1), s.gridStartMs)
        assertEquals(180.0, s.mgdl[0], 0.0)
        assertEquals(90.0, s.mgdl[1], 0.0)
    }

    @Test
    fun `too few rows is no series`() {
        val rows = (0 until 5).map { reading(it, 100) }.asReversed()
        assertNull(assembleBgSeries(rows, SRC, 100, 6))
    }

    private fun slot(i: Int) = T0 + i * 300_000L

    private fun reading(i: Int, bg: Int, provenance: ReadingProvenance = ReadingProvenance.MEASURED) = CgmReading(
        sourceId = CgmSourceId(SRC),
        tsMs = slot(i),
        bgMgdl = bg,
        trendTenthsPerMin = null,
        minFromStart = null,
        quality = null,
        provenance = provenance,
        flag = ReadingFlag.NORMAL,
        tzOffsetMin = 0,
        rxWallMs = slot(i),
        rssi = null,
    )

    private companion object {
        const val SRC = "test:src"
        const val T0 = 1_700_000_100_000L
    }
}
