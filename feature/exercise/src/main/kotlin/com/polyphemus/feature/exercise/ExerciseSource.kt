package com.polyphemus.feature.exercise

import com.polyphemus.core.model.ActiveExercise
import com.polyphemus.core.model.ExerciseKind
import com.polyphemus.core.model.ExerciseSession
import com.polyphemus.core.model.TrackPoint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** bodyMassKg is panel-owned per-device state, deliberately outside the shareable config export. */
interface ExerciseSource {

    /** Every recorded session, newest first. */
    val sessions: Flow<List<ExerciseSession>>

    val active: StateFlow<ActiveExercise?>

    val bodyMassKg: Flow<Double?>

    suspend fun setBodyMassKg(kg: Double?)

    suspend fun start(kind: ExerciseKind)

    suspend fun stop()

    suspend fun session(id: Long): ExerciseSession?

    /** Ascending in time. Empty for a bout recorded without location. */
    suspend fun track(id: Long): List<TrackPoint>

    suspend fun delete(id: Long)
}
