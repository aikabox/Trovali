package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class DeviceRole(val storageValue: String) {
    FAMILY("FAMILY"),
    GUEST("GUEST");

    companion object {
        fun fromStorage(raw: String?): DeviceRole =
            entries.firstOrNull { it.storageValue == raw } ?: FAMILY
    }
}

@Entity(tableName = "paired_devices")
data class PairedDeviceEntity(
    @PrimaryKey val installationId: String,
    val name: String,
    val fcmToken: String,
    val role: String = DeviceRole.FAMILY.storageValue,
    val allowLocateMe: Boolean = true,
    val notifyOnRequest: Boolean = false,
    val isBanned: Boolean = false,
    val lastBlockedAttemptAtMillis: Long = 0L,
    val blockedAttemptCount: Int = 0,
    val lastLatitude: Double? = null,
    val lastLongitude: Double? = null,
    val lastAccuracyMeters: Float? = null,
    val lastSatellitesUsed: Int? = null,
    val lastStage: String? = null,
    val lastFixTimestampMillis: Long? = null,
    val lastErrorMessage: String? = null,
    val lastRequestStatus: String = RequestStatus.IDLE.name,
    val activeRequestId: String? = null,
    val isStage2Running: Boolean = false,
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val version: Long = 1L,
    val isDeleted: Boolean = false,
    val lastSyncedAtMillis: Long = 0L,
    val onlineWatchRequestId: String? = null,
    val onlineWatchExpiresAtMillis: Long = 0L
) {
    val statusEnum: RequestStatus
        get() = runCatching { RequestStatus.valueOf(lastRequestStatus) }.getOrDefault(RequestStatus.IDLE)

    val roleEnum: DeviceRole
        get() = DeviceRole.fromStorage(role)

    val isFamily: Boolean
        get() = roleEnum == DeviceRole.FAMILY

    val isGuest: Boolean
        get() = roleEnum == DeviceRole.GUEST

    val hasCoordinates: Boolean
        get() = lastLatitude != null && lastLongitude != null

    fun isOnlineWatchActive(nowMillis: Long = System.currentTimeMillis()): Boolean =
        !onlineWatchRequestId.isNullOrBlank() && onlineWatchExpiresAtMillis > nowMillis

    fun toSyncRecord(): SyncDeviceRecord = SyncDeviceRecord(
        installationId = installationId,
        name = name,
        fcmToken = fcmToken,
        version = version,
        isDeleted = isDeleted,
        updatedAtMillis = updatedAtMillis,
        role = role,
        isBanned = isBanned
    )
}
