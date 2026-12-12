package com.polyphemus.data.export

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import com.polyphemus.core.model.ExportFormat
import com.polyphemus.core.model.ExportKind
import com.polyphemus.core.model.ExportRequest
import com.polyphemus.core.model.MeasurementForm
import com.polyphemus.core.model.MeasurementType
import com.polyphemus.core.model.MedicationSchedule
import com.polyphemus.core.model.ReadingFlag
import com.polyphemus.core.model.ReadingProvenance
import com.polyphemus.core.model.localEpochDay
import com.polyphemus.data.db.AppDatabase
import com.polyphemus.data.db.ExerciseFixEntity
import com.polyphemus.data.db.ExerciseSessionEntity
import com.polyphemus.data.db.LoggedDoseEntity
import com.polyphemus.data.db.LoggedExerciseEntity
import com.polyphemus.data.db.LoggedMealEntity
import com.polyphemus.data.db.MeasurementEntity
import com.polyphemus.data.db.MedicationEntity
import com.polyphemus.data.db.MedicationIntakeEntity
import com.polyphemus.data.db.SampleEntity
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.TreeMap

/** Column names carry their unit; values are storage units. Glucose is mg/dL (invariants §3). */
internal object ExportTables {
    val GLUCOSE = listOf("time", "glucose_mg_dl", "provenance", "warmup")
    val MEALS = listOf("time", "carbs_g", "gi", "protein_g", "fat_g", "energy_kcal", "note")
    val INSULIN = listOf("time", "kind", "insulin_u", "note")
    val EXERCISE = listOf(
        "exercise_id", "start", "end", "kind", "active_s", "distance_m", "energy_kcal", "interrupted", "note",
    )
    val ROUTE = listOf("exercise_id", "time", "latitude_deg", "longitude_deg", "accuracy_m", "speed_m_s")
    val LOGGED_EXERCISE = listOf("time", "kind", "duration_min", "carb_equivalent_g", "exercise_id")
    val STEPS = listOf("date", "steps")
    val MEDICATIONS = listOf("medication_id", "name", "dose", "times", "weekdays", "active", "remind", "note", "created")
    val INTAKES = listOf("medication_id", "medication", "time", "scheduled", "status", "note")

    const val ROUTE_TABLE = "exercise_route"
    const val INTAKE_TABLE = "medication_intakes"

    private val NOT_MEASURED = setOf(ReadingProvenance.INTERPOLATED)

    /** Null for an empty or gap-filled slot: only measured readings leave. */
    fun glucose(r: SampleEntity): List<Cell>? {
        val bg = r.bgMgdl ?: return null
        if (r.bgProvenance in NOT_MEASURED) return null
        return listOf(
            Cell.time(r.bgMeasuredAtMs ?: r.ts, r.tzOffsetMin),
            Cell.Whole(bg.toLong()),
            Cell.Str("measured"),
            Cell.Bool(r.bgFlag == ReadingFlag.WARMUP),
        )
    }

    fun meal(r: LoggedMealEntity): List<Cell> = listOf(
        Cell.time(r.tsMs, r.tzOffsetMin),
        Cell.num(r.grams),
        Cell.num(r.gi),
        Cell.num(r.proteinG),
        Cell.num(r.fatG),
        Cell.num(r.kcal),
        Cell.text(r.note),
    )

    fun dose(r: LoggedDoseEntity): List<Cell> = listOf(
        Cell.time(r.tsMs, r.tzOffsetMin),
        Cell.Str(r.kind.name.lowercase(Locale.ROOT)),
        Cell.num(r.units),
        Cell.text(r.note),
    )

    fun exercise(r: ExerciseSessionEntity): List<Cell> = listOf(
        Cell.Str(r.clientId),
        Cell.time(r.startMs, r.tzOffsetMin),
        Cell.time(r.endMs, r.tzOffsetMin),
        Cell.Str(r.kind.lowercase(Locale.ROOT)),
        Cell.Whole(r.activeSec.toLong()),
        Cell.num(r.distanceM),
        Cell.whole(r.kcal?.toLong()),
        Cell.Bool(r.interrupted),
        Cell.text(r.note),
    )

