package com.polyphemus.feature.stats

import com.polyphemus.core.model.AdvancedStats
import com.polyphemus.core.model.StatsWindow
import com.polyphemus.core.model.TargetRange
import com.polyphemus.core.model.UnitSpace
import kotlinx.coroutines.flow.Flow

/** Port :app implements; :core:model types only, so this module needs no :data or :sync. */
interface StatsSource {
    /** Distinct from the alarm thresholds. */
    val targetRange: Flow<TargetRange>

    val unitSpace: Flow<UnitSpace>

    suspend fun setUnitSpace(space: UnitSpace)

    suspend fun setTargetRange(lowMgdl: Int, highMgdl: Int)

    /** mg/dL → Kovatchev risk space; the Rust authority. */
    fun kovatchevF(mgdl: Double): Double

    /** Off the main thread, memoized per window; [refresh] forces the reduction anyway. */
    suspend fun localStats(window: StatsWindow, refresh: Boolean = false): AdvancedStats
}
