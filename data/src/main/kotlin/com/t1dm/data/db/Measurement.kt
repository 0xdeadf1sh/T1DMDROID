package com.t1dm.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import com.t1dm.core.model.Measurement
import kotlinx.coroutines.flow.Flow

/** Off the grid: [tsMs] is the wall instant as entered; units per MeasurementType. */
@Entity(
    tableName = "measurement",
    indices = [Index(value = ["type", "tsMs"]), Index(value = ["clientId"], unique = true)],
)
data class MeasurementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    // The archive's merge key and the tombstone's; survives an edit of the instant.
    val clientId: String,
    val type: String,
    val tsMs: Long,
    val tzOffsetMin: Int,
    val value: Double,
    val value2: Double?,
    val note: String?,
    val source: String,
    val updatedAtMs: Long,
)

@Dao
interface MeasurementDao {
    @Insert suspend fun insert(row: MeasurementEntity): Long

    @Query("SELECT DISTINCT type FROM measurement")
    suspend fun types(): List<String>

    @Insert suspend fun insertAll(rows: List<MeasurementEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreAll(rows: List<MeasurementEntity>): List<Long>

    @Update suspend fun update(row: MeasurementEntity)

    @Query("SELECT * FROM measurement WHERE id IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<MeasurementEntity>

    @Query("SELECT * FROM measurement WHERE clientId = :clientId")
    suspend fun byClientId(clientId: String): MeasurementEntity?

    @Query("DELETE FROM measurement WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("SELECT * FROM measurement WHERE type IN (:types) ORDER BY tsMs, id")
    fun observeTypes(types: List<String>): Flow<List<MeasurementEntity>>

    @Query(
        "SELECT m.* FROM measurement m JOIN (SELECT type, MAX(tsMs) AS ts FROM measurement GROUP BY type) l " +
            "ON m.type = l.type AND m.tsMs = l.ts",
    )
    fun observeLatest(): Flow<List<MeasurementEntity>>

    @Query(
        "SELECT * FROM measurement WHERE tsMs > :afterTs OR (tsMs = :afterTs AND id > :afterId) " +
            "ORDER BY tsMs, id LIMIT :limit",
    )
    suspend fun pageFrom(afterTs: Long, afterId: Long, limit: Int): List<MeasurementEntity>

    @Query("SELECT clientId FROM measurement")
    suspend fun clientIds(): List<String>

    @Query("SELECT * FROM measurement WHERE type IN (:types) AND source = :source")
    suspend fun bySource(types: List<String>, source: String): List<MeasurementEntity>

    @Query("DELETE FROM measurement")
    suspend fun deleteAll()
}

fun MeasurementEntity.toMeasurement() =
    Measurement(id, type, tsMs, tzOffsetMin, value, value2, note, source, updatedAtMs, clientId)

fun Measurement.toEntity() =
    MeasurementEntity(id, clientId, type, tsMs, tzOffsetMin, value, value2, note, source, updatedAtMs)
