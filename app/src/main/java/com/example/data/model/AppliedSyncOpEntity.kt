package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "applied_sync_ops")
data class AppliedSyncOpEntity(
    @PrimaryKey val opId: String,
    val appliedAtMillis: Long
)
