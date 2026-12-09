package com.t1dm.app

import org.junit.Assert.assertEquals
import org.junit.Test

class TwinRouteTest {

    private fun trail(route: String?) = crumbsFor(route, null).map { EnglishStrings.resolve(it.label) to it.route }

    @Test
    fun `twin leads the wheel and BG follows`() {
        assertEquals(listOf("twin", "dashboard"), destinations.take(2).map { it.route })
    }

    @Test
    fun `twin and BG each have their own trail`() {
        assertEquals(listOf("Twin" to null), trail("twin"))
        assertEquals(listOf("Twin" to null), trail(null))
        assertEquals(listOf("BG" to null), trail("dashboard"))
    }

    @Test
    fun `the scan climbs back to Twin`() {
        assertEquals(listOf("Twin" to "twin", "Scan" to null), trail("twin/scan"))
        assertEquals(listOf("Twin" to "twin", "Scan" to null), trail("twin/shoot/{kind}"))
    }

    @Test
    fun `the runner climbs back to Twin`() {
        assertEquals(listOf("Twin" to "twin", "Run" to null), trail("twin/run"))
    }

    @Test
    fun `the captures gallery climbs back to Twin`() {
        assertEquals(listOf("Twin" to "twin", "Captured faces" to null), trail(CAPTURES_ROUTE))
    }

    @Test
    fun `placing a sensor climbs back to CGM, where it was opened`() {
        assertEquals(listOf("CGM" to "cgm", "Place" to null), trail("twin/place/{sensorId}"))
    }
}
