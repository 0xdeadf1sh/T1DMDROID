package com.polyphemus.feature.models

import com.polyphemus.core.model.ScoredPoint
import com.polyphemus.core.model.DtsZone
import com.polyphemus.core.model.TrendMatrix
import com.polyphemus.core.model.ClarkeZone
import com.polyphemus.core.model.ExcursionAccuracy
import com.polyphemus.core.model.HorizonMetrics
import com.polyphemus.core.model.PointBlock
import com.polyphemus.core.model.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

// Nothing here scores a forecast: horizons are synthetic, standing in for forecast_metrics_suite.
class ClarkeGridPickerTest {

    private fun points(n: Int): List<ScoredPoint> = List(n) {
        ScoredPoint(
            pred = 120.0 + it,
            truth = 118.0 + it,
            clarke = ClarkeZone.A,
            dts = DtsZone.A,
            dtsRisk = 0.05,
        )
    }

    private fun block(nPoints: Int) = PointBlock(
        rmsePoint = 20.0, maePoint = 15.0, rmseWinmean = 18.0, maeWinmean = 13.0, mard = 9.0,
        clarkeA = 82.0, clarkeAb = 96.0, clarkeD = 3.0, clarkeE = 1.0,
        dtsA = 93.0, dtsB = 5.0, dtsC = 1.0, dtsD = 0.7, dtsE = 0.3, dtsMeanAbsRisk = 0.18,
        skillPoint = 0.3, points = points(nPoints),
    )

    private val excursion = ExcursionAccuracy(recall = 0.8, precision = 0.7, nTrue = 5, nPred = 6)

    /** §6.2 — the grid draws the median line, so only it carries points. */
    private fun horizon(min: Int, n: Int, sufficient: Boolean = true) = HorizonMetrics(
        horizonMin = min,
        n = n,
        sufficient = sufficient,
        band = block(0),
        medianLine = block(n),
        rmsePersistPoint = 30.0,
        rmsePersistWinmean = 28.0,
        bandCov50 = 0.5,
        bandWidth50 = 40.0,
        bandCov90 = 0.9,
        bandWidth90 = 90.0,
        hypo = excursion,
        hyper = excursion,
        trend = TrendMatrix.EMPTY,
    )

    private fun suite(vararg hs: HorizonMetrics) = hs.toList()

    @Test
    fun `the grid opens on 60 minutes`() {
        assertEquals(60, CLARKE_GRID_DEFAULT_MIN)
        val pick = clarkeGridPick(suite(horizon(30, 40), horizon(60, 40), horizon(120, 40)), CLARKE_GRID_DEFAULT_MIN)
        assertEquals(60, pick.selected?.horizonMin)
    }

    @Test
    fun `the default is not the longest horizon`() {
        val hs = suite(horizon(30, 40), horizon(60, 40), horizon(120, 40))
        val pick = clarkeGridPick(hs, CLARKE_GRID_DEFAULT_MIN)
        assertNotEquals(hs.maxOf { it.horizonMin }, pick.selected?.horizonMin)
    }

    @Test
    fun `every scored horizon is offered, ascending, whatever order it arrived in`() {
        val pick = clarkeGridPick(suite(horizon(120, 40), horizon(30, 40), horizon(60, 40)), CLARKE_GRID_DEFAULT_MIN)
        assertEquals(listOf(30, 60, 120), pick.options)
    }

    @Test
    fun `a chosen horizon is the one resolved`() {
        val hs = suite(horizon(30, 40), horizon(60, 40), horizon(120, 40))
        assertEquals(30, clarkeGridPick(hs, 30).selected?.horizonMin)
        assertEquals(60, clarkeGridPick(hs, 60).selected?.horizonMin)
        assertEquals(120, clarkeGridPick(hs, 120).selected?.horizonMin)
    }

    @Test
    fun `the scatter, its n and its label come off one record`() {
        val hs = suite(horizon(30, 11), horizon(60, 22), horizon(120, 33))
        hs.forEach { h ->
            val sel = clarkeGridPick(hs, h.horizonMin).selected
            assertSame(h, sel)
            assertEquals(h.horizonMin, sel?.horizonMin)
            // ErrorGridFigure's `n=` against the tables' `n` column.
            assertEquals(sel?.n, sel?.medianLine?.points?.size)
        }
    }

    /** A choice is minutes not a position; survives a suite that gains/drops a horizon. */
    @Test
    fun `a choice absent from the suite resolves to the nearest offered horizon`() {
        assertEquals(30, clarkeGridPick(suite(horizon(30, 40), horizon(120, 40)), 60).selected?.horizonMin)
        assertEquals(120, clarkeGridPick(suite(horizon(30, 40), horizon(120, 40)), 100).selected?.horizonMin)
    }

    @Test
    fun `a tie resolves to the shorter horizon`() {
        assertEquals(45, clarkeGridPick(suite(horizon(45, 40), horizon(75, 40)), 60).selected?.horizonMin)
    }

    @Test
    fun `no scored horizon offers no choice and selects nothing`() {
        val pick = clarkeGridPick(emptyList(), CLARKE_GRID_DEFAULT_MIN)
        assertEquals(emptyList<Int>(), pick.options)
        assertNull(pick.selected)
        assertNull(pick.refusal(6))
    }

    @Test
    fun `an insufficient choice is refused by name, against its own n`() {
        val hs = suite(horizon(30, 40), horizon(60, 4, sufficient = false), horizon(120, 40))
        val pick = clarkeGridPick(hs, 60)
        assertEquals(UiText.res(R.string.models_insufficient_n, 60, 4, 6), pick.refusal(6))
    }

    @Test
    fun `an insufficient choice is never redrawn as a neighbouring horizon`() {
        val hs = suite(horizon(30, 40), horizon(60, 4, sufficient = false), horizon(120, 40))
        val pick = clarkeGridPick(hs, 60)
        assertEquals(60, pick.selected?.horizonMin)
        assertTrue(pick.selected?.sufficient == false)
    }

    @Test
    fun `a refused horizon keeps the picker usable`() {
        val hs = suite(horizon(30, 40), horizon(60, 4, sufficient = false), horizon(120, 40))
        val pick = clarkeGridPick(hs, 60)
        assertEquals(listOf(30, 60, 120), pick.options)
        assertNull(clarkeGridPick(hs, 120).refusal(6))
        assertEquals(120, clarkeGridPick(hs, 120).selected?.horizonMin)
    }

    @Test
    fun `a sufficient choice refuses nothing`() {
        val hs = suite(horizon(30, 40), horizon(60, 40), horizon(120, 40))
        assertNull(clarkeGridPick(hs, 60).refusal(6))
    }
}
