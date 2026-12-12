package com.polyphemus.core.model

/** Record-only nutrition beside a meal's carbs; no curve, calculator or forecast reads it. */
data class MealMacros(
    val proteinG: Double? = null,
    val fatG: Double? = null,
    val kcal: Double? = null,
) {
    val isEmpty: Boolean get() = proteinG == null && fatG == null && kcal == null

    companion object {
        val NONE = MealMacros()
    }
}

/** General Atwater factors, kcal per gram; the one copy. */
object Atwater {
    const val CARB_KCAL_PER_G = 4.0
    const val PROTEIN_KCAL_PER_G = 4.0
    const val FAT_KCAL_PER_G = 9.0

    /** Null unless all three are known: a missing macro is not zero. */
    fun kcal(carbsG: Double?, proteinG: Double?, fatG: Double?): Double? {
        if (carbsG == null || proteinG == null || fatG == null) return null
        return CARB_KCAL_PER_G * carbsG + PROTEIN_KCAL_PER_G * proteinG + FAT_KCAL_PER_G * fatG
    }
}

/** Per meal total; a macro is null unless every component carries it. */
fun mealMacrosOf(components: List<MealComponent>): MealMacros {
    if (components.isEmpty()) return MealMacros.NONE
    fun sum(f: (MealComponent) -> Double?): Double? {
        var s = 0.0
        for (c in components) s += f(c) ?: return null
        return s
    }
    return MealMacros(sum { it.protein }, sum { it.fat }, sum { it.kcal })
}

/** One logged meal as the daily totals read it. */
data class MealIntakeRow(
    val tsMs: Long,
    val tzOffsetMin: Int,
    val carbsG: Double,
    val macros: MealMacros,
)

/** A macro's sum over the [counted] meals of the day that carry it, out of [meals]. */
data class PartialSum(val sum: Double, val counted: Int, val meals: Int) {
    val complete: Boolean get() = counted == meals
}

/** [epochDay]: local calendar day by each row's own tzOffsetMin. */
data class DailyMealTotal(
    val epochDay: Long,
    val meals: Int,
    val carbsG: Double,
    val proteinG: PartialSum?,
    val fatG: PartialSum?,
    val kcal: PartialSum?,
)

/** Oldest day first; a macro with no carrier that day is null rather than 0. */
fun dailyMealTotals(rows: List<MealIntakeRow>): List<DailyMealTotal> =
    rows.groupBy { localEpochDay(it.tsMs, it.tzOffsetMin) }.toSortedMap().map { (day, of) ->
        fun partial(f: (MealMacros) -> Double?): PartialSum? {
            val known = of.mapNotNull { f(it.macros) }
            return if (known.isEmpty()) null else PartialSum(known.sum(), known.size, of.size)
        }
        DailyMealTotal(
            epochDay = day,
            meals = of.size,
            carbsG = of.sumOf { it.carbsG },
            proteinG = partial { it.proteinG },
            fatG = partial { it.fatG },
            kcal = partial { it.kcal },
        )
    }
