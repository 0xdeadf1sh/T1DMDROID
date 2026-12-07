package com.t1dm.data.export

import com.t1dm.core.model.MeasurementType
import com.t1dm.core.model.ReadingFlag
import com.t1dm.core.model.ReadingProvenance
import com.t1dm.data.db.DoseKind
import com.t1dm.data.db.LoggedDoseEntity
import com.t1dm.data.db.LoggedExerciseEntity
import com.t1dm.data.db.LoggedMealEntity
import com.t1dm.data.db.MeasurementEntity
import com.t1dm.data.db.SampleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.TreeMap
import java.util.zip.ZipInputStream

class ExportSinkTest {

    private fun csv(block: TableSink.() -> Unit): String {
        val out = ByteArrayOutputStream()
        CsvSink(out, zipped = false).apply(block).finish()
        return out.toString(Charsets.UTF_8.name())
    }

    private fun json(block: TableSink.() -> Unit): String {
        val out = ByteArrayOutputStream()
        JsonSink(out, fromDay = 20_000, toDay = 20_001).apply(block).finish()
        return out.toString(Charsets.UTF_8.name())
    }

    private fun sample(ts: Long, bg: Int?, provenance: ReadingProvenance?, tz: Int = 0, steps: Int? = null) = SampleEntity(
        ts = ts, tzOffsetMin = tz, bgMgdl = bg, bgSource = null, bgProvenance = provenance, bgFlag = ReadingFlag.NORMAL,
        steps = steps, mood = null, hr = null, sleep = null, exercise = null, updatedAt = 0L,
    )

    @Test
    fun `fields are quoted only when RFC 4180 needs it`() {
        assertEquals("plain", csvField("plain"))
        assertEquals("\"a,b\"", csvField("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", csvField("say \"hi\""))
        assertEquals("\"two\nlines\"", csvField("two\nlines"))
        assertEquals("\"cr\rhere\"", csvField("cr\rhere"))
    }

    @Test
    fun `a formula lead in free text is defused`() {
        for (lead in listOf("=", "+", "-", "@", "\t", "\r")) {
            assertEquals("'${lead}SUM(A1)", guardFormula("${lead}SUM(A1)"))
        }
        assertEquals("ok =1", guardFormula("ok =1"))
        assertEquals("", guardFormula(""))
        assertEquals("'=1", csvCell(Cell.Text("=1")))
        assertEquals("\"'=HYPERLINK(\"\"x\"\",\"\"y\"\")\"", csvCell(Cell.Text("=HYPERLINK(\"x\",\"y\")")))
        assertEquals("'@cmd", csvCell(Cell.text("@cmd")))
    }

    @Test
    fun `numbers and our own strings are not guarded`() {
        assertEquals("-1.5", csvCell(Cell.Num(-1.5)))
        assertEquals("-3", csvCell(Cell.Whole(-3)))
        assertEquals("-x", csvCell(Cell.Str("-x")))
    }

    @Test
    fun `timestamps carry the row's own offset`() {
        val ms = 1_700_000_000_000L
        assertEquals("2023-11-14T22:13:20+00:00", isoTime(ms, 0))
        assertEquals("2023-11-14T17:13:20-05:00", isoTime(ms, -300))
        assertEquals("2023-11-15T03:43:20+05:30", isoTime(ms, 330))
        assertEquals("2023-11-14T22:13:20+00:00", isoTime(ms, 24 * 60))
    }

    @Test
    fun `numbers print plainly`() {
        assertEquals("0", plainNumber(0.0))
        assertEquals("72.5", plainNumber(72.5))
        assertEquals("0.00001", plainNumber(1e-5))
        assertEquals("120000000", plainNumber(1.2e8))
        assertEquals(Cell.Empty, Cell.num(Double.NaN))
        assertEquals(Cell.Empty, Cell.text(""))
    }

    @Test
    fun `output ignores a comma-decimal locale`() {
        val saved = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val text = csv {
                begin("weight", listOf("time", "value_kg"))
                row(listOf(Cell.time(0L, 60), Cell.Num(72.5)))
                end()
            }
            assertEquals("time,value_kg\r\n1970-01-01T01:00:00+01:00,72.5\r\n", text)
            assertEquals("{\"from\":\"2024-10-04\",\"to\":\"2024-10-05\",\"w\":[{\"v\":0.25}]}\n", json {
                begin("w", listOf("v"))
                row(listOf(Cell.Num(0.25)))
                end()
            })
        } finally {
            Locale.setDefault(saved)
        }
    }

    @Test
    fun `an empty range writes the header alone`() {
        assertEquals("time,glucose_mg_dl,provenance,warmup\r\n", csv {
            begin("glucose", ExportTables.GLUCOSE)
            end()
        })
        assertEquals("{\"from\":\"2024-10-04\",\"to\":\"2024-10-05\",\"glucose\":[],\"steps\":[]}\n", json {
            begin("glucose", ExportTables.GLUCOSE)
            end()
            begin("steps", ExportTables.STEPS)
            end()
        })
    }

    @Test
    fun `json escapes text and writes null for a missing value`() {
        val text = json {
            begin("t", listOf("a", "b", "c"))
            row(listOf(Cell.Text("q\"\\\n\u0001"), Cell.Empty, Cell.Bool(true)))
            end()
        }
        assertEquals("{\"from\":\"2024-10-04\",\"to\":\"2024-10-05\",\"t\":[{\"a\":\"q\\\"\\\\\\n\\u0001\",\"b\":null,\"c\":true}]}\n", text)
    }

