package com.polyphemus.data

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.polyphemus.core.common.DefaultPolyphemusDispatchers
import com.polyphemus.core.model.BackendId
import com.polyphemus.core.model.CgmReading
import com.polyphemus.core.model.ForecastStatus
import com.polyphemus.core.model.ModelPrediction
import com.polyphemus.core.model.CgmSourceDescriptor
import com.polyphemus.core.model.CgmSourceId
import com.polyphemus.core.model.ReadingFlag
import com.polyphemus.core.model.ReadingProvenance
import com.polyphemus.data.db.AppDatabase
import com.polyphemus.data.db.bgTombstoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BgPanelEditTest {

    private lateinit var db: AppDatabase
    private lateinit var repo: PolyphemusRepository

    private val dispatchers = DefaultPolyphemusDispatchers(io = Dispatchers.Default)
    private val src = CgmSourceId("s-1")
    private val step = 300_000L
    private val t0 = 1_700_000_100_000L / step * step
    private val now = t0 + 20 * step

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        )
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        repo = PolyphemusRepository(db, dispatchers)
    }

    @After
    fun tearDown() = db.close()

    private fun descriptor() = CgmSourceDescriptor(
        id = src,
        vendorId = "test",
        sensorModelId = "test:m1",
        advertName = null,
        displayName = "sensor",
        serialSuffix = "1",
        warmupWindowMin = 60,
        passiveOnly = true,
    )

    private fun measured(
        ts: Long,
        mgdl: Int,
        provenance: ReadingProvenance = ReadingProvenance.MEASURED,
        flag: ReadingFlag = ReadingFlag.NORMAL,
    ) = CgmReading(
        sourceId = src,
        tsMs = ts,
        bgMgdl = mgdl,
        trendTenthsPerMin = 3,
        minFromStart = null,
        quality = null,
        provenance = provenance,
        flag = flag,
        tzOffsetMin = 60,
        rxWallMs = ts,
        rssi = null,
    )

    private suspend fun seedThreeReadings() {
        repo.upsertSource(descriptor(), authoritative = true, nowMs = t0)
        repo.upsertReading(measured(t0, 100))
        repo.upsertReading(measured(t0 + step, 110))
        repo.upsertReading(measured(t0 + 2 * step, 120))
    }

    @Test
    fun a_cut_erases_the_range_and_reports_exactly_what_it_took() = runTest {
        seedThreeReadings()

        val taken = repo.cutBgRange(t0, t0 + step, now)

        assertEquals("both slots in the range, and not the third", 2, taken.size)
        assertNull(db.cgmReadingDao().byTs(src.value, t0))
        assertNull(db.cgmReadingDao().byTs(src.value, t0 + step))
        assertNotNull("the slot outside the range is untouched", db.cgmReadingDao().byTs(src.value, t0 + 2 * step))
        assertNull(db.sampleDao().byTs(t0)?.bgMgdl)
    }

    @Test
    fun cutting_an_empty_stretch_takes_nothing() = runTest {
        seedThreeReadings()
        assertTrue(repo.cutBgRange(t0 + 10 * step, t0 + 12 * step, now).isEmpty())
        assertEquals(3, db.cgmReadingDao().allAt(t0).size + db.cgmReadingDao().allAt(t0 + step).size +
            db.cgmReadingDao().allAt(t0 + 2 * step).size)
    }

    /** Provenance and flag come back too: `isRealMeasurement` gates every alarm and dose rail. */
    @Test
    fun an_undo_puts_back_the_row_it_took_rather_than_a_number() = runTest {
        repo.upsertSource(descriptor(), authoritative = true, nowMs = t0)
        repo.upsertReading(measured(t0, 100, ReadingProvenance.MEASURED, ReadingFlag.WARMUP))

        val taken = repo.cutBgRange(t0, t0, now)
        assertEquals(1, taken.size)
        assertNull(db.cgmReadingDao().byTs(src.value, t0))

        repo.restoreBgCut(taken, now + step)

        val back = db.cgmReadingDao().byTs(src.value, t0)
        assertNotNull(back)
        assertEquals(100, back!!.bgMgdl)
        assertEquals(ReadingProvenance.MEASURED, back.provenance)
        assertEquals("the flag came back with it", ReadingFlag.WARMUP, back.flag)
        assertEquals("and so did the offset it was filed under", 60, back.tzOffsetMin)
        assertEquals(3, back.trendTenthsPerMin)
        assertEquals(100.0, db.sampleDao().byTs(t0)?.bgMgdl?.toDouble())
    }

    /** SPEC/invariants.md §1: a re-download or late reading must not re-fill a cut slot. */
    @Test
    fun a_cut_slot_refuses_a_later_reading_until_undone() = runTest {
        seedThreeReadings()
        val taken = repo.cutBgRange(t0, t0, now)
        assertNotNull(db.eventTombstoneDao().byClientId(bgTombstoneId(t0)))

        repo.upsertReading(measured(t0, 180))
        assertNull("the cut slot took a reading", db.cgmReadingDao().byTs(src.value, t0))
        assertNull(db.sampleDao().byTs(t0)?.bgMgdl)

        repo.restoreBgCut(taken, now + step)
        assertNull("the undo left the cut in force", db.eventTombstoneDao().byClientId(bgTombstoneId(t0)))
        repo.upsertReading(measured(t0, 101))
        assertEquals(101, db.cgmReadingDao().byTs(src.value, t0)?.bgMgdl)
    }

    /** Stored forecast records what the model SAID; invalidateForecastDerivedInTx skips it. */
    @Test
    fun a_cut_keeps_the_forecasts_that_were_already_made() = runTest {
        seedThreeReadings()
        val made = t0 + 5 * step
        repo.upsertPredictions(
            listOf(
                ModelPrediction(
                    modelId = "m.pte",
                    cycleTsMs = made,
                    anchorTsMs = made,
                    sourceId = src.value,
                    stepMs = step,
                    medianBg = List(3) { 110.0 + it },
                    bandsMgdl = List(3 * 7) { 100.0 + it },
                    nQuantiles = 7,
                    lastBg = 100.0,
                    status = ForecastStatus.OK,
                    backend = BackendId.EXECUTORCH_XNNPACK_FP32,
                    selected = true,
                    stale = false,
                    latencyMs = 10.0,
                ),
            ),
            nowMs = now,
        )
        assertEquals(1, repo.predictionsForModelInRange("m.pte", src, t0, now).size)

        repo.cutBgRange(t0, t0, now)

        assertEquals(
            "the record of what the model said survives its inputs being corrected",
            1,
            repo.predictionsForModelInRange("m.pte", src, t0, now).size,
        )
    }
}
