package com.polyphemus.data.db

import com.polyphemus.core.model.CgmSensorModelId
import com.polyphemus.core.model.CgmSourceId
import com.polyphemus.data.legacySensorModelIdFor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Migration must not read a renameable constant; DDL unchecked till upgrade (launch crash). */
class MigrationConstantsTest {

    /** One exported schema, whichever directory the suite runs from. */
    private fun schemaText(version: Int): String {
        val schema = File("schemas/com.polyphemus.data.db.AppDatabase/$version.json")
            .takeIf { it.exists() }
            ?: File("data/schemas/com.polyphemus.data.db.AppDatabase/$version.json")
        assertTrue("exported schema $version.json is missing: ${schema.absolutePath}", schema.exists())
        return schema.readText()
    }

    private fun createSqlOf(text: String, table: String): String {
        val at = text.indexOf("\"tableName\": \"$table\"")
        assertTrue("entity $table is absent from the exported schema", at > 0)
        val key = "\"createSql\": \""
        val from = text.indexOf(key, at) + key.length
        val to = text.indexOf("\",", from)
        return text.substring(from, to)
            .replace("\\\"", "\"")
            .replace("\${TABLE_NAME}", table)
    }

    @Test
    fun `the v20 migration DDL is exactly what Room generates`() {
        val text = schemaText(20)
        fun createSql(table: String) = createSqlOf(text, table)

        assertEquals(createSql("lora"), MigrationRunner.SQL_19_20_CREATE_LORA)
        assertEquals(createSql("bg_infill"), MigrationRunner.SQL_19_20_CREATE_INFILL)
        // Room stores the index with the table placeholder unresolved, so put it back.
        val index = MigrationRunner.SQL_19_20_CREATE_LORA_INDEX
            .replace("`lora`", "`\${TABLE_NAME}`")
            .replace("\"", "\\\"")
        assertTrue("the lora index DDL is not the one Room expects: $index", text.contains(index))
    }

    /** Kotlin default governs INSERT, not DDL; migration may diverge from fresh install schema. */
    @Test
    fun `every column the additive migrations add is in the exported schema`() {
        val text = schemaText(23)
        val adds = MigrationRunner::class.java.declaredFields
            .filter { it.name.startsWith("SQL_20_21_") || it.name.startsWith("SQL_21_22_") || it.name.startsWith("SQL_22_23_") }
            .mapNotNull { f -> f.also { it.isAccessible = true }.get(MigrationRunner) as? String }
            .filter { it.contains("ADD COLUMN") }
        assertTrue("no ADD COLUMN migrations were found by reflection", adds.size >= 15)

        val re = Regex("ALTER TABLE `(\\w+)` ADD COLUMN (.+)$")
        for (sql in adds) {
            val m = re.find(sql.trim()) ?: error("unparsed additive migration: $sql")
            val (table, column) = m.destructured
            val create = createSqlOf(text, table)
            assertTrue(
                "`$table` in schema 23 lacks the column v21-23 adds - migration: $column | createSql: $create",
                create.contains(column.trim()),
            )
        }
    }

    @Test
    fun `the v31 adapter columns are exactly what Room generates`() {
        val create = createSqlOf(schemaText(31), "lora")
        val re = Regex("ALTER TABLE `lora` ADD COLUMN (.+)$")
        for (sql in listOf(
            MigrationRunner.SQL_30_31_LORA_OBJECTIVE,
            MigrationRunner.SQL_30_31_LORA_METRIC_BEFORE,
            MigrationRunner.SQL_30_31_LORA_METRIC_AFTER,
        )) {
            val column = re.find(sql)?.groupValues?.get(1) ?: error("unparsed: $sql")
            assertTrue("schema 31 lacks $column | createSql: $create", create.contains(column))
        }
    }

    @Test
    fun `the v32 adapter kind column is exactly what Room generates`() {
        val create = createSqlOf(schemaText(32), "lora")
        val column = Regex("ALTER TABLE `lora` ADD COLUMN (.+)$")
            .find(MigrationRunner.SQL_31_32_LORA_KIND)?.groupValues?.get(1)
            ?: error("unparsed: ${MigrationRunner.SQL_31_32_LORA_KIND}")
        assertTrue("schema 32 lacks $column | createSql: $create", create.contains(column))
    }

