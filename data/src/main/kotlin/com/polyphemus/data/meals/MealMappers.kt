package com.polyphemus.data.meals

import com.polyphemus.core.model.Food
import com.polyphemus.core.model.InsulinKind
import com.polyphemus.core.model.InsulinType
import com.polyphemus.core.model.MealComponent
import com.polyphemus.data.db.DoseKind
import com.polyphemus.data.db.FoodEntity
import com.polyphemus.data.db.InsulinTypeEntity
import com.polyphemus.data.db.SavedMealItemEntity
import com.polyphemus.data.db.toBlob
import com.polyphemus.data.db.toDoubleList

internal fun FoodEntity.toModel(): Food = Food(
    id = id,
    name = name,
    brand = brand,
    carbsPer100g = carbsPer100g,
    giOrNull = gi,
    category = category,
    source = source,
    custom = custom,
    customCurve = customCurve?.toDoubleList(),
    proteinPer100g = proteinPer100g,
    fatPer100g = fatPer100g,
    kcalPer100g = kcalPer100g,
)

internal fun Food.toCustomEntity(nowMs: Long): FoodEntity = FoodEntity(
    id = id,
    name = name,
    brand = brand,
    carbsPer100g = carbsPer100g,
    gi = giOrNull,
    category = category.ifBlank { "Custom" },
    source = "user",
    custom = true,
    customCurve = customCurve?.toBlob(),
    updatedAt = nowMs,
    proteinPer100g = proteinPer100g,
    fatPer100g = fatPer100g,
    kcalPer100g = kcalPer100g,
)

internal fun Food.toComponent(grams: Double): MealComponent = MealComponent(
    foodId = id,
    name = name,
    grams = grams,
    carbsPer100g = carbsPer100g,
    giOrNull = giOrNull,
    customCurve = customCurve,
    proteinPer100g = proteinPer100g,
    fatPer100g = fatPer100g,
    kcalPer100g = kcalPer100g,
)

internal fun SavedMealItemEntity.toComponent(): MealComponent = MealComponent(
    foodId = foodId,
    name = name,
    grams = grams,
    carbsPer100g = carbsPer100g,
    giOrNull = gi,
    customCurve = customCurve?.toDoubleList(),
    proteinPer100g = proteinPer100g,
    fatPer100g = fatPer100g,
    kcalPer100g = kcalPer100g,
)

internal fun MealComponent.toItemEntity(mealId: Long): SavedMealItemEntity = SavedMealItemEntity(
    mealId = mealId,
    foodId = foodId,
    name = name,
    grams = grams,
    carbsPer100g = carbsPer100g,
    gi = giOrNull,
    customCurve = customCurve?.toBlob(),
    proteinPer100g = proteinPer100g,
    fatPer100g = fatPer100g,
    kcalPer100g = kcalPer100g,
)

internal fun InsulinTypeEntity.toModel(): InsulinType = InsulinType(
    id = id,
    name = name,
    kind = if (kind == DoseKind.BOLUS) InsulinKind.BOLUS else InsulinKind.BASAL,
    durationMin = durationMin,
    k = k,
    theta = theta,
    kaPerHour = kaPerHour,
    kePerHour = kePerHour,
    customCurve = customCurve?.toDoubleList(),
    builtin = builtin,
)

internal fun InsulinType.toEntity(nowMs: Long): InsulinTypeEntity = InsulinTypeEntity(
    id = id,
    name = name,
    kind = if (kind == InsulinKind.BOLUS) DoseKind.BOLUS else DoseKind.BASAL,
    durationMin = durationMin,
    k = k,
    theta = theta,
    kaPerHour = kaPerHour,
    kePerHour = kePerHour,
    customCurve = customCurve?.toBlob(),
    builtin = builtin,
    updatedAt = nowMs,
)
