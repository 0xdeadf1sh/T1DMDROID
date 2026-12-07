package com.t1dm.data.backup

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import com.t1dm.core.model.ReadingProvenance
import com.t1dm.data.db.AppDatabase
import com.t1dm.data.db.BasalScheduleEntity
import com.t1dm.data.db.CgmReadingEntity
import com.t1dm.data.db.CgmSourceEntity
import com.t1dm.data.db.ConformalDeltaEntity
import com.t1dm.data.db.LoraEntity
import com.t1dm.data.db.ExerciseFixEntity
import com.t1dm.data.db.ExerciseSessionEntity
import com.t1dm.data.db.LoggedExerciseEntity
import com.t1dm.data.db.FoodEntity
import com.t1dm.data.db.InsulinTypeEntity
import com.t1dm.data.db.EventTombstoneEntity
import com.t1dm.data.db.TOMBSTONE_KIND_BG
import com.t1dm.data.db.TOMBSTONE_KIND_DOSE
import com.t1dm.data.db.bgTombstoneId
import com.t1dm.data.db.LoggedDoseEntity
import com.t1dm.data.db.LoggedMealEntity
import com.t1dm.data.db.MeasurementEntity
import com.t1dm.data.db.TOMBSTONE_KIND_MEASUREMENT
import com.t1dm.data.db.TOMBSTONE_KIND_MEDICATION_INTAKE
import com.t1dm.data.db.TOMBSTONE_KIND_MEDICATION
import com.t1dm.data.db.MedicationEntity
import com.t1dm.data.db.MedicationIntakeEntity
import com.t1dm.data.db.PaintStrokeEntity
import com.t1dm.data.db.SampleEntity
import com.t1dm.data.db.SavedMealEntity
import com.t1dm.data.db.SavedMealItemEntity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

/** Not this format at all; the caller falls back to the older settings-and-drawings reader. */
class NotAnArchiveException(message: String) : IllegalArgumentException(message)

/** duplicates: already-held rows, not a fault. truncated: no `end`; restore still continues. */
class ArchiveResult(
    val configJson: String?,
    val applied: ArchiveCounts,
    val duplicates: Int,
    val skipped: Int,
    val truncated: Boolean,
    val schemaVersion: Int?,
    val createdAtMs: Long?,
)

/** Local row wins; re-import is a no-op. Batches commit alone; interrupted restore resumes. */
class ArchiveReader(private val db: AppDatabase) {

