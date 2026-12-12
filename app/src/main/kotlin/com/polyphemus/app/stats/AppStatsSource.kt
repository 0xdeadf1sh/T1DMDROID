package com.polyphemus.app.stats

import com.polyphemus.core.common.NativeCore
import com.polyphemus.core.model.AdvancedStats
import com.polyphemus.core.model.StatsWindow
import com.polyphemus.core.model.UnitSpace
import com.polyphemus.data.stats.StatsRepository
import com.polyphemus.feature.stats.StatsSource
import kotlinx.coroutines.flow.Flow

class AppStatsSource(
    private val stats: StatsRepository,
    private val native: NativeCore,
) : StatsSource {

    override val targetRange = stats.targetRange
    override val unitSpace: Flow<UnitSpace> = stats.unitSpace

    override suspend fun setUnitSpace(space: UnitSpace) = stats.setUnitSpace(space)

    override suspend fun setTargetRange(lowMgdl: Int, highMgdl: Int) = stats.setTargetRange(lowMgdl, highMgdl)

    override fun kovatchevF(mgdl: Double): Double = native.kovatchevF(mgdl)

    override suspend fun localStats(window: StatsWindow, refresh: Boolean): AdvancedStats =
        stats.localStats(window, force = refresh)
}
