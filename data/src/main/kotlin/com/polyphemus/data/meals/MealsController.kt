package com.polyphemus.data.meals

import com.polyphemus.core.common.PolyphemusDispatchers
import com.polyphemus.core.model.Food
import com.polyphemus.core.model.MealComponent
import com.polyphemus.core.model.ResolvedMealCurve
import com.polyphemus.core.model.SavedMeal
import com.polyphemus.core.model.mealMacrosOf
import com.polyphemus.data.PolyphemusRepository
import com.polyphemus.data.curve.CurveEngine
import com.polyphemus.data.curve.MealCurveResolver
import com.polyphemus.data.db.FoodEntity
import com.polyphemus.data.db.LoggedMealEntity
import com.polyphemus.data.db.toBlob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.TimeZone

class MealsController(
    private val repository: PolyphemusRepository,
    private val resolver: MealCurveResolver,
    private val dispatchers: PolyphemusDispatchers,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun seedIfEmpty() = withContext(dispatchers.io) {
        if (repository.foodCount() == 0) {
            val ts = now()
            repository.seedFoods(
                FoodSeed.ROWS.map { r ->
                    FoodEntity(
                        name = r.name,
                        brand = r.brand,
                        carbsPer100g = r.carbsPer100g,
                        gi = r.gi,
                        category = r.category,
                        source = FoodSeed.SOURCE,
                        custom = false,
                        customCurve = null,
                        updatedAt = ts,
                    )
                },
            )
        }
    }

    suspend fun searchFoods(query: String, limit: Int = 30): List<Food> =
        repository.searchFoods(query, limit).map { it.toModel() }

    suspend fun searchGiFoods(query: String, limit: Int = 8): List<Food> =
        repository.searchFoodsWithGi(query, limit).map { it.toModel() }

    suspend fun browseFoods(limit: Int = 50): List<Food> =
        repository.browseFoods(limit).map { it.toModel() }

    val customFoods: Flow<List<Food>> =
        repository.observeCustomFoods().map { list -> list.map { it.toModel() } }

    val savedMeals: Flow<List<SavedMeal>> =
        repository.observeSavedMeals().map { headers ->
            headers.map { h ->
                SavedMeal(h.id, h.name, repository.savedMealItems(h.id).map { it.toComponent() })
            }
        }

    suspend fun resolvePreview(components: List<MealComponent>): ResolvedMealCurve =
        resolver.resolveCombined(components, startMs = 0L)

    suspend fun saveCustomFood(food: Food) =
        repository.upsertFood(food.toCustomEntity(now()))

    /** False if the row is gone or a bundled seed; see [PolyphemusRepository.updateCustomFood]. */
    suspend fun updateCustomFood(food: Food): Boolean =
        repository.updateCustomFood(food.toCustomEntity(now()))

    suspend fun deleteCustomFood(id: Long) = repository.deleteCustomFood(id)

    suspend fun saveMeal(name: String, components: List<MealComponent>): Long =
        repository.saveMeal(name, components.map { it.toItemEntity(0) }, now())

    /** False when the meal was deleted while it was being edited; nothing is written then. */
    suspend fun updateMeal(id: Long, name: String, components: List<MealComponent>): Boolean =
        repository.updateSavedMeal(id, name, components.map { it.toItemEntity(id) }, now())

    suspend fun deleteSavedMeal(id: Long) = repository.deleteSavedMeal(id)

    /** [LoggedMealEntity.customCurve] IS the resolved curve; carb channel reproduces it exactly. */
    suspend fun logMeal(components: List<MealComponent>, tsMs: Long = now()): LoggedMealEntity =
        withContext(dispatchers.io) {
            // Round-to-nearest, not floor: matches CGM/food/dose writers; floor misaligns carb/BG.
            val gridTs = Math.floorDiv(tsMs + CurveEngine.STEP_MS / 2, CurveEngine.STEP_MS) * CurveEngine.STEP_MS
            val resolved = resolver.resolveCombined(components, gridTs)
            val tz = TimeZone.getDefault().getOffset(gridTs) / 60_000
            val macros = mealMacrosOf(components)
            repository.logMeal(
                LoggedMealEntity(
                    clientId = "",
                    tsMs = gridTs,
                    grams = resolved.totalCarbs,
                    gi = null,
                    k = null,
                    theta = null,
                    durationMin = (resolved.values.size * (CurveEngine.STEP_MS / 60_000.0)),
                    customCurve = if (resolved.values.isEmpty()) null else resolved.values.toBlob(),
                    tzOffsetMin = tz,
                    note = null,
                    updatedAt = now(),
                    proteinG = macros.proteinG,
                    fatG = macros.fatG,
                    kcal = macros.kcal,
                ),
            )
        }
}
