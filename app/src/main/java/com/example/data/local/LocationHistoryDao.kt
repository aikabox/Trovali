package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.example.data.model.LocationHistoryEntryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface LocationHistoryDao {

    @Query(
        """
        SELECT * FROM location_history
        WHERE deviceId = :deviceId
        ORDER BY updatedAtMillis DESC, id DESC
        LIMIT 3
        """
    )
    fun observeRecentForDevice(deviceId: String): Flow<List<LocationHistoryEntryEntity>>

    @Query(
        """
        SELECT * FROM location_history
        WHERE deviceId = :deviceId
        ORDER BY updatedAtMillis DESC, id DESC
        LIMIT 3
        """
    )
    suspend fun getRecentForDeviceOnce(deviceId: String): List<LocationHistoryEntryEntity>

    @Query(
        """
        SELECT * FROM location_history
        WHERE deviceId = :deviceId AND requestId = :requestId
        LIMIT 1
        """
    )
    suspend fun getByDeviceAndRequest(
        deviceId: String,
        requestId: String
    ): LocationHistoryEntryEntity?

    @Query("SELECT * FROM location_history ORDER BY updatedAtMillis DESC, id DESC")
    suspend fun getAllOnce(): List<LocationHistoryEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: LocationHistoryEntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<LocationHistoryEntryEntity>)

    @Query(
        """
        UPDATE location_history
        SET stage = :stage,
            updatedAtMillis = :updatedAtMillis
        WHERE deviceId = :deviceId AND requestId = :requestId
        """
    )
    suspend fun updateStageIfPresent(
        deviceId: String,
        requestId: String,
        stage: String,
        updatedAtMillis: Long
    ): Int

    @Query(
        """
        UPDATE location_history
        SET stage = CASE
                WHEN stage = 'FAST_CACHED' THEN 'FAST_CACHED_TIMEOUT'
                WHEN stage = 'FAST' THEN 'FAST_TIMEOUT'
                ELSE stage
            END,
            updatedAtMillis = :updatedAtMillis
        WHERE deviceId = :deviceId AND requestId = :requestId
        """
    )
    suspend fun markStage2TimeoutForRequest(
        deviceId: String,
        requestId: String,
        updatedAtMillis: Long
    ): Int

    @Query(
        """
        DELETE FROM location_history
        WHERE deviceId = :deviceId
          AND id NOT IN (
              SELECT id FROM location_history
              WHERE deviceId = :deviceId
              ORDER BY updatedAtMillis DESC, id DESC
              LIMIT 3
          )
        """
    )
    suspend fun pruneOlderThanThree(deviceId: String)

    @Query("DELETE FROM location_history WHERE deviceId = :deviceId")
    suspend fun deleteForDevice(deviceId: String)

    @Query("DELETE FROM location_history")
    suspend fun deleteAll()

    @Transaction
    suspend fun recordFixAndPrune(
        deviceId: String,
        requestId: String,
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float,
        satellitesUsed: Int?,
        stage: String,
        fixTimestampMillis: Long,
        isLiveSession: Boolean,
        updatedAtMillis: Long
    ) {
        val existing = getByDeviceAndRequest(deviceId, requestId)
        val entry = LocationHistoryEntryEntity(
            id = existing?.id ?: 0L,
            deviceId = deviceId,
            requestId = requestId,
            latitude = latitude,
            longitude = longitude,
            accuracyMeters = accuracyMeters,
            satellitesUsed = satellitesUsed,
            stage = stage,
            fixTimestampMillis = fixTimestampMillis,
            isLiveSession = existing?.isLiveSession == true || isLiveSession,
            updatedAtMillis = updatedAtMillis
        )
        upsert(entry)
        pruneOlderThanThree(deviceId)
    }
}
