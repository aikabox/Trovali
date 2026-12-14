package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.model.AppliedSyncOpEntity

@Dao
interface AppliedSyncOpDao {
    @Query("SELECT EXISTS(SELECT 1 FROM applied_sync_ops WHERE opId = :opId)")
    suspend fun exists(opId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(op: AppliedSyncOpEntity)

    @Query("DELETE FROM applied_sync_ops WHERE appliedAtMillis < :cutoffMillis")
    suspend fun pruneOlderThan(cutoffMillis: Long)
}