    @Test
    fun `several csv tables travel as one zip`() {
        val out = ByteArrayOutputStream()
        CsvSink(out, zipped = true).apply {
            begin("meals", ExportTables.MEALS)
            row(ExportTables.meal(meal))
            end()
            begin("insulin", ExportTables.INSULIN)
            end()
            finish()
        }
        val names = ArrayList<String>()
        val bodies = ArrayList<String>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                names += e.name
                bodies += z.readBytes().toString(Charsets.UTF_8)
            }
        }
        assertEquals(listOf("meals.csv", "insulin.csv"), names)
        assertEquals(
            "time,carbs_g,gi,protein_g,fat_g,energy_kcal,note\r\n1970-01-01T00:10:00+00:00,45,55,30.5,,,'-cake\r\n",
            bodies[0],
        )
        assertEquals("time,kind,insulin_u,note\r\n", bodies[1])
    }

    private val meal = LoggedMealEntity(
        clientId = "c", tsMs = 600_000L, grams = 45.0, gi = 55.0, k = 3.0, theta = 20.0, durationMin = 240.0,
        customCurve = null, tzOffsetMin = 0, note = "-cake", updatedAt = 1L, proteinG = 30.5,
    )

    @Test
    fun `glucose leaves measured readings only, flagged as measured`() {
        assertNull(ExportTables.glucose(sample(0L, null, null)))
        assertNull(ExportTables.glucose(sample(0L, 100, ReadingProvenance.INTERPOLATED)))
        assertNull(ExportTables.glucose(sample(0L, 100, ReadingProvenance.RECONSTRUCTED)))
        assertEquals(
            listOf(Cell.Str("1970-01-01T00:00:00+00:00"), Cell.Whole(100), Cell.Str("measured"), Cell.Bool(false)),
            ExportTables.glucose(sample(0L, 100, ReadingProvenance.MEASURED)),
        )
        // Rows written before provenance existed are measured, as the statistics read them.
        assertEquals(Cell.Whole(90), ExportTables.glucose(sample(0L, 90, null))!![1])
    }

    @Test
    fun `measurement columns name the canonical unit`() {
        assertEquals(listOf("time", "value_kg", "source", "note"), ExportTables.measurementColumns(MeasurementType.WEIGHT))
        assertEquals(
            listOf("time", "systolic_mmHg", "diastolic_mmHg", "source", "note"),
            ExportTables.measurementColumns(MeasurementType.BLOOD_PRESSURE),
        )
        val bp = MeasurementEntity(1, "c", "blood_pressure", 0L, 0, 120.0, 80.0, null, "manual", 0L)
        assertEquals(5, ExportTables.measurement(MeasurementType.BLOOD_PRESSURE, bp).size)
        assertEquals(Cell.Str("bolus"), ExportTables.dose(dose)[1])
    }

    private val dose = LoggedDoseEntity(
        clientId = "d", tsMs = 0L, kind = DoseKind.BOLUS, units = 2.5, durationMin = 240.0, k = 2.0, theta = 30.0,
        kaPerHour = null, kePerHour = null, tzOffsetMin = 0, note = null, updatedAt = 0L,
    )

    private fun logged(source: Long?) = LoggedExerciseEntity(
        clientId = "e", tsMs = 300_000L, tzOffsetMin = 120, kind = "WALK", durationMin = 32.5, grams = 12.25,
        k = 2.0, theta = 15.0, curveDurationMin = 122.5, sourceSessionId = source, updatedAt = 0L,
    )

    @Test
    fun `logged exercise names its units and links a replay to its bout`() {
        val text = csv {
            begin("logged_exercise", ExportTables.LOGGED_EXERCISE)
            row(ExportTables.loggedExercise(logged(null), null))
            row(ExportTables.loggedExercise(logged(7), "bout-7"))
            end()
        }
        assertEquals(
            "time,kind,duration_min,carb_equivalent_g,exercise_id\r\n" +
                "1970-01-01T02:05:00+02:00,walk,32.5,12.25,\r\n" +
                "1970-01-01T02:05:00+02:00,walk,32.5,12.25,bout-7\r\n",
            text,
        )
        assertEquals(
            "{\"from\":\"2024-10-04\",\"to\":\"2024-10-05\",\"logged_exercise\":[{\"time\":\"1970-01-01T02:05:00+02:00\"," +
                "\"kind\":\"walk\",\"duration_min\":32.5,\"carb_equivalent_g\":12.25,\"exercise_id\":null}]}\n",
            json {
                begin("logged_exercise", ExportTables.LOGGED_EXERCISE)
                row(ExportTables.loggedExercise(logged(null), null))
                end()
            },
        )
    }

    @Test
    fun `steps sum on each row's own local day`() {
        val days = TreeMap<Long, Long>()
        val dayMs = 86_400_000L
        // 23:30 UTC on day 1 is 00:30 on day 2 at +60.
        ExportTables.addSteps(days, sample(dayMs + 23 * 3_600_000L + 1_800_000L, null, null, tz = 60, steps = 40), 1, 2)
        ExportTables.addSteps(days, sample(dayMs + 3_600_000L, null, null, steps = 10), 1, 2)
        ExportTables.addSteps(days, sample(dayMs + 7_200_000L, null, null, steps = 5), 1, 2)
        ExportTables.addSteps(days, sample(dayMs + 7_500_000L, null, null, steps = null), 1, 2)
        ExportTables.addSteps(days, sample(5 * dayMs, null, null, steps = 99), 1, 2)
        assertEquals(mapOf(1L to 15L, 2L to 40L), days)
    }
}
