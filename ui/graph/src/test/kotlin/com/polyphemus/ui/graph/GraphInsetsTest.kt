package com.polyphemus.ui.graph

import com.polyphemus.core.model.UnitSpace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphInsetsTest {
    private fun shape(s: String) = String(CharArray(s.length) { if (s[it].isDigit()) '8' else s[it] })

    private fun isSubsequence(small: String, big: String): Boolean {
        var j = 0
        for (c in big) if (j < small.length && small[j] == c) j++
        return j == small.length
    }

    @Test
    fun templatesCoverEveryLabelShapeEachUnitCanDraw() {
        val shapes = yLabelTemplates().map(::shape).distinct()
        val labels = (-99..999).map { formatValue(it.toFloat(), UnitSpace.MgDl) } +
            (-99..555).map { formatValue(it / 10f, UnitSpace.MmolL) } +
            (-400..400).map { formatValue(it / 100f, UnitSpace.Kovatchev) }
        for (l in labels) {
            assertTrue("$l uncovered", shapes.any { isSubsequence(shape(l), it) })
        }
    }

    @Test
    fun templatesHoldEveryDigitInEveryShape() {
        val t = yLabelTemplates()
        assertEquals(50, t.size)
        for (d in '0'..'9') assertTrue(t.any { s -> s.filter(Char::isDigit).all { it == d } })
    }

    @Test
    fun rowLabelUnderTheTagIsDroppedNotShifted() {
        assertNull(rowLabelX(tickPx = 60f, width = 40f, plotLeft = 50f, plotRight = 500f, rowFrom = 90f))
        assertEquals(130f, rowLabelX(150f, 40f, 50f, 500f, 90f)!!, 0f)
    }

    @Test
    fun rowLabelClampsIntoThePlot() {
        assertEquals(460f, rowLabelX(495f, 40f, 50f, 500f, 50f)!!, 0f)
        assertEquals(50f, rowLabelX(40f, 40f, 50f, 500f, 50f)!!, 0f)
        assertEquals(50f, rowLabelX(60f, 40f, 50f, 70f, 50f)!!, 0f)
    }
}
