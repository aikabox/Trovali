package com.example.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class LocationRequestLogKind(val storageValue: String) {
    SINGLE("SINGLE"),
    ONLINE_WATCH("ONLINE_WATCH"),
    LIVE("LIVE");

    companion object {
        fun fromStorage(raw: String?): LocationRequestLogKind =
            entries.firstOrNull { it.storageValue == raw } ?: SINGLE
    }
}

enum class LocationRequestLogOutcome(val storageValue: String) {
    AUTHORIZED("AUTHORIZED"),
    DENIED_DISABLED("DENIED_DISABLED"),
    DENIED_REMOVED("DENIED_REMOVED"),
    DENIED_BANNED("DENIED_BANNED"),
    DENIED_UNKNOWN("DENIED_UNKNOWN");

    val isAuthorized: Boolean
        get() = this == AUTHORIZED

    companion object {
        fun fromStorage(raw: String?): LocationRequestLogOutcome =
            entries.firstOrNull { it.storageValue == raw } ?: AUTHORIZED
    }
}

@Entity(
    tableName = "location_request_log",
    indices = [
        Index(value = ["requestedAtMillis"])
    ]
)
data class LocationRequestLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val requesterId: String,
    val requesterName: String,
    val requestKind: String,
    val outcome: String,
    val requestedAtMillis: Long
) {
    val kindEnum: LocationRequestLogKind
        get() = LocationRequestLogKind.fromStorage(requestKind)

    val outcomeEnum: LocationRequestLogOutcome
        get() = LocationRequestLogOutcome.fromStorage(outcome)
}
