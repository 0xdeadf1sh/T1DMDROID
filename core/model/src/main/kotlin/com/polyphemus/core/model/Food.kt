package com.polyphemus.core.model

/** Per-100g facts; giOrNull 0..100 falls back to medium; customCurve buckets sum to 1.0. */
data class Food(
    val id: Long,
    val name: String,
    /** Variety or preparation, e.g. "boiled", "wholemeal". */
    val brand: String?,
    val carbsPer100g: Double,
    val giOrNull: Double?,
    val category: String,
    /** e.g. "USDA FDC", "user". */
    val source: String,
    val custom: Boolean,
    val customCurve: List<Double>? = null,
    /** Record-only; see [MealMacros]. */
    val proteinPer100g: Double? = null,
    val fatPer100g: Double? = null,
    val kcalPer100g: Double? = null,
)
