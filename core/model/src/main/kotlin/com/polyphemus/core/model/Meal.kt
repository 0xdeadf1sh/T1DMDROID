package com.polyphemus.core.model

/** Snapshots carbs-per-100g/GI/shape at add time; foodId is a soft link, null for ad-hoc. */
data class MealComponent(
    val foodId: Long?,
    val name: String,
    val grams: Double,
    val carbsPer100g: Double,
    val giOrNull: Double?,
    val customCurve: List<Double>? = null,
    val proteinPer100g: Double? = null,
    val fatPer100g: Double? = null,
    val kcalPer100g: Double? = null,
) {
    /** Grams of carbohydrate in this portion. */
    val carbs: Double get() = carbsPer100g * grams / 100.0
    val protein: Double? get() = proteinPer100g?.let { it * grams / 100.0 }
    val fat: Double? get() = fatPer100g?.let { it * grams / 100.0 }
    val kcal: Double? get() = kcalPer100g?.let { it * grams / 100.0 }
}

data class SavedMeal(
    val id: Long,
    val name: String,
    val components: List<MealComponent>,
) {
    val totalCarbs: Double get() = components.sumOf { it.carbs }
}

/** Carb-appearance (Ra) curve: values are g per stepMs, integrating to totalCarbs over window. */
data class ResolvedMealCurve(
    val totalCarbs: Double,
    val values: List<Double>,
    val stepMs: Long,
) {
    /** Minutes from the meal start to the rate maximum. */
    val peakMin: Double
        get() {
            if (values.isEmpty()) return 0.0
            val i = values.indices.maxByOrNull { values[it] } ?: 0
            return (i + 1) * (stepMs / 60_000.0)
        }

    companion object {
        val EMPTY = ResolvedMealCurve(0.0, emptyList(), 300_000L)
    }
}
