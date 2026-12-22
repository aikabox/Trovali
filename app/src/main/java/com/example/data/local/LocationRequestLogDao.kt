package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.example.data.model.LocationRequestLogEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface LocationRequestLogDao {

    @Query(
        """
        SELECT * FROM location_request_log
        ORDER BY requestedAtMillis DESC, id DESC
        LIMIT 20
        """
    )
    fun observeRecent(): Flow<List<LocationRequestLogEntity>>

    @Query(
        """
        SELECT * FROM location_request_log
        ORDER BY requestedAtMillis DESC, id DESC
        LIMIT 20
        """
    )
    suspend fun getRecentOnce(): List<LocationRequestLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: LocationRequestLogEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<LocationRequestLogEntity>)

    @Query(
        """
        DELETE FROM location_request_log
        WHERE id NOT IN (
            SELECT id FROM location_request_log
            ORDER BY requestedAtMillis DESC, id DESC
            LIMIT 20
        )
        """
    )
    suspend fun pruneToTwenty()

    @Query(
        """
        SELECT COUNT(*) FROM location_request_log
        WHERE requesterId = :requesterId
          AND outcome = 'AUTHORIZED'
          AND requestedAtMillis > :sinceMillis
        """
    )
    suspend fun countAuthorizedUnreadForRequester(requesterId: String, sinceMillis: Long): Int

    @Query(
        """
        SELECT COUNT(*) FROM location_request_log
        WHERE outcome = 'AUTHORIZED'
          AND requestedAtMillis > :sinceMillis
        """
    )
    suspend fun countAuthorizedUnreadTotal(sinceMillis: Long): Int

    @Query("DELETE FROM location_request_log")
    suspend fun clearAll()

    @Transaction
    suspend fun recordAndPrune(entry: LocationRequestLogEntity) {
        insert(entry)
        pruneToTwenty()
    }
}
