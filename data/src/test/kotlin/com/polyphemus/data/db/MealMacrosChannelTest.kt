package com.polyphemus.data.db

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MealMacrosChannelTest {

    private val meal = LoggedMealEntity(
        clientId = "c", tsMs = 600_000L, grams = 45.0, gi = 55.0, k = 3.0, theta = 20.0, durationMin = 240.0,
        customCurve = null, tzOffsetMin = 0, note = null, updatedAt = 1L,
    )

    /** An edit of protein, fat or kcal alone keeps every forecast and band correction. */
    @Test
    fun `macros are not part of the carbohydrate channel`() {
        assertFalse(meal.affectsChannel(meal.copy(proteinG = 30.0, fatG = 12.0, kcal = 420.0)))
        assertTrue(meal.affectsChannel(meal.copy(grams = 46.0)))
    }
}
