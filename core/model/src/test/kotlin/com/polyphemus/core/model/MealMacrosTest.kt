package com.polyphemus.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MealMacrosTest {

    @Test
    fun `atwater is 4 4 9 and needs all three macros`() {
        assertEquals(4.0 * 50 + 4.0 * 20 + 9.0 * 10, Atwater.kcal(50.0, 20.0, 10.0)!!, 0.0)
        assertNull(Atwater.kcal(50.0, null, 10.0))
        assertNull(Atwater.kcal(null, 20.0, 10.0))
    }

    @Test
    fun `a meal total is withheld when any component lacks that macro`() {
        val a = component(100.0, protein = 10.0, fat = 5.0, kcal = 200.0)
        val b = component(50.0, protein = 4.0, fat = null, kcal = null)
        val m = mealMacrosOf(listOf(a, b))
        assertEquals(14.0, m.proteinG!!, 1e-9)
        assertNull(m.fatG)
        assertNull(m.kcal)
        assertTrue(mealMacrosOf(emptyList()).isEmpty)
    }

    @Test
    fun `daily totals key on each row's own local day`() {
        val utcMidnight = 20_000L * 86_400_000L
        val rows = listOf(
            // 23:30 local at UTC+2 is the previous UTC day's 21:30, same local day as the next row.
            MealIntakeRow(utcMidnight - 150 * 60_000L, 120, 30.0, MealMacros(10.0, null, null)),
            MealIntakeRow(utcMidnight - 600 * 60_000L, 120, 20.0, MealMacros()),
            // 01:00 local at UTC-5 is 06:00 UTC on the same UTC day.
            MealIntakeRow(utcMidnight + 360 * 60_000L, -300, 40.0, MealMacros(5.0, 2.0, 300.0)),
        )
        val days = dailyMealTotals(rows)
        assertEquals(listOf(19_999L, 20_000L), days.map { it.epochDay })
        val first = days[0]
        assertEquals(2, first.meals)
        assertEquals(50.0, first.carbsG, 0.0)
        assertEquals(PartialSum(10.0, 1, 2), first.proteinG)
        assertFalse(first.proteinG!!.complete)
        assertNull(first.fatG)
        val second = days[1]
        assertTrue(second.kcal!!.complete)
        assertEquals(300.0, second.kcal!!.sum, 0.0)
    }

    @Test
    fun `local day honours the offset sign`() {
        assertEquals(0L, localEpochDay(0L, 0))
        assertEquals(-1L, localEpochDay(0L, -1))
        assertEquals(0L, localEpochDay(86_400_000L - 1, 0))
        assertEquals(1L, localEpochDay(86_400_000L - 60_000L, 1))
    }

    private fun component(grams: Double, protein: Double?, fat: Double?, kcal: Double?) = MealComponent(
        foodId = null, name = "x", grams = grams, carbsPer100g = 10.0, giOrNull = null,
        proteinPer100g = protein?.let { it * 100.0 / grams },
        fatPer100g = fat?.let { it * 100.0 / grams },
        kcalPer100g = kcal?.let { it * 100.0 / grams },
    )
}