    @Test
    fun `the v33 prediction key is exactly what Room generates`() {
        val index = MigrationRunner.SQL_32_33_CREATE_PREDICTION_KEY
            .replace("`prediction`", "`\${TABLE_NAME}`")
            .replace("\"", "\\\"")
        assertTrue("the prediction key DDL is not the one Room expects: $index", schemaText(33).contains(index))
    }

    @Test
    fun `the v34 twin DDL is exactly what Room generates`() {
        val text = schemaText(34)
        assertEquals(createSqlOf(text, "twin_scan"), MigrationRunner.SQL_33_34_CREATE_TWIN_SCAN)
        assertEquals(createSqlOf(text, "twin_override"), MigrationRunner.SQL_33_34_CREATE_TWIN_OVERRIDE)
        val index = MigrationRunner.SQL_33_34_INDEX_TWIN_SCAN
            .replace("`twin_scan`", "`\${TABLE_NAME}`")
            .replace("\"", "\\\"")
        assertTrue("the twin_scan index DDL is not the one Room expects: $index", text.contains(index))
    }

    @Test
    fun `the v35 twin face DDL is exactly what Room generates`() {
        assertEquals(createSqlOf(schemaText(35), "twin_face"), MigrationRunner.SQL_34_35_CREATE_TWIN_FACE)
    }

    @Test
    fun `the v38 placement DDL is exactly what Room generates`() {
        assertEquals(
            createSqlOf(schemaText(38), "sensor_placement"),
            MigrationRunner.SQL_37_38_CREATE_SENSOR_PLACEMENT,
        )
    }

    @Test
    fun `the v39 measurement DDL is exactly what Room generates`() {
        val text = schemaText(39)
        assertEquals(createSqlOf(text, "measurement"), MigrationRunner.SQL_38_39_CREATE_MEASUREMENT)
        val index = MigrationRunner.SQL_38_39_INDEX_MEASUREMENT
            .replace("`measurement`", "`\${TABLE_NAME}`")
            .replace("\"", "\\\"")
        assertTrue("the measurement index DDL is not the one Room expects: $index", text.contains(index))
        val unique = MigrationRunner.SQL_38_39_INDEX_MEASUREMENT_CLIENT_ID
            .replace("`measurement`", "`\${TABLE_NAME}`")
            .replace("\"", "\\\"")
        assertTrue("the measurement clientId index DDL is not the one Room expects: $unique", text.contains(unique))
    }

    @Test
    fun `the v40 medication DDL is exactly what Room generates`() {
        val text = schemaText(40)
        assertEquals(createSqlOf(text, "medication"), MigrationRunner.SQL_39_40_CREATE_MEDICATION)
        assertEquals(createSqlOf(text, "medication_intake"), MigrationRunner.SQL_39_40_CREATE_INTAKE)
        for ((table, sql) in listOf(
            "medication" to MigrationRunner.SQL_39_40_INDEX_MEDICATION_CLIENT_ID,
            "medication_intake" to MigrationRunner.SQL_39_40_INDEX_INTAKE_CLIENT_ID,
            "medication_intake" to MigrationRunner.SQL_39_40_INDEX_INTAKE_SLOT,
            "medication_intake" to MigrationRunner.SQL_39_40_INDEX_INTAKE_AT,
        )) {
            val index = sql.replace("`$table`", "`\${TABLE_NAME}`").replace("\"", "\\\"")
            assertTrue("an index DDL is not the one Room expects: $index", text.contains(index))
        }
    }

    @Test
    fun `the schema version, the last migration and the newest exported schema agree`() {
        assertEquals(42, AppDatabase.SCHEMA_VERSION)
        assertEquals(AppDatabase.SCHEMA_VERSION, MigrationRunner.ALL.last().endVersion)
        schemaText(AppDatabase.SCHEMA_VERSION)
    }

    @Test
    fun `v37 drops the face table and nothing Room still declares`() {
        assertEquals("DROP TABLE IF EXISTS `twin_face`", MigrationRunner.SQL_36_37_DROP_TWIN_FACE)
        assertFalse(schemaText(37).contains("\"tableName\": \"twin_face\""))
        assertTrue(schemaText(36).contains("\"tableName\": \"twin_face\""))
    }

