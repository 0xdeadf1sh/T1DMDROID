package com.polyphemus.data.exercise

import com.polyphemus.core.common.PolyphemusDispatchers
import com.polyphemus.core.model.ExerciseKind
import com.polyphemus.core.model.ExerciseSession
import com.polyphemus.core.model.TrackPoint
import com.polyphemus.data.ExerciseCurveBucket
import com.polyphemus.data.PolyphemusRepository
import com.polyphemus.data.curve.CurveEngine
import com.polyphemus.data.curve.ExerciseDisposal
import com.polyphemus.data.curve.exerciseCurveLaid
import com.polyphemus.data.curve.exerciseCurveTaken
import com.polyphemus.data.db.ExerciseFixEntity
import com.polyphemus.data.db.ExerciseSessionEntity
import com.polyphemus.data.db.LoggedExerciseEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.TimeZone

/** Lays and unwinds logged bouts' sample.exercise; live bouts write via ExerciseSampleWriter. */
class ExerciseController(
    private val repository: PolyphemusRepository,
    private val dispatchers: PolyphemusDispatchers,
    private val curves: CurveEngine,
    /** Grams per minute, for re-deriving a bout's magnitude on a delete. */
    private val carbEquivPerMin: suspend () -> Double = { ExerciseDisposal.DEFAULT_CARB_EQUIV_PER_MIN },
    private val now: () -> Long = System::currentTimeMillis,
    /** Per SLOT, not per row: a curve running ninety minutes past its bout can cross a DST step. */
    private val tzOffsetMinAt: (Long) -> Int = { ms -> TimeZone.getDefault().getOffset(ms) / 60_000 },
) {
    /** Every recorded bout, newest first. */
    val sessions: Flow<List<ExerciseSession>> =
        repository.observeExerciseSessions().map { rows -> rows.map { it.toModel() } }

    /** startMs stays wall-clock; offset resolves from it, not from the clock at bout end. */
    suspend fun start(kind: ExerciseKind, startMs: Long = now()): ExerciseSession =
        withContext(dispatchers.io) {
            repository.startExerciseSession(
                ExerciseSessionEntity(
                    clientId = "",
                    startMs = startMs,
                    endMs = null,
                    tzOffsetMin = tzOffsetMinAt(startMs),
                    kind = kind.name,
                    activeSec = 0,
                    distanceM = null,
                    kcal = null,
                    interrupted = false,
                    note = null,
                    updatedAt = startMs,
                ),
            ).toModel()
        }

    /** kcal null means no figure was justified, never recomputed. interrupted: app-ended bout. */
    suspend fun stop(
        id: Long,
        endMs: Long,
        activeSec: Int,
        distanceM: Double?,
        kcal: Int?,
        interrupted: Boolean = false,
    ) = withContext(dispatchers.io) {
        repository.endExerciseSession(
            id = id,
            endMs = endMs,
            activeSec = activeSec,
            distanceM = distanceM,
            kcal = kcal,
            interrupted = interrupted,
            nowMs = now(),
        )
    }

    suspend fun appendTrack(sessionId: Long, points: List<TrackPoint>) =
        withContext(dispatchers.io) {
            repository.appendExerciseFixes(points.map { it.toEntity(sessionId) })
        }

    suspend fun session(id: Long): ExerciseSession? =
        withContext(dispatchers.io) { repository.exerciseSession(id)?.toModel() }

    suspend fun track(id: Long): List<TrackPoint> =
        withContext(dispatchers.io) { repository.exerciseTrack(id).map { it.toModel() } }

    /** Unwinds disposal grams via re-derivation; magnitude is a function of duration alone (§5). */
    suspend fun delete(id: Long) = withContext(dispatchers.io) {
        val bout = repository.exerciseSession(id)
        val unwind = if (bout == null) {
            emptyList()
        } else {
            val minutes = ((bout.endMs ?: now()) - bout.startMs).coerceAtLeast(0L) / 60_000.0
            val params = ExerciseDisposal.paramsFor(minutes, carbEquivPerMin())
            if (params.grams <= 0.0) {
                emptyList()
            } else {
                val values = curves.gamma(params.grams, params.k, params.theta, params.durationMin)
                val gridStart = PolyphemusRepository.snapToGrid(bout.startMs)
                values.indices.map { i ->
                    val gridTs = gridStart + i * PolyphemusRepository.GRID_MS
                    ExerciseCurveBucket(
                        gridTs = gridTs,
                        tzOffsetMin = bout.tzOffsetMin,
                        grams = 0.0,
                        priorGrams = values[i],
                    )
                }
            }
        }
        repository.deleteExerciseSession(id, unwind, now())
    }

    /** Replays source at startMs, rated at current carb-equivalent. Null for zero duration. */
    suspend fun replay(source: ExerciseSession, startMs: Long): LoggedExerciseEntity? =
        logExercise(source.kind, source.activeSec / 60.0, startMs, source.id)

    /** Writes the §5 disposal gamma into `sample.exercise` and the row that owns it, in one go. */
    suspend fun logExercise(
        kind: ExerciseKind,
        durationMin: Double,
        startMs: Long,
        sourceSessionId: Long? = null,
    ): LoggedExerciseEntity? = withContext(dispatchers.io) {
        val params = ExerciseDisposal.paramsFor(durationMin, carbEquivPerMin())
        if (params.grams <= 0.0) return@withContext null
        val nowMs = now()
        val gridStart = PolyphemusRepository.snapToGrid(startMs)
        val values = curves.gamma(params.grams, params.k, params.theta, params.durationMin)
        val row = LoggedExerciseEntity(
            clientId = "",
            tsMs = gridStart,
            tzOffsetMin = tzOffsetMinAt(gridStart),
            kind = kind.name,
            durationMin = durationMin,
            grams = params.grams,
            k = params.k,
            theta = params.theta,
            curveDurationMin = params.durationMin,
            sourceSessionId = sourceSessionId,
            updatedAt = nowMs,
            loggedAtMs = nowMs,
        )
        repository.logLoggedExercise(row, exerciseCurveLaid(gridStart, values, tzOffsetMinAt), nowMs)
    }

    /** Moves a replay in time only; same curve array at new start, re-derived from the row. */
    suspend fun shiftLoggedExercise(id: Long, tsMs: Long): LoggedExerciseEntity? =
        withContext(dispatchers.io) {
            val row = repository.loggedExerciseById(id) ?: return@withContext null
            val values = curveOf(row)
            val gridStart = PolyphemusRepository.snapToGrid(tsMs)
            if (gridStart == row.tsMs) return@withContext row
            repository.editLoggedExercise(
                row = row.copy(tsMs = gridStart, tzOffsetMin = tzOffsetMinAt(gridStart)),
                unwind = exerciseCurveTaken(row.tsMs, values, tzOffsetMinAt),
                write = exerciseCurveLaid(gridStart, values, tzOffsetMinAt),
                nowMs = now(),
            )
        }

    /** Takes the row's grams back out of every slot it wrote, then drops it. */
    suspend fun deleteLoggedExercise(id: Long) = withContext(dispatchers.io) {
        val row = repository.loggedExerciseById(id)
        val unwind = if (row == null) emptyList() else exerciseCurveTaken(row.tsMs, curveOf(row), tzOffsetMinAt)
        repository.deleteLoggedExercise(id, unwind, now())
    }

    private suspend fun curveOf(row: LoggedExerciseEntity): DoubleArray =
        curves.gamma(row.grams, row.k, row.theta, row.curveDurationMin)

    /** Closes unstopped bouts at the newest provable instant; killed recordings are NOT resumed. */
    suspend fun reconcileOpenSessions(nowMs: Long): Int = withContext(dispatchers.io) {
        val open = repository.openExerciseSessions()
        for (row in open) {
            repository.endExerciseSession(
                id = row.id,
                endMs = interruptedEndMs(row.startMs, repository.newestExerciseFixTs(row.id)),
                activeSec = row.activeSec,
                distanceM = row.distanceM,
                kcal = row.kcal,
                interrupted = true,
                nowMs = nowMs,
            )
        }
        open.size
    }
}

/** Never "now": uses the newest fix as last-provable instant, clamped to not precede start. */
internal fun interruptedEndMs(startMs: Long, newestFixTsMs: Long?): Long =
    maxOf(newestFixTsMs ?: startMs, startMs)

/** Unknown names decode to ExerciseKind.OTHER; kind is raw TEXT for forward compatibility. */
internal fun ExerciseSessionEntity.toModel() = ExerciseSession(
    id = id,
    startMs = startMs,
    endMs = endMs,
    tzOffsetMin = tzOffsetMin,
    kind = runCatching { ExerciseKind.valueOf(kind) }.getOrNull() ?: ExerciseKind.OTHER,
    activeSec = activeSec,
    distanceM = distanceM,
    kcal = kcal,
    interrupted = interrupted,
)

internal fun ExerciseFixEntity.toModel() = TrackPoint(
    tsMs = tsMs,
    lat = lat,
    lon = lon,
    accuracyM = accuracyM,
    speedMps = speedMps,
)

internal fun TrackPoint.toEntity(sessionId: Long) = ExerciseFixEntity(
    sessionId = sessionId,
    tsMs = tsMs,
    lat = lat,
    lon = lon,
    accuracyM = accuracyM,
    speedMps = speedMps,
)
