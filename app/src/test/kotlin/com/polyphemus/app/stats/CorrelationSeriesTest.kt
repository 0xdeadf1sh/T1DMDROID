package com.polyphemus.app.stats

import com.polyphemus.core.model.MealIntakeRow
import com.polyphemus.core.model.MealMacros
import com.polyphemus.core.model.Measurement
import com.polyphemus.core.model.MeasurementType
import com.polyphemus.core.model.StatSample
import com.polyphemus.core.model.TargetRange
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

class CorrelationSeriesTest {

    private val day = 20_513L
    private val ms = day * 86_400_000L + 12 * 3_600_000L

    private fun keys(
        samples: List<StatSample> = emptyList(),
        recordSteps: Boolean = false,
        types: List<MeasurementType> = emptyList(),
        rows: List<Measurement> = emptyList(),
        meals: List<MealIntakeRow> = emptyList(),
        fromDay: Long = day,
    ) = correlationSeries(
        samples, TargetRange(70, 180), recordSteps, types, rows, emptyMap(), meals, null, emptyList(),
        ZoneId.of("UTC"), fromDay, day,
    ).map { it.key }

    @Test fun onlySeriesWithDataAreOffered() {
        assertEquals(emptyList<String>(), keys())
        val bg = listOf(StatSample(ms, 0, 120.0, null, null, null, 300L, null))
        assertEquals(listOf("bg_mean", "bg_in_range"), keys(samples = bg))
        assertEquals(listOf("bg_mean", "bg_in_range", "steps"), keys(samples = bg, recordSteps = true))
    }

    @Test fun aTrackerThatIsOffOffersNothing() {
        val w = Measurement(1, "weight", ms, 0, 70.0, null, null, "manual", 0L)
        assertEquals(emptyList<String>(), keys(rows = listOf(w)))
        assertEquals(listOf("weight"), keys(types = listOf(MeasurementType.WEIGHT), rows = listOf(w)))
    }

    @Test fun macrosAppearOnlyOnDaysEveryMealCarriesThem() {
        val meals = listOf(
            MealIntakeRow(ms, 0, 40.0, MealMacros(proteinG = 20.0)),
            MealIntakeRow(ms + 1, 0, 30.0, MealMacros(proteinG = 10.0, fatG = 5.0)),
        )
        assertEquals(listOf("meal_carbs", "meal_protein"), keys(meals = meals))
    }

    @Test fun dataBeforeTheLagDayIsDropped() {
        val bg = listOf(StatSample(ms - 2 * 86_400_000L, 0, 120.0, null, null, null, null, null))
        assertEquals(emptyList<String>(), keys(samples = bg))
        assertEquals(listOf("bg_mean", "bg_in_range"), keys(samples = bg, fromDay = day - 1))
    }
}