    @Test
    fun `the v36 rename maps each old preset label to its ASCII spelling`() {
        val dot = Char(0xB7)
        assertEquals("Faster aspart - Fiasp", MigrationRunner.presetLabel36("Faster aspart $dot Fiasp"))
        assertEquals("Ultra-rapid lispro - Lyumjev", MigrationRunner.presetLabel36("Ultra-rapid lispro $dot Lyumjev"))
        assertEquals("Faster aspart - Fiasp", MigrationRunner.presetLabel36("Faster aspart - Fiasp"))
        assertEquals("My pen $dot left", MigrationRunner.presetLabel36("My pen $dot left"))
        assertEquals(null, MigrationRunner.presetLabel36(null))
    }

    @Test
    fun `the v36 statements touch only label columns and leave ASCII behind`() {
        val sql = MigrationRunner.SQL_35_36_PRESET_LABELS
        assertEquals(MigrationRunner.PRESET_LABELS_36.size * 3, sql.size)
        val targets = Regex("^UPDATE `(\\w+)` SET `(\\w+)` = '[ -~]+' WHERE `\\2` = '[^']+'$")
        sql.forEach { s ->
            val m = targets.matchEntire(s)
            assertTrue("unexpected statement: $s", m != null)
            assertTrue(s, m!!.groupValues[1] to m.groupValues[2] in setOf(
                "logged_dose" to "note", "basal_schedule" to "label", "kv" to "value",
            ))
        }
        assertTrue(MigrationRunner.PRESET_LABELS_36.all { l -> l.all { it.code in 0x20..0x7E } })
    }

    @Test
    fun `the real-sensor backfill writes exactly CgmSensorModelId AIDEX_X`() {
        assertTrue(
            "MIGRATION_10_11 no longer backfills ${CgmSensorModelId.AIDEX_X}: " +
                MigrationRunner.SQL_10_11_BACKFILL_REAL,
            MigrationRunner.SQL_10_11_BACKFILL_REAL.contains("'${CgmSensorModelId.AIDEX_X}'"),
        )
    }

    @Test
    fun `the debug backfill matches both the debug source id and the debug class`() {
        assertTrue(
            "MIGRATION_10_11 no longer recognises ${CgmSourceId.DEBUG.value}: " +
                MigrationRunner.SQL_10_11_BACKFILL_DEBUG,
            MigrationRunner.SQL_10_11_BACKFILL_DEBUG.contains("'${CgmSourceId.DEBUG.value}'"),
        )
        assertTrue(
            "MIGRATION_10_11 no longer backfills ${CgmSensorModelId.AIDEX_DEBUG}: " +
                MigrationRunner.SQL_10_11_BACKFILL_DEBUG,
            MigrationRunner.SQL_10_11_BACKFILL_DEBUG.contains("'${CgmSensorModelId.AIDEX_DEBUG}'"),
        )
    }

    @Test
    fun `the debug class is distinct, so injected readings stay off the real trace`() {
        assertTrue(
            "the debug source would share the real sensor's history",
            CgmSensorModelId.AIDEX_DEBUG != CgmSensorModelId.AIDEX_X,
        )
    }

    /** Different code paths: SQL in the migration, Kotlin in the archive reader. */
    @Test
    fun `the archive fallback agrees with the migration backfill`() {
        assertEquals(CgmSensorModelId.AIDEX_DEBUG, legacySensorModelIdFor(CgmSourceId.DEBUG.value))
        assertEquals(CgmSensorModelId.AIDEX_X, legacySensorModelIdFor("aidexx:00000T1DM0"))

        assertTrue(
            "the migration would classify the debug source differently from a restore",
            MigrationRunner.SQL_10_11_BACKFILL_DEBUG
                .contains("'${legacySensorModelIdFor(CgmSourceId.DEBUG.value)}'"),
        )
        assertTrue(
            "the migration would classify a real sensor differently from a restore",
            MigrationRunner.SQL_10_11_BACKFILL_REAL
                .contains("'${legacySensorModelIdFor("aidexx:00000T1DM0")}'"),
        )
    }

    @Test
    fun `the raw-sample DDL declares exactly the entity's columns`() {
        val declared = BACKTICKED.findAll(MigrationRunner.SQL_17_18_CREATE_TABLE)
            .map { it.groupValues[1] }
            .toSet() - RAW_TABLE
        val fields = CgmRawSampleEntity::class.java.declaredFields
            .filterNot { it.isSynthetic || it.name.startsWith('$') }
            .map { it.name }
            .toSet()
        assertEquals(
            "MIGRATION_17_18's DDL and CgmRawSampleEntity disagree about the columns: " +
                MigrationRunner.SQL_17_18_CREATE_TABLE,
            fields,
            declared,
        )
    }