    suspend fun read(input: InputStream): ArchiveResult {
        val stream = maybeGunzip(input)
        val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8), BUF)

        val headerLine = reader.readLine()
            ?: throw NotAnArchiveException("The file is empty.")
        val header = runCatching { Archive.json.parseToJsonElement(headerLine).jsonObject }
            .getOrElse { throw NotAnArchiveException("Not a T1DM archive (the first line is not JSON).") }
        if (header.str("format") != Archive.FORMAT) {
            throw NotAnArchiveException("Not a T1DM archive (wrong format tag).")
        }

        val state = MergeState()
        var truncated = true
        // Truncated gzip throws EOFException on readLine; caught so the read prefix still flushes.
        var line: String? = null
        try {
            line = reader.readLine()
            while (line != null) {
                if (line.isNotEmpty()) {
                    val record = runCatching { Archive.json.parseToJsonElement(line).jsonObject }.getOrNull()
                    if (record == null) {
                        state.skipped++
                    } else if (record.tag() == Archive.T_END) {
                        truncated = false
                    } else {
                        consume(record, state)
                    }
                }
                line = reader.readLine()
            }
        } catch (_: IOException) {
            // Reported through the result, not a log.
        }

        flushStreamed(state)
        applyBounded(state)

        return ArchiveResult(
            configJson = (header["config"] as? JsonObject)
                ?.let { Archive.json.encodeToString(JsonObject.serializer(), it) },
            applied = state.applied,
            duplicates = state.duplicates,
            skipped = state.skipped,
            truncated = truncated,
            schemaVersion = header.int("schema"),
            createdAtMs = header.long("createdAtMs"),
        )
    }

    /** Sniffs the magic rather than the filename, so an uncompressed archive still restores. */
    private fun maybeGunzip(input: InputStream): InputStream {
        val buffered = BufferedInputStream(input, BUF)
        buffered.mark(2)
        val b0 = buffered.read()
        val b1 = buffered.read()
        buffered.reset()
        return if (b0 == Archive.GZIP_MAGIC_0 && b1 == Archive.GZIP_MAGIC_1) {
            GZIPInputStream(buffered, BUF)
        } else {
            buffered
        }
    }

    /** Decode is in runCatching; flush isn't, or catch eats the user's CancellationException. */
    private suspend fun consume(o: JsonObject, s: MergeState) {
        when (o.tag()) {
            Archive.T_READING -> {
                val r = runCatching { Archive.readReading(o) }.getOrNull() ?: return s.skip()
                s.readings.add(r)
                if (s.readings.size >= Archive.BATCH) flushReadings(s)
            }
            Archive.T_SAMPLE -> {
                val r = runCatching { Archive.readSample(o) }.getOrNull() ?: return s.skip()
                s.samples.add(r)
                if (s.samples.size >= Archive.BATCH) flushSamples(s)
            }
            Archive.T_DOSE -> {
                val r = runCatching { Archive.readDose(o) }.getOrNull() ?: return s.skip()
                s.doses.add(r)
                if (s.doses.size >= Archive.BATCH) flushDoses(s)
            }
            Archive.T_MEAL -> {
                val r = runCatching { Archive.readMeal(o) }.getOrNull() ?: return s.skip()
                s.meals.add(r)
                if (s.meals.size >= Archive.BATCH) flushMeals(s)
            }
            // Immediate: predates its event; order unguaranteed, so flushStreamed reapplies it.
            Archive.T_TOMBSTONE -> {
                val r = runCatching { Archive.readTombstone(o) }.getOrNull() ?: return s.skip()
                s.tombstones.add(r)
                // Forward only: moving updatedAt back would let a later restore resurrect a row.
                val ix = deletions(s)
                if ((ix[r.clientId] ?: Long.MIN_VALUE) < r.updatedAt) {
                    tx { db.eventTombstoneDao().upsert(r) }
                    ix[r.clientId] = r.updatedAt
                }
                s.applied = s.applied.copy(tombstones = s.applied.tombstones + 1)
            }
            // Merge-only: a local row at that slot is this install's own.
            Archive.T_INFILL -> {
                val r = runCatching { Archive.readInfill(o) }.getOrNull() ?: return s.skip()
                tx { db.bgInfillDao().insertIgnoreAll(listOf(r)) }
                s.applied = s.applied.copy(infills = s.applied.infills + 1)
            }
            Archive.T_MEASUREMENT -> {
                val r = runCatching { Archive.readMeasurement(o) }.getOrNull() ?: return s.skip()
                s.measurements.add(r)
                if (s.measurements.size >= Archive.BATCH) flushMeasurements(s)
            }
            // Buffered whole: an intake needs its medication's local id, known once both are in.
            Archive.T_MEDICATION -> {
                val r = runCatching { Archive.readMedication(o) }.getOrNull()
                if (r == null) s.skip() else s.medications.add(r)
            }
            Archive.T_MEDICATION_INTAKE -> {
                val r = runCatching { Archive.readMedicationIntake(o) }.getOrNull()
                if (r == null) s.skip() else s.intakes.add(r)
            }
            Archive.T_STROKE -> {
                val r = runCatching { Archive.readStroke(o) }.getOrNull() ?: return s.skip()
                s.strokes.add(r)
                if (s.strokes.size >= Archive.BATCH) flushStrokes(s)
            }
            Archive.T_EXERCISE -> {
                val r = runCatching { Archive.readExercise(o) }.getOrNull() ?: return s.skip()
                s.exerciseSessions.add(r)
                if (s.exerciseSessions.size >= Archive.BATCH) flushExerciseSessions(s)
            }
            // Insert-only, no curve re-lay: the grams are already in the samples this file carries.
            Archive.T_LOGGED_EXERCISE -> {
                val r = runCatching { Archive.readLoggedExercise(o) }.getOrNull() ?: return s.skip()
                s.loggedExercise.add(r)
                if (s.loggedExercise.size >= Archive.BATCH) flushLoggedExercise(s)
            }
            Archive.T_EXERCISE_FIX -> {
                val r = runCatching { Archive.readExerciseFix(o) }.getOrNull() ?: return s.skip()
                s.exerciseFixes.add(r)
                if (s.exerciseFixes.size >= Archive.BATCH) flushExerciseFixes(s)
            }
            // Buffered whole: saved meals/basal schedules merge once the full set is known.
            Archive.T_BASAL -> {
                val r = runCatching { Archive.readBasal(o) }.getOrNull()
                if (r == null) s.skip() else s.basal.add(r)
            }
            Archive.T_FOOD -> {
                val r = runCatching { Archive.readFood(o) }.getOrNull()
                if (r == null) s.skip() else s.foods.add(r)
            }
            Archive.T_INSULIN -> {
                val r = runCatching { Archive.readInsulinType(o) }.getOrNull()
                if (r == null) s.skip() else s.insulinTypes.add(r)
            }
            Archive.T_CONFORMAL -> {
                val r = runCatching { Archive.readConformal(o) }.getOrNull()
                if (r == null) s.skip() else s.conformal.add(r)
            }
            Archive.T_LORA -> {
                val r = runCatching { Archive.readLora(o) }.getOrNull()
                if (r == null) s.skip() else s.loras.add(r)
            }
            // Held raw: the `active` flag is not the file's to decide. Decoded in `applyBounded`.
            Archive.T_SOURCE -> s.sources.add(o)
            Archive.T_PROFILE -> Unit
            Archive.T_SAVED_MEAL -> {
                val r = runCatching { readSavedMeal(o) }.getOrNull()
                if (r == null) s.skip() else s.savedMeals.add(r)
            }
            Archive.T_SAVED_ITEM -> {
                val r = runCatching { readSavedItem(o) }.getOrNull()
                if (r == null) s.skip() else s.savedItems.add(r)
            }
            else -> s.skip() // a record kind this build does not know
        }
    }

    private fun readSavedMeal(o: JsonObject): Pair<Int, SavedMealEntity> {
        val ix = o.int("ix") ?: throw IllegalArgumentException("savedMeal record has no ix")
        return ix to SavedMealEntity(
            name = o.str("nm") ?: throw IllegalArgumentException("savedMeal record has no nm"),
            updatedAt = o.long("ua") ?: throw IllegalArgumentException("savedMeal record has no ua"),
        )
    }

    private fun readSavedItem(o: JsonObject): Pair<Int, SavedMealItemEntity> {
        val mix = o.int("mix") ?: throw IllegalArgumentException("savedItem record has no mix")
        return mix to SavedMealItemEntity(
            // Placeholder; resolved in `applyBounded` once the parent meal has a local id.
            mealId = 0L,
            // Dropped: per-device foodId would misname; nutrition snapshotted at save time.
            foodId = null,
            name = o.str("nm") ?: throw IllegalArgumentException("savedItem record has no nm"),
            grams = o.dbl("g") ?: throw IllegalArgumentException("savedItem record has no g"),
            carbsPer100g = o.dbl("c100") ?: throw IllegalArgumentException("savedItem record has no c100"),
            gi = o.dbl("gi"),
            customCurve = o.blob("cc"),
            proteinPer100g = o.dbl("p100"),
            fatPer100g = o.dbl("f100"),
            kcalPer100g = o.dbl("k100"),
        )
    }

    private suspend fun flushStreamed(s: MergeState) {
        flushReadings(s)
        flushSamples(s)
        flushDoses(s)
        flushMeals(s)
        flushMeasurements(s)
        // File order is not guaranteed, so re-apply the file's own deletions now both are in.
        applyTombstones(s)
        flushStrokes(s)
        flushExerciseFixes(s)
        flushLoggedExercise(s)
    }

    /** Merges on clientId, local row wins; a row deleted here since the file stays gone. */
    private suspend fun flushMeasurements(s: MergeState) {
        if (s.measurements.isEmpty()) return
        val rows = s.measurements.toList()
        s.measurements.clear()
        val held = s.measurementIds ?: db.measurementDao().clientIds().toHashSet().also { s.measurementIds = it }
        val fresh = Archive.freshMeasurements(held, deletions(s), rows)
        val added = if (fresh.isEmpty()) 0 else tx { db.measurementDao().insertIgnoreAll(fresh).count { it != -1L } }
        s.applied = s.applied.copy(measurements = s.applied.measurements + added)
        s.duplicates += rows.size - added
    }

    /** clientId -> stamp. Mark is a MAX, never rewinds. */
    private suspend fun deletions(s: MergeState): HashMap<String, Long> =
        s.deletions ?: HashMap<String, Long>().also { m ->
            for (t in db.eventTombstoneDao().all()) m[t.clientId] = t.updatedAt
            s.deletions = m
        }

    private suspend fun deleted(s: MergeState, clientId: String, updatedAt: Long): Boolean =
        (deletions(s)[clientId] ?: Long.MIN_VALUE) >= updatedAt

    /** Guard is on the live row, not the tombstone table — that already stored this deletion. */
    private suspend fun applyTombstones(s: MergeState) {
        if (s.tombstones.isEmpty()) return
        tx {
            for (t in s.tombstones) {
                if (t.kind == TOMBSTONE_KIND_DOSE) {
                    db.loggedDoseDao().byClientId(t.clientId)
                        ?.takeIf { it.updatedAt <= t.updatedAt }
                        ?.let { db.loggedDoseDao().delete(it.id) }
                } else if (t.kind == TOMBSTONE_KIND_BG) {
                    recut(t)
                } else if (t.kind == TOMBSTONE_KIND_MEASUREMENT) {
                    db.measurementDao().byClientId(t.clientId)
                        ?.takeIf { Archive.retires(it.updatedAtMs, t.updatedAt) }
                        ?.let { db.measurementDao().delete(listOf(it.id)) }
                } else if (t.kind == TOMBSTONE_KIND_MEDICATION_INTAKE) {
                    db.medicationIntakeDao().byClientId(t.clientId)
                        ?.takeIf { Archive.retires(it.updatedAtMs, t.updatedAt) }
                        ?.let { db.medicationIntakeDao().delete(listOf(it.id)) }
                } else if (t.kind == TOMBSTONE_KIND_MEDICATION) {
                    db.medicationDao().byClientId(t.clientId)
                        ?.takeIf { Archive.retires(it.updatedAtMs, t.updatedAt) }
                        ?.let { m ->
                            db.medicationIntakeDao().delete(db.medicationIntakeDao().allFor(m.id).map { it.id })
                            db.medicationDao().delete(m.id)
                        }
                } else {
                    db.loggedMealDao().byClientId(t.clientId)
                        ?.takeIf { it.updatedAt <= t.updatedAt }
                        ?.let { db.loggedMealDao().delete(it.id) }
                }
            }
        }
    }

    /** Live row is the slot's sample: readings carry no stamp of their own. */
    private suspend fun recut(t: EventTombstoneEntity) {
        val sample = db.sampleDao().byTs(t.tsMs)
        if (sample != null && sample.updatedAt > t.updatedAt) return
        for (r in db.cgmReadingDao().allAt(t.tsMs)) {
            if (cutRetires(r.provenance)) db.cgmReadingDao().deleteAt(r.sourceId, r.tsMs)
        }
        if (sample != null && sample.bgMgdl != null && cutRetires(sample.bgProvenance)) {
            db.sampleDao().upsert(sample.withoutBg(t.updatedAt))
        }
    }

    private suspend fun flushReadings(s: MergeState) {
        if (s.readings.isEmpty()) return
        val all = s.readings.toList()
        s.readings.clear()
        val ix = deletions(s)
        val rows = all.filterNot { cutRetires(it.provenance) && bgTombstoneId(it.tsMs) in ix }
        s.skipped += all.size - rows.size
        if (rows.isEmpty()) return
        val added = tx { db.cgmReadingDao().insertIgnoreAll(rows).count { it != -1L } }
        s.applied = s.applied.copy(readings = s.applied.readings + added)
        s.duplicates += rows.size - added
    }

    private suspend fun flushSamples(s: MergeState) {
        if (s.samples.isEmpty()) return
        val ix = deletions(s)
        val rows = s.samples.map { r ->
            val stamp = ix[bgTombstoneId(r.ts)]?.takeIf { r.bgMgdl != null && cutRetires(r.bgProvenance) }
            if (stamp == null) r else r.withoutBg(stamp)
        }
        s.samples.clear()
        val added = tx { db.sampleDao().insertIgnoreAll(rows).count { it != -1L } }
        s.applied = s.applied.copy(samples = s.applied.samples + added)
        s.duplicates += rows.size - added
    }

    private suspend fun flushDoses(s: MergeState) {
        if (s.doses.isEmpty()) return
        val all = s.doses.toList()
        s.doses.clear()
        val rows = all.filterNot { deleted(s, it.clientId, it.updatedAt) }
        s.skipped += all.size - rows.size
        if (rows.isEmpty()) return
        val added = tx { db.loggedDoseDao().insertIgnoreAll(rows).count { it != -1L } }
        s.applied = s.applied.copy(doses = s.applied.doses + added)
        s.duplicates += rows.size - added
    }

    private suspend fun flushMeals(s: MergeState) {
        if (s.meals.isEmpty()) return
        val all = s.meals.toList()
        s.meals.clear()
        val rows = all.filterNot { deleted(s, it.clientId, it.updatedAt) }
        s.skipped += all.size - rows.size
        if (rows.isEmpty()) return
        val added = tx { db.loggedMealDao().insertIgnoreAll(rows).count { it != -1L } }
        s.applied = s.applied.copy(meals = s.applied.meals + added)
        s.duplicates += rows.size - added
    }

    /** No database constraint to merge on, so the authoring instant is the key. */
    private suspend fun flushStrokes(s: MergeState) {
        if (s.strokes.isEmpty()) return
        val rows = s.strokes.toList()
        s.strokes.clear()
        val seen = s.strokeKeys ?: db.paintStrokeDao().allCreatedAt().toHashSet().also { s.strokeKeys = it }
        val fresh = ArrayList<PaintStrokeEntity>(rows.size)
        for (r in rows) if (seen.add(r.createdAtMs)) fresh.add(r)
        if (fresh.isNotEmpty()) tx { db.paintStrokeDao().insertAll(fresh) }
        s.applied = s.applied.copy(strokes = s.applied.strokes + fresh.size)
        s.duplicates += rows.size - fresh.size
    }

    /** The insert's rowids are kept: the only way an archived fix finds its local bout. */
    private suspend fun flushExerciseSessions(s: MergeState) {
        if (s.exerciseSessions.isEmpty()) return
        val rows = s.exerciseSessions.toList()
        s.exerciseSessions.clear()
        val ids = tx { db.exerciseSessionDao().insertIgnoreAll(rows) }
        var added = 0
        for ((i, row) in rows.withIndex()) {
            val id = ids.getOrElse(i) { -1L }
            if (id != -1L) {
                s.exerciseSessionIds[row.clientId] = id
                added++
            }
        }
        s.applied = s.applied.copy(exerciseSessions = s.applied.exerciseSessions + added)
        s.duplicates += rows.size - added
    }

    /** Merges on clientId; drops phone-deleted rows, else replay orphans the exercise curve. */
    private suspend fun flushLoggedExercise(s: MergeState) {
        if (s.loggedExercise.isEmpty()) return
        val all = s.loggedExercise.toList()
        s.loggedExercise.clear()
        val rows = all.filterNot { deleted(s, it.clientId, it.updatedAt) }
        s.skipped += all.size - rows.size
        if (rows.isEmpty()) return
        val added = tx { db.loggedExerciseDao().insertIgnoreAll(rows).count { it != -1L } }
        s.applied = s.applied.copy(loggedExercise = s.applied.loggedExercise + added)
        s.duplicates += rows.size - added
    }

    /** Fix applies only if its bout was inserted this restore; else phone already has it. */
    private suspend fun flushExerciseFixes(s: MergeState) {
        flushExerciseSessions(s)
        if (s.exerciseFixes.isEmpty()) return
        val rows = s.exerciseFixes.toList()
        s.exerciseFixes.clear()
        val fresh = rows.mapNotNull { (cid, fix) ->
            s.exerciseSessionIds[cid]?.let { fix.copy(sessionId = it) }
        }
        if (fresh.isNotEmpty()) tx { db.exerciseFixDao().insertAll(fresh) }
        s.applied = s.applied.copy(exerciseFixes = s.applied.exerciseFixes + fresh.size)
        s.duplicates += rows.size - fresh.size
    }

    private suspend fun applyBounded(s: MergeState) = tx {
        // Whole-schedule merge: rows lack per-row id, risking interleave. Always inactive.
        if (s.basal.isNotEmpty()) {
            val present = db.basalScheduleDao().scheduleIds().toHashSet()
            val fresh = s.basal.filter { present.add(it.scheduleId) }.map { it.copy(active = false) }
            if (fresh.isNotEmpty()) db.basalScheduleDao().insertAll(fresh)
            s.applied = s.applied.copy(basal = fresh.size)
            s.duplicates += s.basal.size - fresh.size
        }

        if (s.foods.isNotEmpty()) {
            val budget = Multiset(db.foodDao().customKeys().map { it.name to it.brand })
            val fresh = s.foods.filter { budget.claim(it.name to it.brand) }
            if (fresh.isNotEmpty()) db.foodDao().insertAll(fresh)
            s.applied = s.applied.copy(foods = fresh.size)
            s.duplicates += s.foods.size - fresh.size
        }

        if (s.insulinTypes.isNotEmpty()) {
            val budget = Multiset(db.insulinTypeDao().customNames())
            val fresh = s.insulinTypes.filter { budget.claim(it.name) }
            if (fresh.isNotEmpty()) db.insulinTypeDao().insertAll(fresh)
            s.applied = s.applied.copy(insulinTypes = fresh.size)
            s.duplicates += s.insulinTypes.size - fresh.size
        }

        if (s.savedMeals.isNotEmpty()) {
            val budget = Multiset(db.savedMealDao().names())
            // Archive index → the minted rowid. A skipped meal's items find no entry and drop too.
            val idByIndex = HashMap<Int, Long>(s.savedMeals.size)
            var mealsAdded = 0
            for ((ix, meal) in s.savedMeals) {
                if (!budget.claim(meal.name)) continue
                idByIndex[ix] = db.savedMealDao().insertMeal(meal)
                mealsAdded++
            }
            val items = s.savedItems.mapNotNull { (mix, item) ->
                idByIndex[mix]?.let { item.copy(mealId = it) }
            }
            if (items.isNotEmpty()) db.savedMealDao().insertItems(items)
            s.applied = s.applied.copy(savedMeals = mealsAdded, savedItems = items.size)
            // A portion dropped with its already-held meal is a duplicate, not a loss.
            s.duplicates += (s.savedMeals.size - mealsAdded) + (s.savedItems.size - items.size)
        }

        // Exactly-one: restored row claims authoritative only if table's empty; active as-is.
        if (s.sources.isNotEmpty()) {
            val free = db.cgmSourceDao().authoritativeCount() == 0
            val rows = renumber(
                s.sources.mapNotNull { o ->
                    runCatching { Archive.readSource(o, authoritative = false) }.getOrNull()
                },
            )
            val added = db.cgmSourceDao().insertIgnoreAll(rows).count { it != -1L }
            if (free) {
                // Archive's flag first, else most recent; never first row (oldest-first export).
                val claimed = s.sources.firstOrNull { it.bool("ac") == true }?.str("sid")
                val target = claimed?.takeIf { id -> rows.any { it.sourceId == id } }
                    ?: rows.maxByOrNull { it.lastSeenMs ?: Long.MIN_VALUE }?.sourceId
                if (target != null) db.cgmSourceDao().setAuthoritative(target)
            }
            s.applied = s.applied.copy(sources = added)
            s.duplicates += rows.size - added
            s.skipped += s.sources.size - rows.size
        }

        if (s.conformal.isNotEmpty()) {
            val added = db.conformalDeltaDao().insertIgnoreAll(s.conformal).count { it != -1L }
            s.applied = s.applied.copy(conformal = added)
            s.duplicates += s.conformal.size - added
        }

        if (s.loras.isNotEmpty()) {
            // Restored DETACHED, not re-attached. Deduped on (model,weights): rowid defeats IGNORE.
            val have = db.loraDao().all()
            val fresh = s.loras.filterNot { row ->
                have.any { it.modelId == row.modelId && it.blob.contentEquals(row.blob) }
            }
            db.loraDao().insertIgnore(fresh)
            s.applied = s.applied.copy(loras = fresh.size)
            s.duplicates += s.loras.size - fresh.size
        }

        // Local row wins on clientId; an intake with no medication to attach to is dropped.
        if (s.medications.isNotEmpty() || s.intakes.isNotEmpty()) {
            val live = Archive.freshMedications(deletions(s), s.medications)
            val meds = if (live.isEmpty()) 0 else db.medicationDao().insertIgnoreAll(live).count { it != -1L }
            val ids = db.medicationDao().all().associate { it.clientId to it.id }
            val orphans = s.intakes.count { it.first !in ids }
            val held = db.medicationIntakeDao().clientIds().toHashSet()
            val fresh = Archive.freshIntakes(ids, held, deletions(s), s.intakes)
            val intakes = if (fresh.isEmpty()) 0 else db.medicationIntakeDao().insertIgnoreAll(fresh).count { it != -1L }
            s.applied = s.applied.copy(medications = meds, medicationIntakes = intakes)
            s.skipped += orphans
            s.duplicates += (s.medications.size - meds) + (s.intakes.size - orphans - intakes)
        }
    }

    private suspend fun <R> tx(body: suspend () -> R): R =
        db.useWriterConnection { transactor -> transactor.immediateTransaction { body() } }

    /** Inside applyBounded's write tx: no ordinal can be minted between the read and the insert. */
    private suspend fun renumber(rows: List<CgmSourceEntity>): List<CgmSourceEntity> =
        if (rows.isEmpty()) rows else renumbered(db.cgmSourceDao().all(), rows)

    /** Local rows per key, spent as matched. name/brand aren't unique; insert max(0,N-M). */
    private class Multiset<K>(present: Collection<K>) {
        private val counts = HashMap<K, Int>()

        init {
            for (k in present) counts[k] = (counts[k] ?: 0) + 1
        }

        /** True when no local row is left to account for [key]. */
        fun claim(key: K): Boolean {
            val remaining = counts[key] ?: 0
            if (remaining == 0) return true
            counts[key] = remaining - 1
            return false
        }
    }

    private class MergeState {
        val readings = ArrayList<CgmReadingEntity>(Archive.BATCH)
        val samples = ArrayList<SampleEntity>(Archive.BATCH)
        val doses = ArrayList<LoggedDoseEntity>(Archive.BATCH)
        val meals = ArrayList<LoggedMealEntity>(Archive.BATCH)

        /** Re-applied after the events land; the file's record order is not guaranteed. */
        val tombstones = ArrayList<EventTombstoneEntity>()
        val strokes = ArrayList<PaintStrokeEntity>(Archive.BATCH)
        val exerciseSessions = ArrayList<ExerciseSessionEntity>(Archive.BATCH)
        val loggedExercise = ArrayList<LoggedExerciseEntity>(Archive.BATCH)
        val exerciseFixes = ArrayList<Pair<String, ExerciseFixEntity>>(Archive.BATCH)

        /** Archived bout clientId -> minted rowid. Only bouts this restore inserted. */
        val exerciseSessionIds = HashMap<String, Long>()

        val basal = ArrayList<BasalScheduleEntity>()
        val foods = ArrayList<FoodEntity>()
        val insulinTypes = ArrayList<InsulinTypeEntity>()
        val conformal = ArrayList<ConformalDeltaEntity>()
        val loras = ArrayList<LoraEntity>()
        val sources = ArrayList<JsonObject>()
        val savedMeals = ArrayList<Pair<Int, SavedMealEntity>>()
        val savedItems = ArrayList<Pair<Int, SavedMealItemEntity>>()

        var strokeKeys: HashSet<Long>? = null
        val measurements = ArrayList<MeasurementEntity>(Archive.BATCH)
        var measurementIds: HashSet<String>? = null
        val medications = ArrayList<MedicationEntity>()

        /** Archived medication cid paired with the intake. */
        val intakes = ArrayList<Pair<String, MedicationIntakeEntity>>()

        /** `clientId` → the newest deletion stamp; loaded on first use, then kept current. */
        var deletions: HashMap<String, Long>? = null

        var applied = ArchiveCounts()
        var duplicates = 0
        var skipped = 0

        fun skip() { skipped++ }
    }

    internal companion object {
        const val BUF = 1 shl 16

        /** A cut refuses a slot holding a RECONSTRUCTED row, so it never retired one. */
        private fun cutRetires(provenance: ReadingProvenance?) = provenance != ReadingProvenance.RECONSTRUCTED

        private fun SampleEntity.withoutBg(cutAtMs: Long) = copy(
            bgMgdl = null,
            bgSource = null,
            bgProvenance = null,
            bgFlag = null,
            bgMeasuredAtMs = null,
            updatedAt = maxOf(updatedAt, cutAtMs),
        )

        /** ordinal: not copied verbatim — sensor's slot on this phone; kept where free. */
        fun renumbered(
            stored: List<CgmSourceEntity>,
            incoming: List<CgmSourceEntity>,
        ): List<CgmSourceEntity> {
            val known = stored.mapTo(HashSet(stored.size)) { it.sourceId }
            val taken = stored.mapTo(HashSet(stored.size)) { it.ordinal }
            var next = 0
            return incoming.map { row ->
                if (!known.add(row.sourceId)) return@map row
                if (row.ordinal >= 0 && taken.add(row.ordinal)) return@map row
                // Pre-column file rows land as sentinel; numbering keeps them from vanishing.
                while (!taken.add(next)) next++
                row.copy(ordinal = next)
            }
        }
    }
}
