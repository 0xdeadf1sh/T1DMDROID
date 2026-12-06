package com.t1dm.core.model

enum class MealModelKind { DISH, CARBS }

/** An installed photo model; never a forecast model, so it never reaches dosing. */
data class MealModelInfo(
    val id: String,
    val kind: MealModelKind,
    val selected: Boolean,
    val diskBytes: Long,
    val paramCount: Long?,
    /** e.g. "Food-101 top-1 82.1%"; null when the export reported none. */
    val metric: String?,
    val license: String?,
    val classes: Int,
)

data class DishGuess(
    val name: String,
    val prob: Float,
    val carbsPer100g: Double,
    /** Null where no measured GI exists; the caller keeps its own. */
    val gi: Double?,
    val servingG: Double,
) {
    val carbsG: Double get() = carbsPer100g * servingG / 100.0
}

sealed interface MealPhotoResult {
    data class Done(
        val dishes: List<DishGuess>,
        /** Null when no carbs model is selected or its output left the descriptor's range. */
        val carbsG: Double?,
        val millis: Long,
    ) : MealPhotoResult

    data class Refused(val reason: MealPhotoRefusal) : MealPhotoResult
}

enum class MealPhotoRefusal { NO_MODEL, UNREADABLE, FAILED }