    @Test
    fun `the raw-sample DDL names the table and index Room will look for`() {
        assertTrue(
            "the migration builds a table Room is not looking for: " +
                MigrationRunner.SQL_17_18_CREATE_TABLE,
            MigrationRunner.SQL_17_18_CREATE_TABLE.contains("`$RAW_TABLE`"),
        )
        assertTrue(
            "Room derives the index name from the entity; the migration must use the same one: " +
                MigrationRunner.SQL_17_18_CREATE_INDEX,
            MigrationRunner.SQL_17_18_CREATE_INDEX.contains("`index_${RAW_TABLE}_rxWallMs`"),
        )
        assertTrue(
            "the index must be built on the column the retention sweep filters by",
            MigrationRunner.SQL_17_18_CREATE_INDEX.contains("ON `$RAW_TABLE` (`rxWallMs`)"),
        )
    }

    @Test
    fun `the raw-sample DDL is idempotent`() {
        assertTrue(MigrationRunner.SQL_17_18_CREATE_TABLE.startsWith("CREATE TABLE IF NOT EXISTS "))
        assertTrue(MigrationRunner.SQL_17_18_CREATE_INDEX.startsWith("CREATE INDEX IF NOT EXISTS "))
    }

    @Test
    fun `the sensor-secret DDL declares exactly the entity's columns`() {
        val declared = BACKTICKED.findAll(MigrationRunner.SQL_18_19_CREATE_SECRET)
            .map { it.groupValues[1] }
            .toSet() - SECRET_TABLE
        val fields = CgmSensorSecretEntity::class.java.declaredFields
            .filterNot { it.isSynthetic || it.name.startsWith('$') }
            .map { it.name }
            .toSet()
        assertEquals(
            "MIGRATION_18_19's DDL and CgmSensorSecretEntity disagree about the columns: " +
                MigrationRunner.SQL_18_19_CREATE_SECRET,
            fields,
            declared,
        )
    }

    @Test
    fun `the sensor-secret DDL names the table Room will look for and is idempotent`() {
        assertTrue(
            "the migration builds a table Room is not looking for: " +
                MigrationRunner.SQL_18_19_CREATE_SECRET,
            MigrationRunner.SQL_18_19_CREATE_SECRET.contains("`$SECRET_TABLE`"),
        )
        assertTrue(MigrationRunner.SQL_18_19_CREATE_SECRET.startsWith("CREATE TABLE IF NOT EXISTS "))
        assertTrue(
            "the secret is keyed per source",
            MigrationRunner.SQL_18_19_CREATE_SECRET.contains("PRIMARY KEY(`sourceId`)"),
        )
    }

    /** Room compares column defaults, so the ALTER must carry the one the entity declares. */
    @Test
    fun `the ordinal column matches what the entity declares, default included`() {
        val alter = MigrationRunner.SQL_18_19_ADD_ORDINAL
        assertTrue("the entity must declare this column: $alter", "ordinal" in ENTITY_FIELDS)
        assertTrue(alter, alter.contains("ALTER TABLE `cgm_source` ADD COLUMN `ordinal`"))
        assertTrue("the type Room generates for an Int: $alter", alter.contains("INTEGER NOT NULL"))
        assertTrue(
            "the default must match @ColumnInfo(defaultValue = \"-1\"): $alter",
            alter.contains("DEFAULT -1"),
        )
        assertTrue(
            "the SQL default and CgmSourceDescriptor.UNASSIGNED_ORDINAL must be the same value: $alter",
            alter.contains("DEFAULT ${com.polyphemus.core.model.CgmSourceDescriptor.UNASSIGNED_ORDINAL}"),
        )
    }

