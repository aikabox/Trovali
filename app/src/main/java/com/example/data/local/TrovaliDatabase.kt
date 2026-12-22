package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.model.AppliedSyncOpEntity
import com.example.data.model.LocationHistoryEntryEntity
import com.example.data.model.LocationRequestLogEntity
import com.example.data.model.PairedDeviceEntity

@Database(
    entities = [
        PairedDeviceEntity::class,
        AppliedSyncOpEntity::class,
        LocationHistoryEntryEntity::class,
        LocationRequestLogEntity::class
    ],
    version = 7,
    exportSchema = false
)
abstract class TrovaliDatabase : RoomDatabase() {
    abstract fun pairedDeviceDao(): PairedDeviceDao
    abstract fun appliedSyncOpDao(): AppliedSyncOpDao
    abstract fun locationHistoryDao(): LocationHistoryDao
    abstract fun locationRequestLogDao(): LocationRequestLogDao

    companion object {
        @Volatile
        private var instance: TrovaliDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE paired_devices ADD COLUMN version INTEGER NOT NULL DEFAULT 1"
                )
                db.execSQL(
                    "ALTER TABLE paired_devices ADD COLUMN isDeleted INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE paired_devices ADD COLUMN lastSyncedAtMillis INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS applied_sync_ops (opId TEXT NOT NULL PRIMARY KEY, appliedAtMillis INTEGER NOT NULL)"
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE paired_devices ADD COLUMN onlineWatchRequestId TEXT"
                )
                db.execSQL(
                    "ALTER TABLE paired_devices ADD COLUMN onlineWatchExpiresAtMillis INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `location_history` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `deviceId` TEXT NOT NULL,
                        `requestId` TEXT NOT NULL,
                        `latitude` REAL NOT NULL,
                        `longitude` REAL NOT NULL,
                        `accuracyMeters` REAL NOT NULL,
                        `satellitesUsed` INTEGER,
                        `stage` TEXT NOT NULL,
                        `fixTimestampMillis` INTEGER NOT NULL,
                        `isLiveSession` INTEGER NOT NULL DEFAULT 0,
                        `updatedAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_location_history_deviceId_updatedAtMillis` ON `location_history` (`deviceId`, `updatedAtMillis`)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_location_history_deviceId_requestId` ON `location_history` (`deviceId`, `requestId`)"
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE paired_devices ADD COLUMN role TEXT NOT NULL DEFAULT 'FAMILY'"
                )
                db.execSQL(
                    "ALTER TABLE paired_devices ADD COLUMN allowLocateMe INTEGER NOT NULL DEFAULT 1"
                )
                db.execSQL(
                    "ALTER TABLE paired_devices ADD COLUMN isBanned INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE paired_devices ADD COLUMN lastBlockedAttemptAtMillis INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE paired_devices ADD COLUMN blockedAttemptCount INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "UPDATE paired_devices SET allowLocateMe = 0 WHERE isDeleted = 1"
                )
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `location_request_log` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `requesterId` TEXT NOT NULL,
                        `requesterName` TEXT NOT NULL,
                        `requestKind` TEXT NOT NULL,
                        `outcome` TEXT NOT NULL,
                        `requestedAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_location_request_log_requestedAtMillis` ON `location_request_log` (`requestedAtMillis`)"
                )
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE paired_devices ADD COLUMN notifyOnRequest INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        fun getInstance(context: Context): TrovaliDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    TrovaliDatabase::class.java,
                    "trovali_devices.db"
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7
                    )
                    .build()
                    .also { instance = it }
            }
        }
    }
}
