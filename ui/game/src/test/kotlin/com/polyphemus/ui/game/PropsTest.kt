package com.polyphemus.ui.game

import com.polyphemus.core.model.AlertThresholds
import com.polyphemus.core.model.CgmReading
import com.polyphemus.core.model.CgmSourceId
import com.polyphemus.core.model.GamePropDensity
import com.polyphemus.core.model.ReadingFlag
import com.polyphemus.core.model.ReadingProvenance
import com.polyphemus.core.model.UnitSpace
import com.polyphemus.ui.graph.buildGraphFrame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PropsTest {

    private val GRID = 300_000L
    private val T0 = 1_700_000_000_000L
    private val alarms = AlertThresholds(55, 70, 180, 250)

    private fun reading(ts: Long, bg: Int?, flag: ReadingFlag = ReadingFlag.NORMAL) = CgmReading(
        sourceId = CgmSourceId("t"), tsMs = ts, bgMgdl = bg, trendTenthsPerMin = 0,
        minFromStart = 60, quality = 100, provenance = ReadingProvenance.MEASURED, flag = flag,
        tzOffsetMin = 0, rxWallMs = ts, rssi = -60,
    )

    /** Six hours of trace, 1080 m. */
    private fun day(bg: (Int) -> Int?): List<CgmReading> = (0 until 72).map { reading(T0 + it * GRID, bg(it)) }

    private fun trackOf(rs: List<CgmReading>) =
        buildGameTrack(TrackTrace.of(buildGraphFrame(rs, UnitSpace.MgDl, maxPoints = rs.size + 1)))

    private fun ascending(f: PropField) = (1 until f.size).all { f.xs[it] >= f.xs[it - 1] }

    @Test fun theSameTrackGrowsTheSameWorld() {
        val rs = day { 100 + (it % 7) * 9 }
        val a = buildProps(trackOf(rs), rs, alarms,GamePropDensity.Busy)
        val b = buildProps(trackOf(rs), rs, alarms,GamePropDensity.Busy)
        assertArrayEquals(a.ground.xs, b.ground.xs, 0f)
        assertArrayEquals(a.ground.kinds, b.ground.kinds)
        assertArrayEquals(a.clouds.seeds, b.clouds.seeds, 0f)
    }

    @Test fun everyFieldIsSortedAndBusyOutnumbersSparse() {
        val rs = day { 120 }
        val sparse = buildProps(trackOf(rs), rs, alarms,GamePropDensity.Sparse)
        val busy = buildProps(trackOf(rs), rs, alarms,GamePropDensity.Busy)
        for (f in listOf(sparse.ground, sparse.clouds, sparse.birds)) {
            assertTrue(ascending(f))
        }
        assertTrue("${busy.ground.size} vs ${sparse.ground.size}", busy.ground.size > 3 * sparse.ground.size / 2)
        assertTrue(busy.clouds.size > sparse.clouds.size)
        // 1080 m at 110 m ± 40 %: between 6 and 17 stands.
        assertTrue("${sparse.ground.size}", sparse.ground.size in 6..17)
    }

    @Test fun nothingStandsOverAGap() {
        // Readings 30..41 missing: a one-hour chasm in the middle of the trace.
        val rs = day { if (it in 30..41) null else 120 }.filter { it.bgMgdl != null }
        val track = trackOf(rs)
        val set = buildProps(track, rs, alarms,GamePropDensity.Busy)
        val f = set.ground
        for (i in 0 until f.size) assertTrue("x=${f.xs[i]}", track.groundAt(f.xs[i]).isFinite())
    }

    @Test fun groundPropsStandOnTheGroundAndSkyPropsAbove() {
        val rs = day { 140 }
        val track = trackOf(rs)
        val set = buildProps(track, rs, alarms,GamePropDensity.Busy)
        for (i in 0 until set.ground.size) {
            assertEquals(track.groundAt(set.ground.xs[i]), set.ground.ys[i], 1e-3f)
        }
        for (f in listOf(set.clouds, set.birds)) {
            for (i in 0 until f.size) assertTrue(f.ys[i] > track.groundAt(f.xs[i]) + 10f)
        }
    }

    @Test fun oneSignPerExcursionAtItsExtreme() {
        val bg = intArrayOf(120, 65, 52, 60, 120, 120, 200, 260, 240, 120, 65, 120)
        val rs = bg.mapIndexed { i, v -> reading(T0 + i * GRID, v) }
        val set = buildProps(trackOf(rs), rs, alarms,GamePropDensity.Sparse)
        assertEquals(3, set.signs.size)
        assertEquals(PropKind.SignLow, set.signs.kindAt(0))
        assertEquals(52f, set.signs.amounts[0], 0f)
        assertEquals(PropKind.SignHigh, set.signs.kindAt(1))
        assertEquals(260f, set.signs.amounts[1], 0f)
        assertEquals(PropKind.SignLow, set.signs.kindAt(2))
        assertEquals("LO", set.signLabels[0])
        assertEquals("HI", set.signLabels[1])
        assertEquals(set.signs.size, set.signLabels.size)
    }

    @Test fun aRunAtExactlyTheHighThresholdStillGrowsOneSign() {
        val bg = intArrayOf(120, 200, 180, 180, 120)
        val rs = bg.mapIndexed { i, v -> reading(T0 + i * GRID, v) }
        val set = buildProps(trackOf(rs), rs, alarms, GamePropDensity.Sparse)
        assertEquals(1, set.signs.size)
        assertEquals(PropKind.SignHigh, set.signs.kindAt(0))
        assertEquals(200f, set.signs.amounts[0], 0f)
    }

    @Test fun aDropoutCutsAnExcursionInTwo() {
        val rs = listOf(
            reading(T0, 60), reading(T0 + GRID, 55),
            reading(T0 + 20 * GRID, 58), reading(T0 + 21 * GRID, 120),
        )
        val set = buildProps(trackOf(rs), rs, alarms,GamePropDensity.Sparse)
        assertEquals(2, set.signs.size)
    }

    @Test fun obstaclesTraceTheSolidPropsOnly() {
        val rs = day { 130 }
        val track = trackOf(rs)
        val set = buildProps(track, rs, alarms, GamePropDensity.Busy)
        val all = set.obstacles(teeX = -1_000f, behindM = 0f, aheadM = 0f)
        assertTrue("${all.size} boxes for ${set.ground.size} stands", all.size >= set.ground.size)
        for (o in all) {
            assertTrue(o.halfW > 0f && o.h > 0f && o.lift >= 0f)
            assertTrue(track.groundAt(o.x).isFinite())
        }
        val inset = set.obstacles(teeX = -1_000f, behindM = 0f, aheadM = 0f, insetM = 3f)
        assertEquals(all.size, inset.size)
        for (k in all.indices) {
            assertTrue(inset[k].halfW <= all[k].halfW && inset[k].h <= all[k].h)
            if (all[k].lift > 0f) assertEquals(all[k].lift + 3f, inset[k].lift, 1e-3f)
        }
    }

    @Test fun theKeepOutClearsAheadOfTheTeeAndBehindIt() {
        val rs = day { 130 }
        val set = buildProps(trackOf(rs), rs, alarms, GamePropDensity.Busy)
        val tee = set.ground.xs[3]
        val cleared = set.obstacles(teeX = tee, behindM = 15f, aheadM = 80f)
        for (o in cleared) assertTrue("${o.x} vs tee $tee", o.x + o.halfW < tee - 15f || o.x - o.halfW > tee + 80f)
        assertTrue(cleared.size < set.obstacles(teeX = -1_000f, behindM = 0f, aheadM = 0f).size)
    }

    @Test fun noThresholdsMeansNoSigns() {
        val rs = day { 50 }
        val set = buildProps(trackOf(rs), rs, null,GamePropDensity.Sparse)
        assertEquals(0, set.signs.size)
    }
}