    /**
     * The `sourceId` tiebreak stops two rows sharing a number; `<=` on that branch is what makes the
     * sequence start at zero. Both are easy to write the other way round.
     */
    @Test
    fun `the ordinal backfill numbers every row once, from zero, in list order`() {
        val rows = listOf(
            "v1:B" to 100L,
            "v1:C" to 100L, // a tie, broken on sourceId
            "v2:A" to 50L,  // a second vendor, and the oldest row
            "v1:D" to 300L,
        )
        // The statement's own arithmetic, in Kotlin.
        val numbered = rows.associate { (id, added) ->
            id to rows.count { (id2, added2) -> added2 < added || (added2 == added && id2 <= id) } - 1
        }
        assertEquals(listOf(0, 1, 2, 3), numbered.values.sorted())
        assertEquals(0, numbered["v2:A"])
        assertEquals(1, numbered["v1:B"])
        assertEquals(2, numbered["v1:C"])
        assertEquals(3, numbered["v1:D"])

        val sql = MigrationRunner.SQL_18_19_BACKFILL_ORDINAL
        assertTrue("must number `cgm_source`.`ordinal`: $sql", sql.contains("SET `ordinal` ="))
        assertTrue("the tiebreak keeps two rows from sharing a number: $sql", sql.contains("`sourceId` <="))
        assertTrue("zero-based: $sql", sql.trimEnd().endsWith("- 1"))
    }

    /** Allowlist, not denylist: naming vendors leaks into a file shared with the public branch. */
    @Test
    fun `the v19 statements name only tables and columns`() {
        val statements = listOf(
            MigrationRunner.SQL_18_19_CREATE_SECRET,
            MigrationRunner.SQL_18_19_ADD_ORDINAL,
            MigrationRunner.SQL_18_19_BACKFILL_ORDINAL,
        )
        val allowed = setOf(
            SECRET_TABLE, "sourceId", "blob", "updatedAtMs",
            "cgm_source", "ordinal", "addedAtMs",
        )
        for (sql in statements) {
            val named = BACKTICKED.findAll(sql).map { it.groupValues[1] }.toSet()
            assertTrue("$sql names something that is not a table or column: ${named - allowed}", (named - allowed).isEmpty())
        }
    }

    /** loggedAtMs takes updatedAt; backfill 0 epoch-stamps gaps, firing mandatoryConfirmation. */
    @Test
    fun `the v21 statements add columns and back-fill loggedAtMs from updatedAt`() {
        for (sql in listOf(
            MigrationRunner.SQL_20_21_DOSE_LOGGED_AT,
            MigrationRunner.SQL_20_21_MEAL_LOGGED_AT,
        )) {
            assertTrue("must be additive: $sql", sql.contains("ADD COLUMN"))
            assertTrue("must default so existing rows are legal: $sql", sql.contains("DEFAULT 0"))
        }
        for (sql in listOf(
            MigrationRunner.SQL_20_21_DOSE_LOGGED_AT_BACKFILL,
            MigrationRunner.SQL_20_21_MEAL_LOGGED_AT_BACKFILL,
        )) {
            assertTrue("must back-fill from updatedAt, not from 0: $sql", sql.contains("= `updatedAt`"))
        }
        for (sql in listOf(
            MigrationRunner.SQL_20_21_DOSE_MUTATED_AT,
            MigrationRunner.SQL_20_21_DOSE_MUTATED_ACTING,
            MigrationRunner.SQL_20_21_MEAL_MUTATED_AT,
        )) {
            assertTrue("nullable - no row has been edited: $sql", !sql.contains("NOT NULL"))
        }
        val create = MigrationRunner.SQL_20_21_CREATE_TOMBSTONE
        assertTrue(create, create.contains("`event_tombstone`"))
        assertTrue("clientId is the key a redelivery is matched on", create.contains("PRIMARY KEY(`clientId`)"))
        assertTrue("the ordering stamp must be present", create.contains("`updatedAt` INTEGER NOT NULL"))
        assertTrue("the rail reads this after the dose row is gone", create.contains("`actingUntilMs`"))
    }

    /** ABSENT=unchecked, blocks like failed. PASS default would attach every pre-guard adapter. */
    @Test
    fun `the v23 verdict back-fills to the state that refuses attach`() {
        val sql = MigrationRunner.SQL_22_23_LORA_GUARD_VERDICT
        assertTrue("must be additive: $sql", sql.contains("ADD COLUMN"))
        assertTrue("an unmeasured adapter must default to ABSENT: $sql", sql.contains("DEFAULT 'ABSENT'"))
        assertFalse("never PASS: $sql", sql.contains("PASS"))

        // Nullable: a defaulted zero would read as "overridden at the epoch".
        for (sql in listOf(
            MigrationRunner.SQL_22_23_LORA_GUARD_OVERRIDE,
            MigrationRunner.SQL_22_23_LORA_HISTORY_MUTATED,
        )) {
            assertTrue("must be nullable: $sql", !sql.contains("NOT NULL"))
        }
    }

