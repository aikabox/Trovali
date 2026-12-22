package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.model.PairedDeviceEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PairedDeviceDao {
    @Query("SELECT * FROM paired_devices WHERE isDeleted = 0 AND isBanned = 0 ORDER BY name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<PairedDeviceEntity>>

    @Query("SELECT * FROM paired_devices WHERE isDeleted = 0 AND isBanned = 0 ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllOnce(): List<PairedDeviceEntity>

    @Query("SELECT * FROM paired_devices WHERE isDeleted = 0 AND isBanned = 0 AND role = 'FAMILY' ORDER BY name COLLATE NOCASE ASC")
    suspend fun getActiveFamilyDevices(): List<PairedDeviceEntity>

    @Query("SELECT * FROM paired_devices WHERE isBanned = 1 OR (isDeleted = 1 AND blockedAttemptCount > 0) ORDER BY isBanned DESC, lastBlockedAttemptAtMillis DESC, name COLLATE NOCASE ASC")
    fun observeBlockedOrBanned(): Flow<List<PairedDeviceEntity>>

    @Query("SELECT * FROM paired_devices WHERE isBanned = 1")
    suspend fun getAllBannedOnce(): List<PairedDeviceEntity>

    @Query("SELECT * FROM paired_devices")
    suspend fun getAllIncludingTombstones(): List<PairedDeviceEntity>

    @Query("SELECT * FROM paired_devices WHERE installationId = :id LIMIT 1")
    suspend fun getById(id: String): PairedDeviceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(device: PairedDeviceEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(devices: List<PairedDeviceEntity>)

    @Query(
        "UPDATE paired_devices SET name = :newName, version = :newVersion, updatedAtMillis = :updatedAt WHERE installationId = :id"
    )
    suspend fun renameWithVersion(id: String, newName: String, newVersion: Long, updatedAt: Long)

    @Query(
        """
        UPDATE paired_devices
        SET isDeleted = 1,
            allowLocateMe = 0,
            version = :newVersion,
            isStage2Running = 0,
            updatedAtMillis = :updatedAt
        WHERE installationId = :id
        """
    )
    suspend fun markDeletedTombstone(id: String, newVersion: Long, updatedAt: Long)

    @Query(
        "UPDATE paired_devices SET allowLocateMe = :allow, updatedAtMillis = :updatedAt WHERE installationId = :id"
    )
    suspend fun setAllowLocateMe(id: String, allow: Boolean, updatedAt: Long)

    @Query(
        "UPDATE paired_devices SET notifyOnRequest = :notify, updatedAtMillis = :updatedAt WHERE installationId = :id"
    )
    suspend fun setNotifyOnRequest(id: String, notify: Boolean, updatedAt: Long)

    @Query(
        """
        UPDATE paired_devices
        SET isBanned = :banned,
            isDeleted = 1,
            allowLocateMe = 0,
            isStage2Running = 0,
            updatedAtMillis = :updatedAt
        WHERE installationId = :id
        """
    )
    suspend fun setBanned(id: String, banned: Boolean, updatedAt: Long)

    @Query(
        """
        UPDATE paired_devices
        SET blockedAttemptCount = blockedAttemptCount + 1,
            lastBlockedAttemptAtMillis = :nowMillis,
            name = CASE WHEN :name != '' THEN :name ELSE name END,
            fcmToken = CASE WHEN :token != '' THEN :token ELSE fcmToken END
        WHERE installationId = :id
        """
    )
    suspend fun recordBlockedAttempt(id: String, name: String, token: String, nowMillis: Long)

    @Query(
        "UPDATE paired_devices SET blockedAttemptCount = 0, lastBlockedAttemptAtMillis = 0 WHERE installationId = :id"
    )
    suspend fun clearBlockedAttempts(id: String)

    @Query(
        "UPDATE paired_devices SET fcmToken = :token, updatedAtMillis = :updatedAt WHERE installationId = :id"
    )
    suspend fun updateToken(id: String, token: String, updatedAt: Long)

    @Query(
        """
        UPDATE paired_devices
        SET lastRequestStatus = 'PENDING',
            activeRequestId = :requestId,
            isStage2Running = 1,
            lastErrorMessage = NULL,
            onlineWatchRequestId = NULL,
            onlineWatchExpiresAtMillis = 0,
            updatedAtMillis = :updatedAt
        WHERE installationId = :id AND isDeleted = 0
        """
    )
    suspend fun markPending(id: String, requestId: String, updatedAt: Long)

    @Query(
        """
        UPDATE paired_devices
        SET lastRequestStatus = 'ERROR',
            isStage2Running = 0,
            lastErrorMessage = :errorMessage,
            updatedAtMillis = :updatedAt
        WHERE installationId = :id AND isDeleted = 0
        """
    )
    suspend fun markError(id: String, errorMessage: String, updatedAt: Long)

    @Query(
        """
        UPDATE paired_devices
        SET lastLatitude = :latitude,
            lastLongitude = :longitude,
            lastAccuracyMeters = :accuracyMeters,
            lastSatellitesUsed = :satellitesUsed,
            lastStage = :stage,
            lastFixTimestampMillis = :fixTimestampMillis,
            lastRequestStatus = :status,
            isStage2Running = :stage2Running,
            lastErrorMessage = NULL,
            onlineWatchRequestId = NULL,
            onlineWatchExpiresAtMillis = 0,
            fcmToken = CASE WHEN :responderToken != '' THEN :responderToken ELSE fcmToken END,
            updatedAtMillis = :updatedAt
        WHERE installationId = :id AND isDeleted = 0
        """
    )
    suspend fun applyLocationFix(
        id: String,
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float,
        satellitesUsed: Int?,
        stage: String,
        fixTimestampMillis: Long,
        status: String,
        stage2Running: Boolean,
        responderToken: String,
        updatedAt: Long
    )

    @Query(
        """
        UPDATE paired_devices
        SET isStage2Running = 0,
            fcmToken = CASE WHEN :responderToken != '' THEN :responderToken ELSE fcmToken END,
            updatedAtMillis = :updatedAt
        WHERE installationId = :id AND isDeleted = 0
        """
    )
    suspend fun finishStage2WithoutOverwrite(
        id: String,
        responderToken: String,
        updatedAt: Long
    )

    @Query(
        """
        UPDATE paired_devices
        SET isStage2Running = 0,
            lastStage = :stage,
            fcmToken = CASE WHEN :responderToken != '' THEN :responderToken ELSE fcmToken END,
            updatedAtMillis = :updatedAt
        WHERE installationId = :id AND isDeleted = 0
        """
    )
    suspend fun finishStage2AsFastTimeout(
        id: String,
        stage: String,
        responderToken: String,
        updatedAt: Long
    )

    @Query(
        """
        UPDATE paired_devices
        SET lastRequestStatus = 'ERROR',
            isStage2Running = 0,
            lastErrorMessage = :errorMessage,
            updatedAtMillis = :updatedAt
        WHERE installationId = :id
          AND isDeleted = 0
          AND lastRequestStatus = 'PENDING'
          AND ((:requestId IS NULL AND activeRequestId IS NULL) OR activeRequestId = :requestId)
        """
    )
    suspend fun markTimeoutIfPending(
        id: String,
        requestId: String?,
        errorMessage: String,
        updatedAt: Long
    ): Int

    @Query(
        """
        UPDATE paired_devices
        SET isStage2Running = 0,
            lastStage = CASE
                WHEN lastStage = 'FAST_CACHED' THEN 'FAST_CACHED_TIMEOUT'
                WHEN lastStage = 'FAST' THEN 'FAST_TIMEOUT'
                ELSE lastStage
            END,
            updatedAtMillis = :updatedAt
        WHERE installationId = :id
          AND isDeleted = 0
          AND isStage2Running = 1
          AND lastRequestStatus != 'PENDING'
          AND ((:requestId IS NULL AND activeRequestId IS NULL) OR activeRequestId = :requestId)
        """
    )
    suspend fun finishStage2AsLocalTimeout(
        id: String,
        requestId: String?,
        updatedAt: Long
    ): Int

    @Query(
        """
        UPDATE paired_devices
        SET activeRequestId = :requestId,
            onlineWatchRequestId = :requestId,
            onlineWatchExpiresAtMillis = :expiresAtMillis,
            updatedAtMillis = :updatedAt
        WHERE installationId = :id AND isDeleted = 0
        """
    )
    suspend fun setOnlineWatch(
        id: String,
        requestId: String,
        expiresAtMillis: Long,
        updatedAt: Long
    )

    @Query(
        """
        UPDATE paired_devices
        SET onlineWatchRequestId = NULL,
            onlineWatchExpiresAtMillis = 0
        WHERE installationId = :id
        """
    )
    suspend fun clearOnlineWatch(id: String)

    @Query(
        """
        UPDATE paired_devices
        SET onlineWatchRequestId = NULL,
            onlineWatchExpiresAtMillis = 0
        WHERE onlineWatchRequestId IS NOT NULL AND onlineWatchExpiresAtMillis <= :nowMillis
        """
    )
    suspend fun clearExpiredOnlineWatches(nowMillis: Long)

    @Query("DELETE FROM paired_devices WHERE installationId = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM paired_devices")
    suspend fun deleteAll()
}
