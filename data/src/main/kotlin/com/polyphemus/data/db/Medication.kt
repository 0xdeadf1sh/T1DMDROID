package com.polyphemus.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import com.polyphemus.core.model.Medication
import com.polyphemus.core.model.MedicationIntake
import com.polyphemus.core.model.MedicationSchedule
import kotlinx.coroutines.flow.Flow

/** [timesMin]: comma-separated minutes after local midnight, empty = as needed. Local only. */
@Entity(tableName = "medication", indices = [Index(value = ["clientId"], unique = true)])
data class MedicationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val clientId: String,
    val name: String,
    val dose: String?,
    val note: String?,
    val timesMin: String,
    val weekdays: Int,
    val active: Boolean,
    val remind: Boolean,
    // When the current schedule took effect: no reminder or adherence count reaches before it.
    val scheduleFromMs: Long,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

/** One answer per slot: [scheduledMs] is unique per medication; null is as-needed and repeats. */
@Entity(
    tableName = "medication_intake",
    indices = [
        Index(value = ["clientId"], unique = true),
        Index(value = ["medicationId", "scheduledMs"], unique = true),
        Index(value = ["atMs"]),
    ],
)
data class MedicationIntakeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val clientId: String,
    val medicationId: Long,
    val scheduledMs: Long?,
    val atMs: Long,
    val tzOffsetMin: Int,
    val status: String,
    val note: String?,
    val updatedAtMs: Long,
)

@Dao
interface MedicationDao {
    @Insert suspend fun insert(row: MedicationEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreAll(rows: List<MedicationEntity>): List<Long>

    @Update suspend fun update(row: MedicationEntity)

    @Query("SELECT * FROM medication WHERE id = :id")
    suspend fun byId(id: Long): MedicationEntity?

    @Query("SELECT * FROM medication WHERE clientId = :clientId")
    suspend fun byClientId(clientId: String): MedicationEntity?

    @Query("DELETE FROM medication WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM medication ORDER BY active DESC, name COLLATE NOCASE, id")
    suspend fun all(): List<MedicationEntity>

    @Query("SELECT * FROM medication ORDER BY active DESC, name COLLATE NOCASE, id")
    fun observeAll(): Flow<List<MedicationEntity>>

    @Query("DELETE FROM medication")
    suspend fun deleteAll()
}

@Dao
interface MedicationIntakeDao {
    @Insert suspend fun insert(row: MedicationIntakeEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreAll(rows: List<MedicationIntakeEntity>): List<Long>

    @Update suspend fun update(row: MedicationIntakeEntity)

    @Query("SELECT * FROM medication_intake WHERE id IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<MedicationIntakeEntity>

    @Query("SELECT * FROM medication_intake WHERE medicationId = :medicationId")
    suspend fun allFor(medicationId: Long): List<MedicationIntakeEntity>

    @Query("SELECT * FROM medication_intake WHERE clientId = :clientId")
    suspend fun byClientId(clientId: String): MedicationIntakeEntity?

    @Query("SELECT * FROM medication_intake WHERE medicationId = :medicationId AND scheduledMs = :scheduledMs")
    suspend fun bySlot(medicationId: Long, scheduledMs: Long): MedicationIntakeEntity?

    @Query("SELECT * FROM medication_intake WHERE medicationId = :medicationId ORDER BY atMs DESC, id DESC")
    fun observeFor(medicationId: Long): Flow<List<MedicationIntakeEntity>>

    /** Answers to slots or doses at or after [fromMs], either way round. */
    @Query("SELECT * FROM medication_intake WHERE atMs >= :fromMs OR scheduledMs >= :fromMs ORDER BY atMs, id")
    fun observeSince(fromMs: Long): Flow<List<MedicationIntakeEntity>>

    @Query("SELECT clientId FROM medication_intake")
    suspend fun clientIds(): List<String>

    @Query(
        "SELECT * FROM medication_intake WHERE medicationId > :afterMed OR (medicationId = :afterMed AND id > :afterId) " +
            "ORDER BY medicationId, id LIMIT :limit",
    )
    suspend fun pageFrom(afterMed: Long, afterId: Long, limit: Int): List<MedicationIntakeEntity>

    @Query("DELETE FROM medication_intake WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("DELETE FROM medication_intake")
    suspend fun deleteAll()
}

/** What a delete removed, held for its undo. */
class DeletedMedication(val medication: Medication, val intakes: List<MedicationIntake>)

fun MedicationEntity.toMedication() = Medication(
    id = id, clientId = clientId, name = name, dose = dose, note = note,
    schedule = MedicationSchedule.decode(timesMin, weekdays), active = active, remind = remind,
    scheduleFromMs = scheduleFromMs, createdAtMs = createdAtMs, updatedAtMs = updatedAtMs,
)

fun Medication.toEntity() = MedicationEntity(
    id = id, clientId = clientId, name = name, dose = dose, note = note,
    timesMin = schedule.encodeTimes(), weekdays = schedule.weekdays, active = active, remind = remind,
    scheduleFromMs = scheduleFromMs, createdAtMs = createdAtMs, updatedAtMs = updatedAtMs,
)

fun MedicationIntakeEntity.toIntake() =
    MedicationIntake(id, clientId, medicationId, scheduledMs, atMs, tzOffsetMin, status, note, updatedAtMs)

fun MedicationIntake.toEntity() =
    MedicationIntakeEntity(id, clientId, medicationId, scheduledMs, atMs, tzOffsetMin, status, note, updatedAtMs)