    @Test
    fun `the v27 replay-table DDL is exactly what Room generates`() {
        val text = schemaText(27)
        assertEquals(createSqlOf(text, REPLAY_TABLE), MigrationRunner.SQL_26_27_LOGGED_EXERCISE)
        // Room stores an index with the table placeholder unresolved, so put it back.
        for (sql in listOf(
            MigrationRunner.SQL_26_27_LOGGED_EXERCISE_TS,
            MigrationRunner.SQL_26_27_LOGGED_EXERCISE_CLIENT_ID,
        )) {
            val index = sql.replace("`$REPLAY_TABLE`", "`\${TABLE_NAME}`").replace("\"", "\\\"")
            assertTrue("an index DDL Room is not looking for: $index", text.contains(index))
        }
    }

    /** Unwind re-derives a replay's curve from the row; shape columns must be NOT NULL. */
    @Test
    fun `the replay DDL declares exactly the entity's columns, curve shape included`() {
        val declared = BACKTICKED.findAll(MigrationRunner.SQL_26_27_LOGGED_EXERCISE)
            .map { it.groupValues[1] }
            .toSet() - REPLAY_TABLE
        val fields = LoggedExerciseEntity::class.java.declaredFields
            .filterNot { it.isSynthetic || it.name.startsWith('$') }
            .map { it.name }
            .toSet()
        assertEquals(fields, declared)
        for (column in listOf("grams", "k", "theta", "curveDurationMin")) {
            assertTrue(
                "`$column` must be NOT NULL or a delete cannot reproduce what the row laid down",
                MigrationRunner.SQL_26_27_LOGGED_EXERCISE.contains("`$column` REAL NOT NULL"),
            )
        }
    }

    private companion object {
        const val RAW_TABLE = "cgm_sample_raw"
        const val SECRET_TABLE = "cgm_sensor_secret"
        const val REPLAY_TABLE = "logged_exercise"
        val BACKTICKED = Regex("`([A-Za-z_][A-Za-z0-9_]*)`")

        val ENTITY_FIELDS: Set<String> = CgmSourceEntity::class.java.declaredFields
            .filterNot { it.isSynthetic || it.name.startsWith('$') }
            .map { it.name }
            .toSet()
    }

    @Test
    fun `v42 drops bg_infill and every table it touches is still declared`() {
        val sql = MigrationRunner.SQL_41_42_DROP_FILLS
        assertEquals("DROP TABLE IF EXISTS `bg_infill`", sql.first())
        val v42 = schemaText(42)
        assertFalse("bg_infill is still declared", v42.contains("\"tableName\": \"bg_infill\""))
        for (table in listOf("cgm_reading", "sample", "lora")) {
            assertTrue("$table is not declared at v42", v42.contains("\"tableName\": \"$table\""))
            assertTrue("no v42 statement touches $table", sql.any { it.contains("`$table`") })
        }
        // Names, not ordinals, are stored: Converters writes enum names.
        assertTrue(sql.any { it.contains("`provenance` = 'RECONSTRUCTED'") })
        assertTrue(sql.any { it.contains("`bgProvenance` = 'RECONSTRUCTED'") })
        assertTrue(sql.any { it.contains("`kind` <> 'FORECAST'") })
    }

    @Test
    fun `the v41 macro columns are nullable REAL in each table's Room DDL`() {
        val sql = MigrationRunner.SQL_40_41_MACROS
        assertEquals(9, sql.size)
        val re = Regex("^ALTER TABLE `(\\w+)` ADD COLUMN `(\\w+)` REAL$")
        for (s in sql) {
            val m = re.matchEntire(s)
            assertTrue("unexpected statement: $s", m != null)
            val (table, col) = m!!.destructured
            val ddl = createSqlOf(schemaText(41), table)
            assertTrue("$table lacks `$col` REAL: $ddl", Regex("`$col` REAL[,)]").containsMatchIn(ddl))
            assertFalse("$table.$col must stay nullable", ddl.contains("`$col` REAL NOT NULL"))
            assertFalse("$table.$col is absent before v41", createSqlOf(schemaText(40), table).contains("`$col`"))
        }
    }
}