    /** [sourceId]: the replayed bout's `exercise_id`; null for an entry typed by hand. */
    fun loggedExercise(r: LoggedExerciseEntity, sourceId: String?): List<Cell> = listOf(
        Cell.time(r.tsMs, r.tzOffsetMin),
        Cell.Str(r.kind.lowercase(Locale.ROOT)),
        Cell.num(r.durationMin),
        Cell.num(r.grams),
        Cell.str(sourceId),
    )

    /** A float goes through its own decimal string: widening 4.2f prints 4.199999809265137. */
    fun fix(session: ExerciseSessionEntity, f: ExerciseFixEntity): List<Cell> = listOf(
        Cell.Str(session.clientId),
        Cell.time(f.tsMs, session.tzOffsetMin),
        Cell.num(f.lat),
        Cell.num(f.lon),
        Cell.num(f.accuracyM.toString().toDouble()),
        Cell.num(f.speedMps?.toString()?.toDouble()),
    )

    /** `value_<unit>` from the type's canonical unit; a blood pressure names its two values. */
    fun measurementColumns(type: MeasurementType): List<String> {
        val u = type.canonical.key
        val values = when {
            type.form == MeasurementForm.BLOOD_PRESSURE -> listOf("systolic_$u", "diastolic_$u")
            type.usesValue2 -> listOf("value_$u", "value2_$u")
            else -> listOf("value_$u")
        }
        return listOf("time") + values + listOf("source", "note")
    }

    fun measurement(type: MeasurementType, r: MeasurementEntity): List<Cell> = buildList {
        add(Cell.time(r.tsMs, r.tzOffsetMin))
        add(Cell.num(r.value))
        if (type.usesValue2) add(Cell.num(r.value2))
        add(Cell.Str(r.source))
        add(Cell.text(r.note))
    }

    fun medication(m: MedicationEntity, zone: ZoneId): List<Cell> {
        val s = MedicationSchedule.decode(m.timesMin, m.weekdays)
        return listOf(
            Cell.Str(m.clientId),
            Cell.Text(m.name),
            Cell.text(m.dose),
            Cell.Str(s.timesMin.joinToString(";") { "%02d:%02d".format(Locale.ROOT, it / 60, it % 60) }),
            Cell.Str(DayOfWeek.entries.filter(s::on).joinToString(";") { it.name.take(3).lowercase(Locale.ROOT) }),
            Cell.Bool(m.active),
            Cell.Bool(m.remind),
            Cell.text(m.note),
            Cell.time(m.createdAtMs, MeasurementType.tzOffsetMin(m.createdAtMs, zone)),
        )
    }

    fun intake(r: MedicationIntakeEntity, med: MedicationEntity?): List<Cell> = listOf(
        Cell.str(med?.clientId),
        Cell.text(med?.name),
        Cell.time(r.atMs, r.tzOffsetMin),
        Cell.time(r.scheduledMs, r.tzOffsetMin),
        Cell.Str(r.status),
        Cell.text(r.note),
    )

    /** By each row's own local day (invariants §2); a day with no count stays absent. */
    fun addSteps(into: TreeMap<Long, Long>, r: SampleEntity, fromDay: Long, toDay: Long) {
        val steps = r.steps ?: return
        val day = localEpochDay(r.ts, r.tzOffsetMin)
        if (day in fromDay..toDay) into.merge(day, steps.toLong(), Long::plus)
    }
}

