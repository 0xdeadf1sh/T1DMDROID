package com.polyphemus.feature.health

import com.polyphemus.core.model.DailyMealTotal
import com.polyphemus.core.model.PartialSum
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MealTotalTrendsTest {

    @Test
    fun `a macro charts only the days every meal carried it`() {
        val totals = listOf(
            DailyMealTotal(10, 2, 80.0, PartialSum(40.0, 2, 2), PartialSum(10.0, 1, 2), null),
            DailyMealTotal(11, 1, 30.0, PartialSum(20.0, 1, 1), PartialSum(5.0, 1, 1), null),
        )
        val trends = mealTotalTrends(totals).associateBy { it.key }
        assertEquals(listOf(80.0, 30.0), trends.getValue("meal_carbs").points.map { it.second })
        assertEquals(listOf(40.0, 20.0), trends.getValue("meal_protein").points.map { it.second })
        assertEquals(listOf(5.0), trends.getValue("meal_fat").points.map { it.second })
        assertTrue("no kcal on any day, so no card", "meal_kcal" !in trends)
        assertEquals(11L * 86_400_000L + 43_200_000L, trends.getValue("meal_fat").points.single().first)
    }
}
