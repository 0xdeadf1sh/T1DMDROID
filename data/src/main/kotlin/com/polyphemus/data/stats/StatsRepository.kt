package com.polyphemus.data.stats

import com.polyphemus.core.model.ReadingProvenance
import com.polyphemus.core.common.NativeCore
import com.polyphemus.core.common.PolyphemusDispatchers
import com.polyphemus.core.model.AdvancedStats
import com.polyphemus.core.model.StatSample
import com.polyphemus.core.model.StatsWindow
import com.polyphemus.core.model.TargetRange
import com.polyphemus.core.model.UnitSpace
import com.polyphemus.data.PolyphemusRepository
import com.polyphemus.data.db.SampleEntity
import com.polyphemus.data.db.SampleWindowFingerprint
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Union is upstream. Default dispatcher; sparse window -> EMPTY, never throws. */
class StatsRepository(
    private val repository: PolyphemusRepository,
    private val native: NativeCore,
    private val dispatchers: PolyphemusDispatchers,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Persisted as `"low:high"`, mg/dL. */
    val targetRange: Flow<TargetRange> = repository.observeKv(KV_TARGET_RANGE).map(::parseTargetRange)

    suspend fun currentTargetRange(): TargetRange = parseTargetRange(repository.getKv(KV_TARGET_RANGE))

    suspend fun setTargetRange(lowMgdl: Int, highMgdl: Int) {
        val lo = lowMgdl.coerceIn(TargetRange.MIN, TargetRange.MAX - 1)
        val hi = highMgdl.coerceIn(lo + 1, TargetRange.MAX)
        repository.putKv(KV_TARGET_RANGE, "$lo:$hi", clock())
    }

    val unitSpace: Flow<UnitSpace> = repository.observeKv(KV_UNIT_SPACE).map(::parseUnitSpace)

    suspend fun currentUnitSpace(): UnitSpace = parseUnitSpace(repository.getKv(KV_UNIT_SPACE))

    suspend fun setUnitSpace(space: UnitSpace) {
        repository.putKv(KV_UNIT_SPACE, space.name, clock())
    }

    /** AdvancedStats over [now-window,now]. agpBins divides 1440. Memoized, force recomputes. */
    suspend fun localStats(
        window: StatsWindow,
        agpBins: Int = DEFAULT_AGP_BINS,
        force: Boolean = false,
    ): AdvancedStats {
        val target = currentTargetRange()
        // Snap upper edge down to grid, else interval slides every call and the memo is unsound.
        val to = clock() / PolyphemusRepository.GRID_MS * PolyphemusRepository.GRID_MS
        val from = to - window.millis
        val key = CacheKey(window, target, to, agpBins)

        // One lock across read-compute-store; second caller waits, gets the first's answer.
        return cacheLock.withLock {
            val fingerprint = repository.sampleWindowFingerprint(from, to)
            if (!force) {
                statsCache[window]?.takeIf { it.key == key && it.fingerprint == fingerprint }
                    ?.let { return@withLock it.stats }
            }
            val rows = repository.samplesInRange(from, to)
            withContext(dispatchers.default) {
                native.advancedStats(rows.map { it.toStatSample() }, target.lowMgdl, target.highMgdl, agpBins)
            }.also { statsCache[window] = CacheEntry(key, fingerprint, it) }
        }
    }

    /** AdvancedStats over [fromMs, toMs] at the current target; unmemoized, a report asks once. */
    suspend fun rangeStats(fromMs: Long, toMs: Long, agpBins: Int = DEFAULT_AGP_BINS): AdvancedStats {
        val target = currentTargetRange()
        val rows = repository.samplesInRange(fromMs, toMs)
        return withContext(dispatchers.default) {
            native.advancedStats(rows.map { it.toStatSample() }, target.lowMgdl, target.highMgdl, agpBins)
        }
    }

    /** Everything the reduction is a function of; equal to this = equal SampleWindowFingerprint. */
    private data class CacheKey(
        val window: StatsWindow,
        val target: TargetRange,
        val toMs: Long,
        val agpBins: Int,
    )

    private data class CacheEntry(
        val key: CacheKey,
        val fingerprint: SampleWindowFingerprint,
        val stats: AdvancedStats,
    )

    /** One memo per StatsWindow: push loop asks all three, screen one; single slot would evict. */
    private val statsCache = mutableMapOf<StatsWindow, CacheEntry>()
    private val cacheLock = Mutex()

    /** Process-preserving wipe: derived PATIENT data, app-lifetime. Residency, not correctness. */
    suspend fun invalidateCache() = cacheLock.withLock { statsCache.clear() }

    /** Oldest first, with the same measured-only BG mapping the core reduction is fed. */
    suspend fun statSamples(fromMs: Long, toMs: Long): List<StatSample> =
        repository.samplesInRange(fromMs, toMs).map { it.toStatSample() }

    private companion object {
        const val KV_TARGET_RANGE = "stats.target_range"
        const val KV_UNIT_SPACE = "stats.unit_space"
        const val DEFAULT_AGP_BINS = 48
    }
}

internal fun parseTargetRange(raw: String?): TargetRange {
    val parts = raw?.split(':') ?: return TargetRange.DEFAULT
    val lo = parts.getOrNull(0)?.toIntOrNull()
    val hi = parts.getOrNull(1)?.toIntOrNull()
    return if (lo != null && hi != null && lo < hi) TargetRange(lo, hi) else TargetRange.DEFAULT
}

internal fun parseUnitSpace(raw: String?): UnitSpace =
    raw?.let { runCatching { UnitSpace.valueOf(it) }.getOrNull() } ?: UnitSpace.MgDl

/** Null or unmeasured BG=0.0, excluded from metrics (SPEC/invariants.md §1); curve events null. */
internal fun SampleEntity.toStatSample(): StatSample = StatSample(
    tsMs = ts,
    // Offset stamped on the row, never phone's now: a 90-day window may straddle DST or a flight.
    tzOffsetMin = tzOffsetMin,
    bgMgdl = bgMgdl?.takeIf { bgProvenance !in NOT_MEASURED }?.toDouble() ?: 0.0,
    carbsG = null,
    bolusU = null,
    basalU = null,
    steps = steps?.toLong(),
    mood = mood,
)

private val NOT_MEASURED = setOf(ReadingProvenance.INTERPOLATED)
