package com.polyphemus.app.notify

import com.polyphemus.app.EnglishStrings
import com.polyphemus.core.model.ForecastStatus
import com.polyphemus.core.model.UiText
import com.polyphemus.core.model.UnitSpace
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.Locale

class ChipTextTest {

    private lateinit var previousLocale: Locale

    @Before fun pinLocale() {
        previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
    }

    @After fun restoreLocale() = Locale.setDefault(previousLocale)

    private fun chipText(glance: BgGlance, unit: UnitSpace): String? =
        com.polyphemus.app.notify.chipText(glance, unit)?.let(EnglishStrings::resolve)

    @Test fun eligible_forecast_shows_bg_arrow_endpoint_and_horizon() {
        assertEquals("123 ↗ 140 30m", chipText(glance(), UnitSpace.MgDl))
        assertEquals("6.8 ↗ 7.8 30m", chipText(glance(), UnitSpace.MmolL))
        assertEquals("123 ↗ 140 2h", chipText(glance(horizonMin = 120), UnitSpace.MgDl))
    }

    @Test fun ineligible_forecast_drops_to_bg_and_arrow() {
        assertEquals("123 ↗", chipText(glance(eligible = false), UnitSpace.MgDl))
        assertEquals("123 ↗", chipText(glance(fcEnd = null), UnitSpace.MgDl))
    }

    @Test fun no_arrow_leaves_no_stray_space() {
        assertEquals("123", chipText(glance(eligible = false, trend = null), UnitSpace.MgDl))
    }

    @Test fun no_reading_shows_no_chip() {
        assertNull(chipText(glance(bg = null), UnitSpace.MgDl))
    }

    private fun glance(
        bg: Int? = 123,
        trend: GlanceTrend? = GlanceTrend.RISING,
        eligible: Boolean = true,
        fcEnd: Int? = 140,
        horizonMin: Int = 30,
    ) = BgGlance(
        bgMgdl = bg, trendTenths = null, readingAgeMs = 60_000L, band = null,
        trend = trend, fcTrend = GlanceTrend.RISING, forecastEligible = eligible,
        forecastStatus = ForecastStatus.OK, fcEndMgdl = fcEnd, horizonSteps = horizonMin / 5, horizonMin = horizonMin,
        warmup = false, signalLoss = false, stale = false, forecastUnavailable = !eligible,
        predictedLowCrossing = false, predictedHighCrossing = false, alarmActive = false,
        unsure = false, approaching = null, urgent = null, summary = UiText.raw(""),
    )
}
