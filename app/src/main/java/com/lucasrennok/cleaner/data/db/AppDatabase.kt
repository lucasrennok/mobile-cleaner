package com.lucasrennok.cleaner.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "error_logs", indices = [Index(value = ["createdAt"])])
data class ErrorLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ptMessage: String,
    val rawTrace: String,
    val createdAt: Long
)

@Entity(
    tableName = "notifications",
    indices = [
        Index(value = ["createdAt"]),
        Index(value = ["category", "targetRoute", "createdAt"])
    ]
)
data class NotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String,
    val title: String,
    val message: String,
    val targetRoute: String,
    val createdAt: Long
)

/** Arquivo que o usuário pediu para vigiar. O código é o SHA-256 do dia em que entrou na lista. */
@Entity(tableName = "integrity_files")
data class IntegrityEntity(
    @PrimaryKey val path: String,
    val sha256: String,
    val sizeBytes: Long,
    val addedAt: Long,
    val checkedAt: Long,
    val status: String
)

@Dao
interface CleanerDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertErrorLog(entity: ErrorLogEntity): Long

    @Query("SELECT * FROM error_logs ORDER BY createdAt DESC LIMIT :limit")
    suspend fun selectRecentErrorLogs(limit: Int = 500): List<ErrorLogEntity>

    @Query("SELECT * FROM error_logs WHERE createdAt < :cutoffMillis ORDER BY createdAt DESC")
    suspend fun selectErrorLogsOlderThan(cutoffMillis: Long): List<ErrorLogEntity>

    @Query("DELETE FROM error_logs WHERE createdAt < :cutoffMillis")
    suspend fun deleteErrorLogsOlderThan(cutoffMillis: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNotification(entity: NotificationEntity): Long

    @Query("SELECT * FROM notifications ORDER BY createdAt DESC LIMIT :limit")
    suspend fun selectRecentNotifications(limit: Int = 200): List<NotificationEntity>

    @Query(
        """
        SELECT COUNT(*) FROM notifications
        WHERE category = :category
          AND targetRoute = :targetRoute
          AND createdAt >= :sinceMillis
          AND title = :title
          AND message = :message
        """
    )
    suspend fun countRecentDuplicateNotifications(
        category: String,
        targetRoute: String,
        title: String,
        message: String,
        sinceMillis: Long
    ): Int

    @Query("SELECT * FROM notifications WHERE createdAt < :cutoffMillis ORDER BY createdAt DESC")
    suspend fun selectNotificationsOlderThan(cutoffMillis: Long): List<NotificationEntity>

    @Query("DELETE FROM notifications WHERE createdAt < :cutoffMillis")
    suspend fun deleteNotificationsOlderThan(cutoffMillis: Long): Int

    @Query("SELECT * FROM integrity_files ORDER BY path")
    suspend fun selectIntegrityFiles(): List<IntegrityEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIntegrityFile(entity: IntegrityEntity)

    @Query("DELETE FROM integrity_files WHERE path = :path")
    suspend fun deleteIntegrityFile(path: String)
}

@Database(entities = [ErrorLogEntity::class, NotificationEntity::class, IntegrityEntity::class], version = 3, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun cleanerDao(): CleanerDao

    companion object {
        const val DB_NAME = "app_data.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_error_logs_createdAt` ON `error_logs` (`createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notifications_createdAt` ON `notifications` (`createdAt`)")
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_notifications_category_targetRoute_createdAt`
                    ON `notifications` (`category`, `targetRoute`, `createdAt`)
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `integrity_files` (
                        `path` TEXT NOT NULL, `sha256` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL,
                        `addedAt` INTEGER NOT NULL, `checkedAt` INTEGER NOT NULL, `status` TEXT NOT NULL,
                        PRIMARY KEY(`path`)
                    )
                    """.trimIndent()
                )
            }
        }

        fun open(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, DB_NAME)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()
    }
}
