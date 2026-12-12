package com.polyphemus.sensors

import com.polyphemus.core.model.TrackPoint
import com.polyphemus.data.ExerciseCurveBucket
import com.polyphemus.data.PolyphemusRepository
import com.polyphemus.data.curve.CurveEngine
import com.polyphemus.data.curve.exerciseCurveBuckets
import com.polyphemus.data.curve.ExerciseDisposal
import com.polyphemus.data.exercise.ExerciseController
import java.util.TimeZone

interface ExerciseSampleWriter {
    /** Replaces everything for the bout; a duration, not a bucket, §5 makes it a bout function. */
    suspend fun record(startMs: Long, durationMin: Double)
}

/** Through PolyphemusRepository.recordExerciseCurve; the same duration twice writes nothing. */
class RepositoryExerciseSampleWriter(
    private val repository: PolyphemusRepository,
    private val curves: CurveEngine,
    private val carbEquivPerMin: suspend () -> Double,
    private val clock: () -> Long = System::currentTimeMillis,
    private val tzOffsetMinAt: (Long) -> Int = { ms -> TimeZone.getDefault().getOffset(ms) / 60_000 },
) : ExerciseSampleWriter {

    /** What this bout has already put in each grid slot, in grams. */
    private val written = HashMap<Long, Double>()

    override suspend fun record(startMs: Long, durationMin: Double) {
        val params = ExerciseDisposal.paramsFor(durationMin, carbEquivPerMin())
        if (params.grams <= 0.0) return
        val values = curves.gamma(params.grams, params.k, params.theta, params.durationMin)
        val buckets = exerciseCurveBuckets(startMs, values, written, tzOffsetMinAt)
        if (buckets.isEmpty()) return
        repository.recordExerciseCurve(buckets, clock())
        for (b in buckets) written[b.gridTs] = b.grams
    }
}

/** Separate from [ExerciseSampleWriter]: the magnitude syncs, the track is phone-local. */
interface ExerciseTrackWriter {
    /** In the order recorded. */
    suspend fun append(sessionId: Long, points: List<TrackPoint>)
}

class ControllerExerciseTrackWriter(
    private val controller: ExerciseController,
) : ExerciseTrackWriter {

    override suspend fun append(sessionId: Long, points: List<TrackPoint>) {
        if (points.isEmpty()) return
        controller.appendTrack(sessionId, points)
    }
}