/** User-started, local: writes to the stream it is given and nowhere else. */
class DataExporter(
    private val db: AppDatabase,
    private val io: CoroutineDispatcher,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /** Rows written, headers excluded. One read transaction keeps every table consistent. */
    suspend fun export(out: OutputStream, req: ExportRequest): Int = withContext(io) {
        val z = zone()
        val fromMs = LocalDate.ofEpochDay(req.fromDay).atStartOfDay(z).toInstant().toEpochMilli()
        val toMs = LocalDate.ofEpochDay(req.toDay + 1).atStartOfDay(z).toInstant().toEpochMilli() - 1
        val sink = when (req.format) {
            ExportFormat.CSV -> CsvSink(out, req.zipped)
            ExportFormat.JSON -> JsonSink(out, req.fromDay, req.toDay)
        }
        val n = db.useReaderConnection { t ->
            t.deferredTransaction {
                var n = 0
                for (k in req.kinds) n += table(sink, k, req, fromMs, toMs, z)
                n
            }
        }
        sink.finish()
        n
    }

    private suspend fun table(sink: TableSink, k: ExportKind, req: ExportRequest, fromMs: Long, toMs: Long, z: ZoneId): Int {
        val type = k.measurement
        return when {
            type != null -> measurements(sink, type, fromMs, toMs)
            k == ExportKind.GLUCOSE -> glucose(sink, fromMs, toMs)
            k == ExportKind.MEALS -> meals(sink, fromMs, toMs)
            k == ExportKind.INSULIN -> doses(sink, fromMs, toMs)
            k == ExportKind.EXERCISE -> exercise(sink, fromMs, toMs, req.includeRoute)
            k == ExportKind.LOGGED_EXERCISE -> loggedExercise(sink, fromMs, toMs)
            k == ExportKind.STEPS -> steps(sink, fromMs, toMs, req.fromDay, req.toDay)
            k == ExportKind.MEDICATIONS -> medications(sink, fromMs, toMs, z)
            else -> 0
        }
    }

    /** Samples with ts in [fromMs, toMs], oldest first, a page at a time. */
    private suspend inline fun samples(fromMs: Long, toMs: Long, each: (SampleEntity) -> Unit) {
        var cursor = fromMs - 1
        while (true) {
            val page = db.sampleDao().page(cursor, BATCH)
            for (r in page) {
                if (r.ts > toMs) return
                each(r)
            }
            if (page.size < BATCH) return
            cursor = page.last().ts
        }
    }

    private suspend fun glucose(sink: TableSink, fromMs: Long, toMs: Long): Int {
        sink.begin(ExportKind.GLUCOSE.key, ExportTables.GLUCOSE)
        var n = 0
        samples(fromMs, toMs) { r -> ExportTables.glucose(r)?.let { sink.row(it); n++ } }
        sink.end()
        return n
    }

    private suspend fun steps(sink: TableSink, fromMs: Long, toMs: Long, fromDay: Long, toDay: Long): Int {
        val days = TreeMap<Long, Long>()
        // A day of margin each side: rows are then kept by their own local day.
        samples(fromMs - DAY_MS, toMs + DAY_MS) { ExportTables.addSteps(days, it, fromDay, toDay) }
        sink.begin(ExportKind.STEPS.key, ExportTables.STEPS)
        for ((day, steps) in days) sink.row(listOf(Cell.Str(isoDate(day)), Cell.Whole(steps)))
        sink.end()
        return days.size
    }

    private suspend fun meals(sink: TableSink, fromMs: Long, toMs: Long): Int {
        sink.begin(ExportKind.MEALS.key, ExportTables.MEALS)
        var n = 0
        var ts = fromMs - 1
        var id = Long.MAX_VALUE
        page@ while (true) {
            val page = db.loggedMealDao().pageFrom(ts, id, BATCH)
            for (r in page) {
                if (r.tsMs > toMs) break@page
                sink.row(ExportTables.meal(r))
                n++
            }
            if (page.size < BATCH) break
            ts = page.last().tsMs
            id = page.last().id
        }
        sink.end()
        return n
    }

    private suspend fun doses(sink: TableSink, fromMs: Long, toMs: Long): Int {
        sink.begin(ExportKind.INSULIN.key, ExportTables.INSULIN)
        var n = 0
        var ts = fromMs - 1
        var id = Long.MAX_VALUE
        page@ while (true) {
            val page = db.loggedDoseDao().pageFrom(ts, id, BATCH)
            for (r in page) {
                if (r.tsMs > toMs) break@page
                sink.row(ExportTables.dose(r))
                n++
            }
            if (page.size < BATCH) break
            ts = page.last().tsMs
            id = page.last().id
        }
        sink.end()
        return n
    }

    private suspend fun sessions(fromMs: Long, toMs: Long): List<ExerciseSessionEntity> {
        val out = ArrayList<ExerciseSessionEntity>()
        var ts = fromMs - 1
        var id = Long.MAX_VALUE
        while (true) {
            val page = db.exerciseSessionDao().pageFrom(ts, id, BATCH)
            for (r in page) {
                if (r.startMs > toMs) return out
                out += r
            }
            if (page.size < BATCH) return out
            ts = page.last().startMs
            id = page.last().id
        }
    }

    private suspend fun exercise(sink: TableSink, fromMs: Long, toMs: Long, route: Boolean): Int {
        val bouts = sessions(fromMs, toMs)
        sink.begin(ExportKind.EXERCISE.key, ExportTables.EXERCISE)
        for (s in bouts) sink.row(ExportTables.exercise(s))
        sink.end()
        var n = bouts.size
        if (!route) return n
        sink.begin(ExportTables.ROUTE_TABLE, ExportTables.ROUTE)
        for (s in bouts) {
            var ts = Long.MIN_VALUE
            var id = Long.MIN_VALUE
            while (true) {
                val fixes = db.exerciseFixDao().pageFrom(s.id, ts, id, BATCH)
                for (f in fixes) sink.row(ExportTables.fix(s, f))
                n += fixes.size
                if (fixes.size < BATCH) break
                ts = fixes.last().tsMs
                id = fixes.last().id
            }
        }
        sink.end()
        return n
    }

    private suspend fun loggedExercise(sink: TableSink, fromMs: Long, toMs: Long): Int {
        sink.begin(ExportKind.LOGGED_EXERCISE.key, ExportTables.LOGGED_EXERCISE)
        val sources = HashMap<Long, String?>()
        var n = 0
        var ts = fromMs - 1
        var id = Long.MAX_VALUE
        page@ while (true) {
            val page = db.loggedExerciseDao().pageFrom(ts, id, BATCH)
            for (r in page) {
                if (r.tsMs > toMs) break@page
                val source = r.sourceSessionId?.let { s ->
                    sources.getOrPut(s) { db.exerciseSessionDao().byId(s)?.clientId }
                }
                sink.row(ExportTables.loggedExercise(r, source))
                n++
            }
            if (page.size < BATCH) break
            ts = page.last().tsMs
            id = page.last().id
        }
        sink.end()
        return n
    }

    private suspend fun measurements(sink: TableSink, type: MeasurementType, fromMs: Long, toMs: Long): Int {
        sink.begin(type.key, ExportTables.measurementColumns(type))
        var n = 0
        var ts = fromMs - 1
        var id = Long.MAX_VALUE
        page@ while (true) {
            val page = db.measurementDao().pageFrom(ts, id, BATCH)
            for (r in page) {
                if (r.tsMs > toMs) break@page
                if (r.type != type.key) continue
                sink.row(ExportTables.measurement(type, r))
                n++
            }
            if (page.size < BATCH) break
            ts = page.last().tsMs
            id = page.last().id
        }
        sink.end()
        return n
    }

    /** Every medication, as a list; intakes logged inside the range. */
    private suspend fun medications(sink: TableSink, fromMs: Long, toMs: Long, z: ZoneId): Int {
        val meds = db.medicationDao().all()
        sink.begin(ExportKind.MEDICATIONS.key, ExportTables.MEDICATIONS)
        for (m in meds) sink.row(ExportTables.medication(m, z))
        sink.end()
        val byId = meds.associateBy { it.id }
        val intakes = ArrayList<MedicationIntakeEntity>()
        var med = Long.MIN_VALUE
        var id = Long.MIN_VALUE
        while (true) {
            val page = db.medicationIntakeDao().pageFrom(med, id, BATCH)
            page.filterTo(intakes) { it.atMs in fromMs..toMs }
            if (page.size < BATCH) break
            med = page.last().medicationId
            id = page.last().id
        }
        intakes.sortWith(compareBy({ it.atMs }, { it.id }))
        sink.begin(ExportTables.INTAKE_TABLE, ExportTables.INTAKES)
        for (r in intakes) sink.row(ExportTables.intake(r, byId[r.medicationId]))
        sink.end()
        return meds.size + intakes.size
    }

    private companion object {
        const val BATCH = 500
        const val DAY_MS = 86_400_000L
    }
}
