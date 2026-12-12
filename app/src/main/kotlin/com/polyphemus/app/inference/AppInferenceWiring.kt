package com.polyphemus.app.inference

import com.polyphemus.cgm.ConnectedCgmRegistry
import com.polyphemus.core.model.CgmReading
import com.polyphemus.core.model.CgmSourceId
import com.polyphemus.core.model.ReadingFlag
import com.polyphemus.core.model.ReadingProvenance
import com.polyphemus.inference.ArtifactLedger
import com.polyphemus.inference.BG_SERIES_ROW_MARGIN
import com.polyphemus.inference.BgHistoryProvider
import com.polyphemus.inference.BgSeries
import com.polyphemus.inference.CumulativeTelemetry
import com.polyphemus.inference.FitSource
import com.polyphemus.inference.SelectionStore
import com.polyphemus.inference.TelemetryStore
import com.polyphemus.inference.assembleBgSeries
import com.polyphemus.data.PolyphemusRepository
import org.json.JSONObject
import timber.log.Timber
import java.util.TreeMap

private const val GRID_MS = 300_000L

/** Trailing mg/dL/5min; WARMUP/INVALID excluded (§3.1), gaps carried, null below minSteps. */
class RoomBgHistoryProvider(
    private val repository: PolyphemusRepository,
    private val registry: ConnectedCgmRegistry,
) : BgHistoryProvider {

    override suspend fun dosingBgSeries(maxSteps: Int, minSteps: Int): BgSeries? = series(maxSteps, minSteps)

    override suspend fun recentBgSeries(maxSteps: Int, minSteps: Int): BgSeries? = series(maxSteps, minSteps)

    private suspend fun series(maxSteps: Int, minSteps: Int): BgSeries? {
        val srcId = registry.authoritative.value ?: repository.authoritativeSourceId() ?: return null
        return assembleBgSeries(
            repository.recentReadings(srcId, maxSteps + BG_SERIES_ROW_MARGIN),
            srcId.value,
            maxSteps,
            minSteps,
        )
    }

    /** MEASURED only; uncovered slot stays NaN, not carried forward (SPEC/invariants.md §1). */
    override suspend fun fitBgSeries(maxSteps: Int, minSteps: Int): BgSeries? {
        val srcId = registry.authoritative.value ?: repository.authoritativeSourceId() ?: return null
        return measuredSeries(repository.recentReadings(srcId, maxSteps + BG_SERIES_ROW_MARGIN), srcId, maxSteps, minSteps)
    }

    override suspend fun otherActiveSourceIds(): List<String> {
        val authoritative = registry.authoritative.value ?: repository.authoritativeSourceId()
        return repository.activeSourceIds().filter { it != authoritative }.map { it.value }
    }

    override suspend fun sourceBgSeries(sourceId: String, maxSteps: Int, minSteps: Int): BgSeries? {
        val id = CgmSourceId(sourceId)
        val readings = repository.recentReadings(id, maxSteps + BG_SERIES_ROW_MARGIN)
        return assembleBgSeries(readings, sourceId, maxSteps, minSteps)
    }

    override suspend fun sourceMeasuredStepsInWindow(sourceId: String, windowSteps: Int): Int =
        measuredStepsOf(CgmSourceId(sourceId), windowSteps)

    override suspend fun fitSources(maxSteps: Int, minSteps: Int): List<FitSource> {
        val authoritative = registry.authoritative.value ?: repository.authoritativeSourceId()
        val ids = listOfNotNull(authoritative) + repository.allSourceIds().filter { it != authoritative }
        val out = ArrayList<FitSource>(ids.size)
        for (id in ids) {
            val readings = repository.recentReadings(id, maxSteps + BG_SERIES_ROW_MARGIN)
            val dense = assembleBgSeries(readings, id.value, maxSteps, minSteps) ?: continue
            val measured = measuredSeries(readings, id, maxSteps, minSteps) ?: continue
            out.add(FitSource(dense, measured))
        }
        return out
    }

    private fun measuredSeries(newestFirst: List<CgmReading>, srcId: CgmSourceId, maxSteps: Int, minSteps: Int): BgSeries? {
        val readings = newestFirst.filter {
            it.bgMgdl != null &&
                it.flag == ReadingFlag.NORMAL &&
                it.provenance == ReadingProvenance.MEASURED
        }
        if (readings.size < minSteps) return null

        val byTs = TreeMap<Long, Double>()
        for (r in readings) byTs[r.tsMs] = r.bgMgdl!!.toDouble()
        val anchor = byTs.lastKey()
        val nSteps = ((anchor - byTs.firstKey()) / GRID_MS + 1L).toInt().coerceAtMost(maxSteps)
        if (nSteps < minSteps) return null

        val start = anchor - (nSteps - 1L) * GRID_MS
        val out = DoubleArray(nSteps) { Double.NaN }
        for (i in 0 until nSteps) byTs[start + i * GRID_MS]?.let { out[i] = it }
        return BgSeries(out, anchorTsMs = anchor, gridStartMs = start, sourceId = srcId.value)
    }

    /** WARMUP-gate numerator: distinct slots holding real sensor signal. */
    override suspend fun measuredStepsInWindow(windowSteps: Int): Int {
        val srcId = registry.authoritative.value ?: repository.authoritativeSourceId() ?: return 0
        return measuredStepsOf(srcId, windowSteps)
    }

    private suspend fun measuredStepsOf(srcId: CgmSourceId, windowSteps: Int): Int {
        if (windowSteps <= 0) return 0
        val readings = repository.recentReadings(srcId, windowSteps + BG_SERIES_ROW_MARGIN)
            .filter {
                it.bgMgdl != null &&
                    it.flag == ReadingFlag.NORMAL &&
                    it.provenance == ReadingProvenance.MEASURED
            }
        if (readings.isEmpty()) return 0
        val anchor = readings.maxOf { it.tsMs }
        val windowStart = anchor - (windowSteps - 1L) * GRID_MS
        return readings.asSequence()
            .filter { it.tsMs >= windowStart }
            .map { it.tsMs / GRID_MS }
            .distinct()
            .count()
    }
}

