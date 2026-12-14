package com.example.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "location_history",
    indices = [
        Index(value = ["deviceId", "updatedAtMillis"]),
        Index(value = ["deviceId", "requestId"], unique = true)
    ]
)
data class LocationHistoryEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val deviceId: String,
    val requestId: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val satellitesUsed: Int? = null,
    val stage: String,
    val fixTimestampMillis: Long,
    val isLiveSession: Boolean = false,
    val updatedAtMillis: Long
)
