package com.polyphemus.data

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.polyphemus.data.db.AppDatabase
import com.polyphemus.data.db.MigrationRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** No destructive fallback: a DDL drift here is a launch crash on the phone. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val dbFile = instrumentation.targetContext.getDatabasePath(TEST_DB)

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation,
        dbFile,
        BundledSQLiteDriver(),
        AppDatabase::class,
    )

    @Before
    fun cleanFile() {
        // Each @Test recreates the DB from scratch; drop any file the previous method left.
        dbFile.delete()
        instrumentation.targetContext.getDatabasePath("$TEST_DB-wal").delete()
        instrumentation.targetContext.getDatabasePath("$TEST_DB-shm").delete()
    }

    @Test
    fun migrate1To2_additiveTablesMatchSchema() {
        helper.createDatabase(1).close()
        helper.runMigrationsAndValidate(2, listOf(MigrationRunner.MIGRATION_1_2))
    }

    @Test
    fun migrate2To3_curveEngineTablesMatchSchema() {
        helper.createDatabase(2).close()
        helper.runMigrationsAndValidate(3, listOf(MigrationRunner.MIGRATION_2_3))
    }

    @Test
    fun migrate3To4_noteTableMatchesSchema() {
        helper.createDatabase(3).close()
        helper.runMigrationsAndValidate(4, listOf(MigrationRunner.MIGRATION_3_4))
    }

    @Test
    fun migrate1To4_fullChain() {
        helper.createDatabase(1).close()
        helper.runMigrationsAndValidate(
            4,
            listOf(
                MigrationRunner.MIGRATION_1_2,
                MigrationRunner.MIGRATION_2_3,
                MigrationRunner.MIGRATION_3_4,
            ),
        )
    }

    @Test
    fun migrate4To5_mealBuilderTablesMatchSchema() {
        helper.createDatabase(4).close()
        helper.runMigrationsAndValidate(5, listOf(MigrationRunner.MIGRATION_4_5))
    }

    @Test
    fun migrate1To5_fullChain() {
        helper.createDatabase(1).close()
        helper.runMigrationsAndValidate(
            5,
            listOf(
                MigrationRunner.MIGRATION_1_2,
                MigrationRunner.MIGRATION_2_3,
                MigrationRunner.MIGRATION_3_4,
                MigrationRunner.MIGRATION_4_5,
            ),
        )
    }

    @Test
    fun migrate5To6_reseedIsSchemaNeutral() {
        // A data-only re-seed: the schema must stay byte-identical to 5.
        helper.createDatabase(5).close()
        helper.runMigrationsAndValidate(6, listOf(MigrationRunner.MIGRATION_5_6))
    }

    @Test
    fun migrate1To6_fullChain() {
        helper.createDatabase(1).close()
        helper.runMigrationsAndValidate(
            6,
            listOf(
                MigrationRunner.MIGRATION_1_2,
                MigrationRunner.MIGRATION_2_3,
                MigrationRunner.MIGRATION_3_4,
                MigrationRunner.MIGRATION_4_5,
                MigrationRunner.MIGRATION_5_6,
            ),
        )
    }

    @Test
    fun migrate6To7_clientIdColumnsAndUniqueIndexMatchSchema() {
        // clientId back-fills a UUID before the index; old carb/bolus/basal cols stay dead.
        helper.createDatabase(6).close()
        helper.runMigrationsAndValidate(7, listOf(MigrationRunner.MIGRATION_6_7))
    }

    @Test
    fun migrate1To7_fullChain() {
        helper.createDatabase(1).close()
        helper.runMigrationsAndValidate(
            7,
            listOf(
                MigrationRunner.MIGRATION_1_2,
                MigrationRunner.MIGRATION_2_3,
                MigrationRunner.MIGRATION_3_4,
                MigrationRunner.MIGRATION_4_5,
                MigrationRunner.MIGRATION_5_6,
                MigrationRunner.MIGRATION_6_7,
            ),
        )
    }

    @Test
    fun migrate7To8_paintStrokeTableMatchesSchema() {
        helper.createDatabase(7).close()
        helper.runMigrationsAndValidate(8, listOf(MigrationRunner.MIGRATION_7_8))
    }

    @Test
    fun migrate8To9_noteTableIsGoneAndQueuedNoteRowsArePurged() {
        // Outbox purge is load-bearing: `OutboxKind.valueOf("NOTE")` throws on every later drain.
        helper.createDatabase(8).use { db ->
            db.execSQL("INSERT INTO `note` (`tsMs`,`tzOffsetMin`,`text`,`updatedAt`) VALUES (1,0,'x',1)")
            db.execSQL(
                "INSERT INTO `outbox` (`kind`,`dedupKey`,`payload`,`createdAtMs`,`attempts`,`nextAttemptMs`,`state`) " +
                    "VALUES ('NOTE','note:1:2',X'00',1,0,0,'PENDING')",
            )
            db.execSQL(
                "INSERT INTO `outbox` (`kind`,`dedupKey`,`payload`,`createdAtMs`,`attempts`,`nextAttemptMs`,`state`) " +
                    "VALUES ('ALERT','alert:1:low',X'00',1,0,0,'PENDING')",
            )
        }

        val db = helper.runMigrationsAndValidate(9, listOf(MigrationRunner.MIGRATION_8_9))

        assertEquals(0, countTables(db, "note"))
        assertEquals(0, countRows(db, "SELECT COUNT(*) FROM `outbox` WHERE `kind` = 'NOTE'"))
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `outbox`"))
        db.close()
    }

    @Test
    fun migrate9To10_conformalDeltaTableMatchesSchema() {
        helper.createDatabase(9).close()
        helper.runMigrationsAndValidate(10, listOf(MigrationRunner.MIGRATION_9_10))
    }

    @Test
    fun migrate10To11_everyStoredSourceIsClassifiedAndNoReadingMoves() {
        // The backfill decides whether a year of history stays reachable after a sensor change.
        helper.createDatabase(10).use { db ->
            fun source(id: String, added: Long, active: Int) = db.execSQL(
                "INSERT INTO `cgm_source` " +
                    "(`sourceId`,`vendorId`,`displayName`,`serialSuffix`,`active`,`warmupWindowMin`," +
                    "`addedAtMs`,`lastSeenMs`) VALUES ('$id','aidexx','n','s',$active,60,$added,$added)",
            )
            fun reading(id: String, ts: Long) = db.execSQL(
                "INSERT INTO `cgm_reading` " +
                    "(`sourceId`,`tsMs`,`bgMgdl`,`trendTenthsPerMin`,`minFromStart`,`quality`," +
                    "`provenance`,`flag`,`tzOffsetMin`,`rxWallMs`,`rssi`) " +
                    "VALUES ('$id',$ts,120,NULL,120,NULL,'MEASURED','NORMAL',0,$ts,NULL)",
            )
            source("aidexx:EXPIRED", 1_000, 0)
            source("aidexx:FRESH", 2_000, 1)
            source("aidexx:DEBUG", 3_000, 0)
            reading("aidexx:EXPIRED", 300_000L)
            reading("aidexx:FRESH", 600_000L)
            reading("aidexx:DEBUG", 900_000L)
        }

        val db = helper.runMigrationsAndValidate(11, listOf(MigrationRunner.MIGRATION_10_11))

        assertEquals(
            2,
            countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `sensorModelId` = 'aidexx:x'"),
        )
        // The debug source keeps its own class, so injected readings never graft onto real history.
        assertEquals(
            1,
            countRows(
                db,
                "SELECT COUNT(*) FROM `cgm_source` " +
                    "WHERE `sensorModelId` = 'aidexx:debug' AND `sourceId` = 'aidexx:DEBUG'",
            ),
        )
        // '' would be a class of its own and would strand a sensor.
        assertEquals(0, countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `sensorModelId` = ''"))
        assertEquals(3, countRows(db, "SELECT COUNT(*) FROM `cgm_source`"))
        assertEquals(3, countRows(db, "SELECT COUNT(*) FROM `cgm_reading`"))
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `active` = 1"))
        db.close()
    }

    @Test
    fun migrate11To12_advertNameIsAddedAndLeftNull() {
        // Not backfilled: name was discarded at match time; existing sensor's is genuinely unknown.
        helper.createDatabase(11).use { db ->
            db.execSQL(
                "INSERT INTO `cgm_source` " +
                    "(`sourceId`,`vendorId`,`sensorModelId`,`displayName`,`serialSuffix`,`active`," +
                    "`warmupWindowMin`,`addedAtMs`,`lastSeenMs`) " +
                    "VALUES ('aidexx:OLD','aidexx','aidexx:x','n','s',1,60,1,1)",
            )
        }

        val db = helper.runMigrationsAndValidate(12, listOf(MigrationRunner.MIGRATION_11_12))

        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `advertName` IS NULL"))
        assertEquals(
            1,
            countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `sensorModelId` = 'aidexx:x'"),
        )
        db.close()
    }

    @Test
    fun migrate12To13_hiddenIsAddedAndEveryExistingSourceStaysListed() {
        // Defaulted to 0: removal is a decision the user has not made for any existing sensor.
        helper.createDatabase(12).use { db ->
            db.execSQL(
                "INSERT INTO `cgm_source` " +
                    "(`sourceId`,`vendorId`,`sensorModelId`,`advertName`,`displayName`,`serialSuffix`," +
                    "`active`,`warmupWindowMin`,`addedAtMs`,`lastSeenMs`) " +
                    "VALUES ('aidexx:OLD','aidexx','aidexx:x',NULL,'n','s',1,60,1,1)",
            )
        }

        val db = helper.runMigrationsAndValidate(13, listOf(MigrationRunner.MIGRATION_12_13))

        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `hidden` = 0"))
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `active` = 1"))
        db.close()
    }

    @Test
    fun migrate13To14_authorityIsRenamedAndActivitySeededFromIt() {
        // `active` renames to `authoritative`; new `active` seeds from it, not every sensor.
        helper.createDatabase(13).use { db ->
            db.execSQL(
                "INSERT INTO `cgm_source` " +
                    "(`sourceId`,`vendorId`,`sensorModelId`,`advertName`,`displayName`,`serialSuffix`," +
                    "`active`,`warmupWindowMin`,`addedAtMs`,`lastSeenMs`,`hidden`) " +
                    "VALUES ('aidexx:BELIEVED','aidexx','aidexx:x',NULL,'n','s',1,60,1,1,0)",
            )
            db.execSQL(
                "INSERT INTO `cgm_source` " +
                    "(`sourceId`,`vendorId`,`sensorModelId`,`advertName`,`displayName`,`serialSuffix`," +
                    "`active`,`warmupWindowMin`,`addedAtMs`,`lastSeenMs`,`hidden`) " +
                    "VALUES ('aidexx:RETIRED','aidexx','aidexx:x',NULL,'n2','s2',0,60,2,2,1)",
            )
        }

        val db = helper.runMigrationsAndValidate(14, listOf(MigrationRunner.MIGRATION_13_14))

        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `authoritative` = 1"))
        assertEquals(
            1,
            countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `authoritative` = 1 AND `sourceId` = 'aidexx:BELIEVED'"),
        )
        // authoritative ⇒ active, and only that row.
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `active` = 1"))
        assertEquals(
            1,
            countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `active` = 1 AND `sourceId` = 'aidexx:BELIEVED'"),
        )
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `hidden` = 1 AND `sourceId` = 'aidexx:RETIRED'"))
        assertEquals(2, countRows(db, "SELECT COUNT(*) FROM `cgm_source`"))
        db.close()
    }

    @Test
    fun migrate14To15_bgSourceIsAddedAndLeftNull() {
        // Nothing is backfilled: a pre-v15 row genuinely has no record of which sensor wrote it.
        helper.createDatabase(14).use { db ->
            db.execSQL(
                "INSERT INTO `sample` (`ts`,`tzOffsetMin`,`bgMgdl`,`bgProvenance`,`bgFlag`," +
                    "`steps`,`mood`,`hr`,`sleep`,`exercise`,`updatedAt`) " +
                    "VALUES (300000,0,120,'MEASURED','NORMAL',NULL,NULL,NULL,NULL,NULL,1)",
            )
        }

        val db = helper.runMigrationsAndValidate(15, listOf(MigrationRunner.MIGRATION_14_15))

        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `sample` WHERE `bgSource` IS NULL"))
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `sample` WHERE `bgMgdl` = 120"))
        db.close()
    }

    @Test
    fun migrate15To16_exerciseTablesMatchSchemaAndNoSampleIsBackfilled() {
        // No backfill: null `sample.exercise` means magnitude never recorded (true pre-feature).
        helper.createDatabase(15).use { db ->
            db.execSQL(
                "INSERT INTO `sample` (`ts`,`tzOffsetMin`,`bgMgdl`,`bgSource`,`bgProvenance`,`bgFlag`," +
                    "`steps`,`mood`,`hr`,`sleep`,`exercise`,`updatedAt`) " +
                    "VALUES (300000,0,120,NULL,'MEASURED','NORMAL',400,NULL,NULL,NULL,NULL,1)",
            )
        }

        val db = helper.runMigrationsAndValidate(16, listOf(MigrationRunner.MIGRATION_15_16))

        assertEquals(1, countTables(db, "exercise_session"))
        assertEquals(1, countTables(db, "exercise_fix"))
        assertEquals(0, countRows(db, "SELECT COUNT(*) FROM `exercise_session`"))
        assertEquals(0, countRows(db, "SELECT COUNT(*) FROM `exercise_fix`"))
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `sample` WHERE `exercise` IS NULL"))
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `sample` WHERE `steps` = 400"))
        db.close()
    }

    @Test
    fun migrate15To16_theBoutClientIdIsUnique() {
        // The unique index is what makes an archive restore a merge rather than a duplication.
        helper.createDatabase(15).close()
        val db = helper.runMigrationsAndValidate(16, listOf(MigrationRunner.MIGRATION_15_16))

        fun insertBout() = db.execSQL(
            "INSERT INTO `exercise_session` " +
                "(`clientId`,`startMs`,`endMs`,`tzOffsetMin`,`kind`,`activeSec`,`distanceM`,`kcal`," +
                "`interrupted`,`note`,`updatedAt`) " +
                "VALUES ('bout-1',1000,2000,0,'WALK',900,1500.0,120,0,NULL,2000)",
        )
        insertBout()
        assertTrue(
            "a second bout under the same clientId was accepted",
            runCatching { insertBout() }.isFailure,
        )
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `exercise_session`"))
        db.close()
    }

    @Test
    fun migrate16To17_exerciseBecomesGramsAndTheSecondsAreDropped() {
        // Column changes MEANING: seconds become carb-grams; no function recovers them, so dropped.
        helper.createDatabase(16).use { db ->
            db.execSQL(
                "INSERT INTO `sample` (`ts`,`tzOffsetMin`,`bgMgdl`,`bgSource`,`bgProvenance`,`bgFlag`," +
                    "`steps`,`mood`,`hr`,`sleep`,`exercise`,`updatedAt`) " +
                    "VALUES (300000,60,120,'src-a','MEASURED','NORMAL',400,3,72,1,300,1700)",
            )
            db.execSQL(
                "INSERT INTO `sample` (`ts`,`tzOffsetMin`,`bgMgdl`,`bgSource`,`bgProvenance`,`bgFlag`," +
                    "`steps`,`mood`,`hr`,`sleep`,`exercise`,`updatedAt`) " +
                    "VALUES (600000,60,NULL,NULL,NULL,NULL,NULL,NULL,NULL,NULL,NULL,1800)",
            )
        }

        val db = helper.runMigrationsAndValidate(17, listOf(MigrationRunner.MIGRATION_16_17))

        assertEquals(2, countRows(db, "SELECT COUNT(*) FROM `sample`"))
        assertEquals(2, countRows(db, "SELECT COUNT(*) FROM `sample` WHERE `exercise` IS NULL"))
        assertEquals(
            1,
            countRows(
                db,
                "SELECT COUNT(*) FROM `sample` WHERE `ts` = 300000 AND `tzOffsetMin` = 60 AND " +
                    "`bgMgdl` = 120 AND `bgSource` = 'src-a' AND `bgProvenance` = 'MEASURED' AND " +
                    "`bgFlag` = 'NORMAL' AND `steps` = 400 AND `mood` = 3 AND `hr` = 72 AND " +
                    "`sleep` = 1 AND `updatedAt` = 1700",
            ),
        )
        // REAL affinity, so a fractional gram survives where the old column would have rounded it.
        db.execSQL(
            "INSERT INTO `sample` (`ts`,`tzOffsetMin`,`exercise`,`updatedAt`) VALUES (900000,60,2.5,1900)",
        )
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `sample` WHERE `exercise` = 2.5"))
        db.close()
    }

    @Test
    fun migrate17To18_rawSampleTableIsAddedEmptyAndNothingElseMoves() {
        // No backfill is possible: `cgm_reading` only ever held the sample that won each slot.
        helper.createDatabase(17).use { db ->
            db.execSQL(
                "INSERT INTO `cgm_reading` (`sourceId`,`tsMs`,`bgMgdl`,`trendTenthsPerMin`," +
                    "`minFromStart`,`quality`,`provenance`,`flag`,`tzOffsetMin`,`rxWallMs`,`rssi`) " +
                    "VALUES ('src-a',300000,120,3,400,1,'MEASURED','NORMAL',60,299000,-70)",
            )
        }

        val db = helper.runMigrationsAndValidate(18, listOf(MigrationRunner.MIGRATION_17_18))

        assertEquals(1, countTables(db, "cgm_sample_raw"))
        assertEquals(0, countRows(db, "SELECT COUNT(*) FROM `cgm_sample_raw`"))
        assertEquals("the grid series was touched", 1, countRows(db, "SELECT COUNT(*) FROM `cgm_reading`"))
        assertEquals(
            1,
            countRows(
                db,
                "SELECT COUNT(*) FROM `cgm_reading` WHERE `tsMs` = 300000 AND `rxWallMs` = 299000 " +
                    "AND `bgMgdl` = 120 AND `provenance` = 'MEASURED'",
            ),
        )
        // Key is (sourceId, rxWallMs): two samples in one slot survive, a repeated instant doesn't.
        db.execSQL(
            "INSERT INTO `cgm_sample_raw` " +
                "(`sourceId`,`rxWallMs`,`bgMgdl`,`trendTenthsPerMin`,`minFromStart`,`quality`," +
                "`flag`,`tzOffsetMin`,`rssi`) VALUES ('src-a',299000,120,3,400,1,'NORMAL',60,-70)",
        )
        db.execSQL(
            "INSERT INTO `cgm_sample_raw` " +
                "(`sourceId`,`rxWallMs`,`bgMgdl`,`trendTenthsPerMin`,`minFromStart`,`quality`," +
                "`flag`,`tzOffsetMin`,`rssi`) VALUES ('src-a',419000,124,3,402,1,'NORMAL',60,-72)",
        )
        assertEquals(2, countRows(db, "SELECT COUNT(*) FROM `cgm_sample_raw`"))
        assertTrue(
            "a second sample was accepted under an instant already held",
            runCatching {
                db.execSQL(
                    "INSERT INTO `cgm_sample_raw` " +
                        "(`sourceId`,`rxWallMs`,`bgMgdl`,`trendTenthsPerMin`,`minFromStart`," +
                        "`quality`,`flag`,`tzOffsetMin`,`rssi`) " +
                        "VALUES ('src-a',299000,999,3,400,1,'NORMAL',60,-70)",
                )
            }.isFailure,
        )
        db.close()
    }

    @Test
    fun migrate18To19_theSecretTableIsAddedAndEverySourceIsNumberedInListOrder() {
        // Ordinal is user's "this physical sensor"; backfill is deterministic, matches list order.
        helper.createDatabase(18).use { db ->
            fun source(id: String, added: Long) = db.execSQL(
                "INSERT INTO `cgm_source` " +
                    "(`sourceId`,`vendorId`,`sensorModelId`,`advertName`,`displayName`,`serialSuffix`," +
                    "`authoritative`,`active`,`warmupWindowMin`,`addedAtMs`,`lastSeenMs`,`hidden`) " +
                    "VALUES ('$id','aidexx','aidexx:x',NULL,'n','s',0,0,60,$added,$added,0)",
            )
            source("aidexx:C", 3_000)
            source("aidexx:A", 1_000)
            // Same instant as A, so only the sourceId tiebreak can separate them.
            source("aidexx:B", 1_000)
        }

        val db = helper.runMigrationsAndValidate(19, listOf(MigrationRunner.MIGRATION_18_19))

        assertEquals(1, countTables(db, "cgm_sensor_secret"))
        assertEquals(0, countRows(db, "SELECT COUNT(*) FROM `cgm_sensor_secret`"))

        // Zero-based, gapless, in list order: A (1000), B (1000, later id), C (3000).
        for ((id, ordinal) in listOf("aidexx:A" to 0, "aidexx:B" to 1, "aidexx:C" to 2)) {
            assertEquals(
                "ordinal of $id",
                1,
                countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `sourceId` = '$id' AND `ordinal` = $ordinal"),
            )
        }
        // `ordinal < 0` is the unassigned sentinel.
        assertEquals(0, countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `ordinal` < 0"))
        assertEquals(3, countRows(db, "SELECT COUNT(DISTINCT `ordinal`) FROM `cgm_source`"))
        assertEquals(3, countRows(db, "SELECT COUNT(*) FROM `cgm_source`"))
        assertEquals(3, countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `warmupWindowMin` = 60"))

        // One row per sensor: two secrets is two answers to "which key does it hold".
        db.execSQL("INSERT INTO `cgm_sensor_secret` (`sourceId`,`blob`,`updatedAtMs`) VALUES ('aidexx:A',X'0102',1)")
        assertTrue(
            "a second secret was accepted for a sensor that already had one",
            runCatching {
                db.execSQL("INSERT INTO `cgm_sensor_secret` (`sourceId`,`blob`,`updatedAtMs`) VALUES ('aidexx:A',X'0304',2)")
            }.isFailure,
        )
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `cgm_sensor_secret`"))
        db.close()
    }

    @Test
    fun migrate18To19_isIdempotentOnADatabaseThatAlreadyHasTheColumn() {
        // Interrupted migration re-applies whole on reopen; ALTER can't survive that, so excluded.
        helper.createDatabase(18).use { db ->
            db.execSQL(
                "INSERT INTO `cgm_source` " +
                    "(`sourceId`,`vendorId`,`sensorModelId`,`advertName`,`displayName`,`serialSuffix`," +
                    "`authoritative`,`active`,`warmupWindowMin`,`addedAtMs`,`lastSeenMs`,`hidden`) " +
                    "VALUES ('aidexx:A','aidexx','aidexx:x',NULL,'n','s',1,1,60,1,1,0)",
            )
        }

        val db = helper.runMigrationsAndValidate(19, listOf(MigrationRunner.MIGRATION_18_19))
        db.execSQL(MigrationRunner.SQL_18_19_CREATE_SECRET)
        db.execSQL(MigrationRunner.SQL_18_19_BACKFILL_ORDINAL)

        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `cgm_source` WHERE `ordinal` = 0"))
        assertEquals(1, countTables(db, "cgm_sensor_secret"))
        db.close()
    }

    @Test
    fun migrate19To20_theAdapterAndInfillTablesAreAdded() {
        helper.createDatabase(19).close()

        val db = helper.runMigrationsAndValidate(20, listOf(MigrationRunner.MIGRATION_19_20))

        assertEquals(1, countTables(db, "lora"))
        assertEquals(1, countTables(db, "bg_infill"))
        assertEquals(0, countRows(db, "SELECT COUNT(*) FROM `lora`"))
        assertEquals(0, countRows(db, "SELECT COUNT(*) FROM `bg_infill`"))
        db.close()
    }

    /** `loggedAtMs` takes `updatedAt` on every existing row: nothing could edit one before v21. */
    @Test
    fun migrate20To21_theMutationStampsBackfillAndTheTombstoneTableIsAdded() {
        val seed = helper.createDatabase(20)
        seed.execSQL(
            "INSERT INTO `logged_dose` (`clientId`,`tsMs`,`kind`,`units`,`durationMin`,`tzOffsetMin`," +
                "`note`,`updatedAt`) VALUES ('d-1',1700000100000,'BOLUS',4.0,360.0,0,NULL,1700000111111)",
        )
        seed.execSQL(
            "INSERT INTO `logged_meal` (`clientId`,`tsMs`,`grams`,`durationMin`,`tzOffsetMin`," +
                "`note`,`updatedAt`) VALUES ('m-1',1700000100000,45.0,180.0,0,NULL,1700000122222)",
        )
        seed.close()

        val db = helper.runMigrationsAndValidate(21, listOf(MigrationRunner.MIGRATION_20_21))

        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `logged_dose`"))
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `logged_meal`"))
        assertEquals(
            "every pre-v21 row's loggedAtMs is its updatedAt",
            0,
            countRows(db, "SELECT COUNT(*) FROM `logged_dose` WHERE `loggedAtMs` != `updatedAt`"),
        )
        assertEquals(
            0,
            countRows(db, "SELECT COUNT(*) FROM `logged_meal` WHERE `loggedAtMs` != `updatedAt`"),
        )
        assertEquals(
            "nothing has been edited yet - a fact about the rows, not an unknown",
            0,
            countRows(db, "SELECT COUNT(*) FROM `logged_dose` WHERE `mutatedAtMs` IS NOT NULL"),
        )
        assertEquals(1, countTables(db, "event_tombstone"))
        assertEquals(0, countRows(db, "SELECT COUNT(*) FROM `event_tombstone`"))
        db.close()
    }

    /** Every pre-v22 row becomes its own one-step span; the runs were never recorded. */
    @Test
    fun migrate21To22_theSpanKeyBackfillsToEachRowsOwnTs() {
        val seed = helper.createDatabase(21)
        seed.execSQL(
            "INSERT INTO `bg_infill` (`ts`,`mgdl`,`lo90`,`hi90`,`modelId`,`createdAtMs`) " +
                "VALUES (1700000100000,120.0,100.0,140.0,'m.pte',1700000100000)",
        )
        seed.close()

        val db = helper.runMigrationsAndValidate(22, listOf(MigrationRunner.MIGRATION_21_22))

        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `bg_infill`"))
        assertEquals(
            0,
            countRows(db, "SELECT COUNT(*) FROM `bg_infill` WHERE `spanStartMs` != `ts`"),
        )
        assertEquals(
            "nothing has been promoted yet",
            0,
            countRows(db, "SELECT COUNT(*) FROM `bg_infill` WHERE `promotedAtMs` IS NOT NULL"),
        )
        db.close()
    }

    /** `ABSENT` refuses attach, so an adapter nobody measured is blocked, not assumed fine. */
    @Test
    fun migrate22To23_anUnmeasuredAdapterBackfillsToAbsent() {
        val seed = helper.createDatabase(22)
        seed.execSQL(
            "INSERT INTO `lora` (`modelId`,`name`,`blob`,`rank`,`alpha`,`targets`,`nParams`," +
                "`nTrain`,`nHoldout`,`epochs`,`holdoutBefore`,`holdoutAfter`,`improved`," +
                "`attached`,`createdAtMs`,`updatedAtMs`) VALUES ('m.pte','a',X'00',4,8.0,15,100," +
                "40,10,20,0.5,0.4,1,0,1700000000000,1700000000000)",
        )
        seed.close()

        val db = helper.runMigrationsAndValidate(23, listOf(MigrationRunner.MIGRATION_22_23))

        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `lora`"))
        assertEquals(
            "an adapter nobody measured is ABSENT, which refuses attach",
            1,
            countRows(db, "SELECT COUNT(*) FROM `lora` WHERE `guardVerdict` = 'ABSENT'"),
        )
        assertEquals(
            "and it carries no override",
            0,
            countRows(db, "SELECT COUNT(*) FROM `lora` WHERE `guardOverrideAtMs` IS NOT NULL"),
        )
        db.close()
    }

    /** Pre-v24 fan is EMPTY, never synthesised; interior would look model-emitted. tau=0.5. */
    @Test
    fun migrate23To24_anOldFillHasNoFanAndIsTheMedian() {
        val seed = helper.createDatabase(23)
        seed.execSQL(
            "INSERT INTO `bg_infill` (`ts`,`mgdl`,`lo90`,`hi90`,`modelId`,`createdAtMs`," +
                "`spanStartMs`,`promotedAtMs`) VALUES (1700000000000,120.0,95.0,150.0,'m.pte'," +
                "1700000000000,1700000000000,NULL)",
        )
        seed.close()

        val db = helper.runMigrationsAndValidate(24, listOf(MigrationRunner.MIGRATION_23_24))

        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `bg_infill`"))
        assertEquals(
            "a fill drawn before the fan was kept has no fan",
            1,
            countRows(db, "SELECT COUNT(*) FROM `bg_infill` WHERE LENGTH(`bandsMgdl`) = 0 AND LENGTH(`bandsRisk`) = 0"),
        )
        assertEquals(
            "and its line is the median, which is what it was",
            1,
            countRows(db, "SELECT COUNT(*) FROM `bg_infill` WHERE `tau` = 0.5"),
        )
        assertEquals(
            "the outer band it did carry survives untouched",
            1,
            countRows(db, "SELECT COUNT(*) FROM `bg_infill` WHERE `lo90` = 95.0 AND `hi90` = 150.0"),
        )
        db.close()
    }

    @Test
    fun migrate24To25_forecastsWithNoSensorAreDiscarded() {
        val seed = helper.createDatabase(24)
        seed.execSQL(
            "INSERT INTO `prediction` (`madeAtMs`,`modelId`,`horizonSteps`,`nQuantiles`,`stepMs`," +
                "`anchorTsMs`,`lastBg`,`lineBlob`,`fanBlob`,`todBlob`,`todConf`,`status`,`backend`," +
                "`precision`,`selected`,`stale`,`latencyMs`,`createdAtMs`) VALUES " +
                "(1700000000000,'m',24,7,300000,1700000000000,120.0,x'',x'',NULL,NULL,'OK'," +
                "'EXECUTORCH_XNNPACK_FP32','FP32',1,0,1.0,1700000000000)",
        )
        seed.close()

        val db = helper.runMigrationsAndValidate(25, listOf(MigrationRunner.MIGRATION_24_25))

        assertEquals(
            "a forecast that does not record its sensor cannot be attributed, so it is deleted",
            0,
            countRows(db, "SELECT COUNT(*) FROM `prediction`"),
        )
        db.execSQL(
            "INSERT INTO `prediction` (`madeAtMs`,`modelId`,`horizonSteps`,`nQuantiles`,`stepMs`," +
                "`anchorTsMs`,`sourceId`,`lastBg`,`lineBlob`,`fanBlob`,`todBlob`,`todConf`,`status`," +
                "`backend`,`precision`,`selected`,`stale`,`latencyMs`,`createdAtMs`) VALUES " +
                "(1700000300000,'m',24,7,300000,1700000300000,'vendorb:1',120.0,x'',x'',NULL,NULL,'OK'," +
                "'EXECUTORCH_XNNPACK_FP32','FP32',1,0,1.0,1700000300000)",
        )
        assertEquals(
            1,
            countRows(db, "SELECT COUNT(*) FROM `prediction` WHERE `sourceId` = 'vendorb:1'"),
        )
        db.close()
    }

    @Test
    fun migrate25To26_aCorrectionSurvivesAndGainsItsSensor() {
        val seed = helper.createDatabase(25)
        seed.execSQL(
            "INSERT INTO `conformal_delta` (`modelId`,`steps`,`nQuantiles`,`deltaBlob`,`nCal`,`nEval`," +
                "`maxAbsDeltaMgdl`,`cov90Raw`,`cov90Cal`,`meanWidth90Raw`,`meanWidth90Cal`," +
                "`windowDays`,`fittedAtMs`) VALUES ('m',24,7,x'',400,120,18.0,0.81,0.9,60.0,72.0,14,5)",
        )
        seed.close()

        val db = helper.runMigrationsAndValidate(26, listOf(MigrationRunner.MIGRATION_25_26))

        assertEquals(
            "the row is kept - the drill-down still has to say what the last fit bought",
            1,
            countRows(db, "SELECT COUNT(*) FROM `conformal_delta`"),
        )
        assertEquals(
            "with no sensor, which the apply reads as UNKNOWN and refuses to draw",
            1,
            countRows(db, "SELECT COUNT(*) FROM `conformal_delta` WHERE `sourceId` IS NULL"),
        )
        db.close()
    }

    @Test
    fun migrate26To27_theReplayTableArrivesEmptyAndTheRecordedBoutsAreLeftAlone() {
        val seed = helper.createDatabase(26)
        seed.execSQL(
            "INSERT INTO `exercise_session` (`clientId`,`startMs`,`endMs`,`tzOffsetMin`,`kind`," +
                "`activeSec`,`distanceM`,`kcal`,`interrupted`,`note`,`updatedAt`) " +
                "VALUES ('c1',1000,4000,0,'WALK',2700,NULL,NULL,0,NULL,4000)",
        )
        seed.close()

        val db = helper.runMigrationsAndValidate(27, listOf(MigrationRunner.MIGRATION_26_27))

        assertEquals(1, countTables(db, "logged_exercise"))
        assertEquals(
            "a recorded bout is not back-filled as a replay: its grams are already in `sample`",
            0,
            countRows(db, "SELECT COUNT(*) FROM `logged_exercise`"),
        )
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `exercise_session`"))
        db.close()
    }

    @Test
    fun migrate27To28_theColumnGoesAndTheForecastRowsStay() {
        val seed = helper.createDatabase(27)
        seed.execSQL(
            "INSERT INTO `prediction` (`madeAtMs`,`modelId`,`horizonSteps`,`nQuantiles`,`stepMs`," +
                "`anchorTsMs`,`lastBg`,`lineBlob`,`fanBlob`,`todBlob`,`todConf`,`status`," +
                "`backend`,`precision`,`selected`,`stale`,`latencyMs`,`createdAtMs`,`sourceId`) " +
                "VALUES (300000,'m',1,1,300000,300000,120.0,X'00',X'00',NULL,NULL,'OK'," +
                "'NATIVE_RIDGE_FP64','FP64',1,0,9.0,300000,'src')",
        )
        seed.close()

        val db = helper.runMigrationsAndValidate(28, listOf(MigrationRunner.MIGRATION_27_28))

        assertEquals(
            "a row written by a removed backend survives; only its precision column goes",
            1,
            countRows(db, "SELECT COUNT(*) FROM `prediction`"),
        )
        db.close()
    }

    @Test
    fun migrate28To29_dropsRetiredSyncStateAndKeepsBridgeQueue() {
        val seed = helper.createDatabase(28)
        seed.execSQL(
            "INSERT INTO `outbox` (`kind`,`dedupKey`,`payload`,`createdAtMs`,`attempts`,`nextAttemptMs`,`state`) " +
                "VALUES ('MEAL','meal:a',X'00',1,0,0,'PENDING'), ('NIGHTSCOUT','ns:treat:a',X'00',1,0,0,'PENDING')",
        )
        seed.execSQL(
            "INSERT INTO `server_profile` (`id`,`label`,`baseUrl`,`active`,`createdAtMs`,`updatedAtMs`) " +
                "VALUES ('default','srv','http://x',1,0,0)",
        )
        seed.execSQL(
            "INSERT INTO `event_tombstone` (`clientId`,`kind`,`tsMs`,`tzOffsetMin`,`updatedAt`," +
                "`createdAtMs`,`pushEnqueuedAtMs`,`actingUntilMs`) VALUES ('gone','dose',300000,0,2,2,NULL,600000)",
        )
        seed.execSQL(
            "INSERT INTO `kv` (`key`,`value`,`updatedAt`) VALUES ('sync.mirrored_epoch','e',0), " +
                "('sync.push_hold_min','15',0)",
        )
        seed.close()

        val db = helper.runMigrationsAndValidate(29, listOf(MigrationRunner.MIGRATION_28_29))

        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `outbox` WHERE `kind` = 'NIGHTSCOUT'"))
        assertEquals("every other kind is purged", 1, countRows(db, "SELECT COUNT(*) FROM `outbox`"))
        assertEquals(0, countTables(db, "server_profile"))
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `event_tombstone` WHERE `actingUntilMs` = 600000"))
        assertEquals("the hold setting survives", 1, countRows(db, "SELECT COUNT(*) FROM `kv`"))
        db.close()
    }

    @Test
    fun migrate29To30_addsUnsnappedInstantsLeftNullOnOldRows() {
        val seed = helper.createDatabase(29)
        seed.execSQL(
            "INSERT INTO `cgm_reading` (`sourceId`,`tsMs`,`bgMgdl`,`trendTenthsPerMin`,`minFromStart`," +
                "`quality`,`provenance`,`flag`,`tzOffsetMin`,`rxWallMs`,`rssi`) " +
                "VALUES ('src',300000,142,0,10,100,'MEASURED','NORMAL',180,300040,-60)",
        )
        seed.execSQL(
            "INSERT INTO `sample` (`ts`,`tzOffsetMin`,`bgMgdl`,`bgSource`,`bgProvenance`,`bgFlag`," +
                "`steps`,`mood`,`hr`,`sleep`,`exercise`,`updatedAt`) " +
                "VALUES (300000,180,142,'op','MEASURED','NORMAL',NULL,NULL,NULL,NULL,NULL,300040)",
        )
        seed.close()

        val db = helper.runMigrationsAndValidate(30, listOf(MigrationRunner.MIGRATION_29_30))

        assertEquals(
            "a pre-v30 reading has no record of its unsnapped instant",
            1,
            countRows(db, "SELECT COUNT(*) FROM `cgm_reading` WHERE `measuredAtMs` IS NULL"),
        )
        assertEquals(
            "and neither does the sample it projected onto",
            1,
            countRows(db, "SELECT COUNT(*) FROM `sample` WHERE `bgMeasuredAtMs` IS NULL"),
        )
        assertEquals(
            "the reading itself survives untouched",
            1,
            countRows(db, "SELECT COUNT(*) FROM `cgm_reading` WHERE `bgMgdl` = 142 AND `rxWallMs` = 300040"),
        )
        db.close()
    }

    @Test
    fun migrate30To31_labelsFittedAdaptersAndLeavesImportsUnrecorded() {
        val seed = helper.createDatabase(30)
        val cols = "`modelId`,`name`,`blob`,`rank`,`alpha`,`targets`,`nParams`,`nTrain`,`nHoldout`," +
            "`epochs`,`holdoutBefore`,`holdoutAfter`,`improved`,`attached`,`createdAtMs`,`updatedAtMs`"
        seed.execSQL("INSERT INTO `lora` ($cols) VALUES ('m','fit',X'00',4,8.0,12,100,90,30,20,0.12,0.11,1,0,1,2)")
        seed.execSQL("INSERT INTO `lora` ($cols) VALUES ('m','imp',X'01',4,8.0,12,100,0,0,0,0,0,0,0,1,2)")
        seed.close()

        val db = helper.runMigrationsAndValidate(31, listOf(MigrationRunner.MIGRATION_30_31))

        assertEquals(
            "a phone fit is the dose-response objective, its metric the held-out pinball",
            1,
            countRows(
                db,
                "SELECT COUNT(*) FROM `lora` WHERE `name` = 'fit' AND `objective` = 'DOSE_RESPONSE' " +
                    "AND `metricBefore` = 0.12 AND `metricAfter` = 0.11",
            ),
        )
        assertEquals(
            "an import never recorded its objective",
            1,
            countRows(
                db,
                "SELECT COUNT(*) FROM `lora` WHERE `name` = 'imp' AND `objective` IS NULL " +
                    "AND `metricBefore` IS NULL AND `metricAfter` IS NULL",
            ),
        )
        db.close()
    }

    @Test
    fun migrate31To32_keepsEveryAdapterAForecastOne() {
        val seed = helper.createDatabase(31)
        val cols = "`modelId`,`name`,`blob`,`rank`,`alpha`,`targets`,`nParams`,`nTrain`,`nHoldout`," +
            "`epochs`,`holdoutBefore`,`holdoutAfter`,`improved`,`attached`,`createdAtMs`,`updatedAtMs`"
        seed.execSQL("INSERT INTO `lora` ($cols) VALUES ('m','fit',X'00',4,8.0,12,100,90,30,20,0.12,0.11,1,1,1,2)")
        seed.close()

        val db = helper.runMigrationsAndValidate(32, listOf(MigrationRunner.MIGRATION_31_32))

        assertEquals(
            "an adapter attached before v32 ran on the forecast, and still does",
            1,
            countRows(db, "SELECT COUNT(*) FROM `lora` WHERE `kind` = 'FORECAST' AND `attached` = 1"),
        )
        db.close()
    }

    @Test
    fun migrate32To33_twoSensorsShareACycle() {
        val seed = helper.createDatabase(32)
        val cols = "`madeAtMs`,`modelId`,`horizonSteps`,`nQuantiles`,`stepMs`,`anchorTsMs`,`lastBg`," +
            "`lineBlob`,`fanBlob`,`status`,`backend`,`selected`,`stale`,`createdAtMs`,`sourceId`"
        seed.execSQL(
            "INSERT INTO `prediction` ($cols) VALUES " +
                "(300000,'m',1,1,300000,300000,120.0,X'00',X'00','OK','NATIVE_RIDGE_FP64',1,0,300000,'a')",
        )
        seed.close()

        val db = helper.runMigrationsAndValidate(33, listOf(MigrationRunner.MIGRATION_32_33))
        db.execSQL(
            "INSERT INTO `prediction` ($cols) VALUES " +
                "(300000,'m',1,1,300000,300000,140.0,X'00',X'00','OK','NATIVE_RIDGE_FP64',1,0,300000,'b')",
        )

        assertEquals(
            "one model's forecasts of two sensors in one cycle are two rows",
            2,
            countRows(db, "SELECT COUNT(*) FROM `prediction` WHERE `madeAtMs` = 300000 AND `modelId` = 'm'"),
        )
        db.close()
    }

    @Test
    fun migrate38To39_theMeasurementTableArrivesEmpty() {
        helper.createDatabase(38).close()
        val db = helper.runMigrationsAndValidate(39, listOf(MigrationRunner.MIGRATION_38_39))
        assertEquals(1, countTables(db, "measurement"))
        assertEquals(0, countRows(db, "SELECT COUNT(*) FROM `measurement`"))
        db.execSQL(
            "INSERT INTO `measurement` (clientId, type, tsMs, tzOffsetMin, value, source, updatedAtMs) " +
                "VALUES ('c', 'weight', 1, 0, 70.0, 'manual', 1)",
        )
        val dup = runCatching {
            db.execSQL(
                "INSERT INTO `measurement` (clientId, type, tsMs, tzOffsetMin, value, source, updatedAtMs) " +
                    "VALUES ('c', 'weight', 2, 0, 71.0, 'manual', 2)",
            )
        }
        assertTrue("clientId must be unique", dup.isFailure)
        db.close()
    }

    @Test
    fun migrate39To40_theMedicationTablesArriveEmptyAndOneSlotTakesOneAnswer() {
        helper.createDatabase(39).close()
        val db = helper.runMigrationsAndValidate(40, listOf(MigrationRunner.MIGRATION_39_40))
        assertEquals(1, countTables(db, "medication"))
        assertEquals(1, countTables(db, "medication_intake"))
        assertEquals(0, countRows(db, "SELECT COUNT(*) FROM `medication_intake`"))
        val cols = "clientId, medicationId, scheduledMs, atMs, tzOffsetMin, status, updatedAtMs"
        db.execSQL("INSERT INTO `medication_intake` ($cols) VALUES ('a', 1, 100, 100, 0, 'taken', 1)")
        db.execSQL("INSERT INTO `medication_intake` ($cols) VALUES ('b', 1, NULL, 200, 0, 'taken', 1)")
        db.execSQL("INSERT INTO `medication_intake` ($cols) VALUES ('c', 1, NULL, 300, 0, 'taken', 1)")
        val dup = runCatching {
            db.execSQL("INSERT INTO `medication_intake` ($cols) VALUES ('d', 1, 100, 400, 0, 'skipped', 1)")
        }
        assertTrue("a slot holds one answer", dup.isFailure)
        db.close()
    }

    @Test
    fun migrate40To41_aMealKeepsItsCarbsAndGainsNullMacros() {
        helper.createDatabase(40).use { db ->
            db.execSQL(
                "INSERT INTO `logged_meal` (clientId, tsMs, grams, gi, k, theta, durationMin, customCurve, " +
                    "tzOffsetMin, note, updatedAt, loggedAtMs) VALUES ('m', 300000, 45.0, 55.0, NULL, NULL, " +
                    "240.0, NULL, 0, NULL, 1, 1)",
            )
        }
        val db = helper.runMigrationsAndValidate(41, listOf(MigrationRunner.MIGRATION_40_41))
        val c = db.prepare("SELECT grams, gi, proteinG, fatG, kcal FROM `logged_meal` WHERE clientId = 'm'")
        assertTrue(c.step())
        assertEquals(45.0, c.getDouble(0), 0.0)
        assertEquals(55.0, c.getDouble(1), 0.0)
        assertTrue(c.isNull(2) && c.isNull(3) && c.isNull(4))
        c.close()
        db.close()
    }

    @Test
    fun migrate41To42_fillsTheirPromotionsAndSpanAdaptersGo() {
        helper.createDatabase(41).use { db ->
            fun reading(ts: Long, provenance: String) = db.execSQL(
                "INSERT INTO `cgm_reading` (`sourceId`,`tsMs`,`bgMgdl`,`provenance`,`flag`,`tzOffsetMin`," +
                    "`rxWallMs`) VALUES ('s', $ts, 120, '$provenance', 'NORMAL', 0, $ts)",
            )
            reading(300_000L, "MEASURED")
            reading(600_000L, "RECONSTRUCTED")
            reading(900_000L, "INTERPOLATED")
            fun sample(ts: Long, provenance: String) = db.execSQL(
                "INSERT INTO `sample` (`ts`,`tzOffsetMin`,`bgMgdl`,`bgProvenance`,`bgFlag`,`steps`,`updatedAt`) " +
                    "VALUES ($ts, 0, 120, '$provenance', 'NORMAL', 40, 1)",
            )
            sample(300_000L, "MEASURED")
            sample(600_000L, "RECONSTRUCTED")
            fun lora(name: String, kind: String) = db.execSQL(
                "INSERT INTO `lora` (`modelId`,`name`,`blob`,`rank`,`alpha`,`targets`,`nParams`,`nTrain`," +
                    "`nHoldout`,`epochs`,`holdoutBefore`,`holdoutAfter`,`improved`,`attached`,`createdAtMs`," +
                    "`updatedAtMs`,`kind`) VALUES ('m', '$name', x'00', 4, 8.0, 12, 1, 1, 1, 1, 1.0, 1.0, 0, 1, " +
                    "1, 1, '$kind')",
            )
            lora("f", "FORECAST")
            lora("i", "INFILL")
            lora("b", "BACKCAST")
            db.execSQL(
                "INSERT INTO `bg_infill` (`ts`,`mgdl`,`lo90`,`hi90`,`modelId`,`createdAtMs`) " +
                    "VALUES (600000, 120.0, 100.0, 140.0, 'm', 1)",
            )
        }
        val db = helper.runMigrationsAndValidate(42, listOf(MigrationRunner.MIGRATION_41_42))
        assertEquals(0, countTables(db, "bg_infill"))
        assertEquals(
            "only the reconstruction leaves",
            listOf(300_000, 900_000),
            listOf(
                countRows(db, "SELECT MIN(`tsMs`) FROM `cgm_reading`"),
                countRows(db, "SELECT MAX(`tsMs`) FROM `cgm_reading`"),
            ),
        )
        assertEquals(2, countRows(db, "SELECT COUNT(*) FROM `cgm_reading`"))
        assertEquals(
            "the reconstructed sample keeps its row and loses its BG",
            1,
            countRows(
                db,
                "SELECT COUNT(*) FROM `sample` WHERE `ts` = 600000 AND `bgMgdl` IS NULL " +
                    "AND `bgProvenance` IS NULL AND `steps` = 40",
            ),
        )
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `sample` WHERE `bgMgdl` = 120"))
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `lora`"))
        assertEquals(1, countRows(db, "SELECT COUNT(*) FROM `lora` WHERE `kind` = 'FORECAST'"))
        db.close()
    }

    @Test
    fun migrate1To33_fullChain() {
        helper.createDatabase(1).close()
        helper.runMigrationsAndValidate(
            33,
            listOf(
                MigrationRunner.MIGRATION_1_2,
                MigrationRunner.MIGRATION_2_3,
                MigrationRunner.MIGRATION_3_4,
                MigrationRunner.MIGRATION_4_5,
                MigrationRunner.MIGRATION_5_6,
                MigrationRunner.MIGRATION_6_7,
                MigrationRunner.MIGRATION_7_8,
                MigrationRunner.MIGRATION_8_9,
                MigrationRunner.MIGRATION_9_10,
                MigrationRunner.MIGRATION_10_11,
                MigrationRunner.MIGRATION_11_12,
                MigrationRunner.MIGRATION_12_13,
                MigrationRunner.MIGRATION_13_14,
                MigrationRunner.MIGRATION_14_15,
                MigrationRunner.MIGRATION_15_16,
                MigrationRunner.MIGRATION_16_17,
                MigrationRunner.MIGRATION_17_18,
                MigrationRunner.MIGRATION_18_19,
                MigrationRunner.MIGRATION_19_20,
                MigrationRunner.MIGRATION_20_21,
                MigrationRunner.MIGRATION_21_22,
                MigrationRunner.MIGRATION_22_23,
                MigrationRunner.MIGRATION_23_24,
                MigrationRunner.MIGRATION_24_25,
                MigrationRunner.MIGRATION_25_26,
                MigrationRunner.MIGRATION_26_27,
                MigrationRunner.MIGRATION_27_28,
                MigrationRunner.MIGRATION_28_29,
                MigrationRunner.MIGRATION_29_30,
                MigrationRunner.MIGRATION_30_31,
                MigrationRunner.MIGRATION_31_32,
                MigrationRunner.MIGRATION_32_33,
            ),
        )
    }

    private fun countTables(db: SQLiteConnection, name: String): Int =
        countRows(db, "SELECT COUNT(*) FROM `sqlite_master` WHERE `type` = 'table' AND `name` = '$name'")

    private fun countRows(db: SQLiteConnection, sql: String): Int {
        val stmt = db.prepare(sql)
        try {
            stmt.step()
            return stmt.getLong(0).toInt()
        } finally {
            stmt.close()
        }
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
    }
}
