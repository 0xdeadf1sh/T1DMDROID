package com.polyphemus.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.polyphemus.core.common.DefaultPolyphemusDispatchers
import com.polyphemus.core.model.BackendId
import com.polyphemus.core.model.CgmReading
import com.polyphemus.core.model.CgmSourceDescriptor
import com.polyphemus.core.model.CgmSourceId
import com.polyphemus.core.model.ForecastStatus
import com.polyphemus.core.model.ModelPrediction
import com.polyphemus.core.model.ReadingFlag
import com.polyphemus.core.model.ReadingProvenance
import com.polyphemus.data.db.AppDatabase
import com.polyphemus.data.db.SampleEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** A matured window pairs a forecast only with same-sensor truth; cross-sensor = model error. */
@RunWith(AndroidJUnit4::class)
class CrossSensorWindowTest {

    private lateinit var db: AppDatabase
    private lateinit var repo: PolyphemusRepository

    private val dispatchers = DefaultPolyphemusDispatchers(io = Dispatchers.Default)

    private val worn = CgmSourceId("vendora:WORN")     // conditioned the forecasts
    private val truthSrc = CgmSourceId("vendorb:NEW") // authoritative, supplies the truth

    private val step = 300_000L
    private val t0 = 1_800_000_000_000L
    private val horizonSteps = 24
    private val nq = 7

    private fun descriptor(id: CgmSourceId) = CgmSourceDescriptor(
        id = id,
        vendorId = id.value.substringBefore(':'),
        sensorModelId = "${id.value.substringBefore(':')}:m", advertName = null,
        displayName = "sensor ${id.value}",
        serialSuffix = id.value.substringAfter(':'),
        warmupWindowMin = 0,
        passiveOnly = true,
    )

    private fun reading(id: CgmSourceId, ts: Long, bg: Int) = CgmReading(
        sourceId = id,
        tsMs = ts,
        bgMgdl = bg,
        trendTenthsPerMin = 0,
        minFromStart = 120,
        quality = 100,
        provenance = ReadingProvenance.MEASURED,
        flag = ReadingFlag.NORMAL,
        tzOffsetMin = 0,
        rxWallMs = ts,
        rssi = -70,
    )

    private fun prediction(cycleTs: Long, sourceId: String?) = ModelPrediction(
        modelId = MODEL,
        cycleTsMs = cycleTs,
        anchorTsMs = cycleTs,
        sourceId = sourceId,
        stepMs = step,
        medianBg = List(horizonSteps) { 120.0 },
        // Ascending τ, non-collapsed — the shape the maturation walk requires.
        bandsMgdl = List(horizonSteps * nq) { 100.0 + (it % nq) * 5.0 },
        nQuantiles = nq,
        lastBg = 120.0,
        status = ForecastStatus.OK,
        backend = BackendId.EXECUTORCH_XNNPACK_FP32,
        selected = true,
        stale = false,
        latencyMs = 1.0,
    )

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        repo = PolyphemusRepository(db, dispatchers)
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun aWindowIsRefusedUnlessItsForecastCameFromTheSourceSupplyingItsTruth() = runTest {
        repo.upsertSource(descriptor(worn), authoritative = false, nowMs = t0)
        repo.upsertSource(descriptor(truthSrc), authoritative = true, nowMs = t0)

        for (i in 0..(horizonSteps * 4)) repo.upsertReading(reading(truthSrc, t0 + i * step, 120))
        // Present so a plausible-but-wrong truth exists at every instant.
        for (i in 0..(horizonSteps * 4)) repo.upsertReading(reading(worn, t0 + i * step, 148))

        repo.upsertPredictions(
            listOf(
                prediction(t0 + step, truthSrc.value),  // same sensor  → keep
                prediction(t0 + 2 * step, worn.value),  // other sensor → refuse
                prediction(t0 + 3 * step, null),        // pre-v25 row  → refuse
            ),
            nowMs = t0,
        )

        val now = t0 + (horizonSteps * 4) * step
        val set = repo.forecastWindows(MODEL, horizonMaxMin = 120, sinceMs = t0, nowMs = now)

        assertEquals(
            "only the window whose forecast came from the authoritative sensor may mature",
            1, set.windows.size,
        )
        // Truth is the authoritative sensor's 120, never the worn one's 148.
        assertEquals(120.0, set.windows.single().realizedBg.first(), 1e-9)
    }

    @Test
    fun aPooledBacktestScoresEachForecastAgainstItsOwnSensor() = runTest {
        repo.upsertSource(descriptor(worn), authoritative = false, nowMs = t0)
        repo.upsertSource(descriptor(truthSrc), authoritative = true, nowMs = t0)
        for (i in 0..(horizonSteps * 4)) repo.upsertReading(reading(truthSrc, t0 + i * step, 120))
        for (i in 0..(horizonSteps * 4)) repo.upsertReading(reading(worn, t0 + i * step, 148))

        val now = t0 + (horizonSteps * 4) * step
        val set = repo.forecastWindowsOf(
            listOf(prediction(t0 + step, truthSrc.value), prediction(t0 + step, worn.value)),
            setOf(truthSrc, worn),
            horizonMaxMin = 120,
            sinceMs = t0,
            nowMs = now,
        )

        assertEquals(listOf(120.0, 148.0), set.windows.map { it.realizedBg.first() })
        assertEquals(0, set.nForeignSource)
    }

    private companion object {
        const val MODEL = "m"
    }
}