/** JSON blob in kv store, off-schema so :inference needs no Room; corrupt row resets counters. */
class KvTelemetryStore(private val repository: PolyphemusRepository) : TelemetryStore {

    override suspend fun load(): Map<String, CumulativeTelemetry> {
        val raw = repository.getKv(KV_KEY) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                obj.keys().forEach { id ->
                    val o = obj.getJSONObject(id)
                    put(id, CumulativeTelemetry(o.optLong("n"), o.optDouble("ms")))
                }
            }
        }.getOrElse {
            Timber.tag("Telemetry").w(it, "unparseable telemetry blob; resetting counters")
            emptyMap()
        }
    }

    override suspend fun save(all: Map<String, CumulativeTelemetry>) {
        val obj = JSONObject()
        for ((id, c) in all) {
            obj.put(id, JSONObject().put("n", c.predictions).put("ms", c.totalInferenceMs))
        }
        repository.putKv(KV_KEY, obj.toString(), System.currentTimeMillis())
    }

    private companion object {
        const val KV_KEY = "inference.telemetry.cumulative"
    }
}

/** One kv row of JSON; an unparseable row reads empty, so every id is a first sight. */
class KvArtifactLedger(private val repository: PolyphemusRepository) : ArtifactLedger {

    override suspend fun load(): Map<String, String> {
        val raw = repository.getKv(KV_KEY) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            obj.keys().asSequence().associateWith { obj.getString(it) }
        }.getOrElse {
            Timber.tag("ArtifactLedger").w(it, "unparseable ledger; every model reads as new")
            emptyMap()
        }
    }

    override suspend fun save(all: Map<String, String>) {
        repository.putKv(KV_KEY, JSONObject(all).toString(), System.currentTimeMillis())
    }

    private companion object {
        const val KV_KEY = "inference.artifact_ledger"
    }
}

/** One kv row, outside the config export's keys. */
class KvSelectionStore(private val repository: PolyphemusRepository) : SelectionStore {

    override suspend fun load(): String? = repository.getKv(KV_KEY)?.ifBlank { null }

    override suspend fun save(id: String) {
        repository.putKv(KV_KEY, id, System.currentTimeMillis())
    }

    private companion object {
        const val KV_KEY = "inference.selected_model"
    }
}
