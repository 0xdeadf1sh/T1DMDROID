package com.polyphemus.data.curve

import com.polyphemus.data.ExerciseCurveBucket
import com.polyphemus.data.PolyphemusRepository

/** Bucket i is 5min after startMs's slot; written is the same event's last claim, idempotent. */
fun exerciseCurveBuckets(
    startMs: Long,
    values: DoubleArray,
    written: Map<Long, Double>,
    tzOffsetMinAt: (Long) -> Int,
): List<ExerciseCurveBucket> {
    val gridStart = PolyphemusRepository.snapToGrid(startMs)
    val out = ArrayList<ExerciseCurveBucket>(values.size)
    for (i in values.indices) {
        val gridTs = gridStart + i * PolyphemusRepository.GRID_MS
        val prior = written[gridTs] ?: 0.0
        if (values[i] == prior) continue
        out.add(ExerciseCurveBucket(gridTs, tzOffsetMinAt(gridTs), values[i], prior))
    }
    return out
}

/** The slots a curve laid at [gridStart] ADDS to: nothing of it is in them yet. */
internal fun exerciseCurveLaid(
    gridStart: Long,
    values: DoubleArray,
    tzOffsetMinAt: (Long) -> Int,
): List<ExerciseCurveBucket> = exerciseCurveBuckets(gridStart, values, emptyMap(), tzOffsetMinAt)

/** Slots a curve laid at gridStart REMOVES from: claimed values, now none, others untouched. */
internal fun exerciseCurveTaken(
    gridStart: Long,
    values: DoubleArray,
    tzOffsetMinAt: (Long) -> Int,
): List<ExerciseCurveBucket> {
    val claimed = HashMap<Long, Double>(values.size * 2)
    for (i in values.indices) claimed[gridStart + i * PolyphemusRepository.GRID_MS] = values[i]
    return exerciseCurveBuckets(gridStart, DoubleArray(values.size), claimed, tzOffsetMinAt)
}
