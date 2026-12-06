package com.t1dm.core.model

/** IOB/COB from LOGGED DOSES only, never announced (§3.6-F); iobZeroMs is display-only. */
data class IobCobReadout(
    val atMs: Long,
    val iobU: Double,
    val cobG: Double,
    val minsSinceLastLoggedInsulin: Long?,
    val hasBasalSchedule: Boolean,
    val iobZeroMs: Long? = null,
)

/** Only GI-bearing logged meals qualify: multi-food builder meals carry a custom curve, null GI. */
data class RecentMeal(val grams: Double, val gi: Double)

enum class GiChip(val gi: Double) {
    JUICE(100.0),
    WHITE_BREAD(75.0),
    RICE(65.0),
    MIXED(50.0),
    PASTA(35.0),
}
