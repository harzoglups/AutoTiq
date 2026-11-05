package com.cussou.autotiq.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.cussou.autotiq.data.local.dao.EventLogDao
import com.cussou.autotiq.data.local.dao.MapPointDao
import com.cussou.autotiq.data.local.dao.ProximityStateDao
import com.cussou.autotiq.data.local.entity.EventLogEntity
import com.cussou.autotiq.data.local.entity.MapPointEntity
import com.cussou.autotiq.data.local.entity.ProximityStateEntity

@Database(
    entities = [MapPointEntity::class, ProximityStateEntity::class, EventLogEntity::class],
    version = 6,
    exportSchema = false
)
abstract class AutoTiqDatabase : RoomDatabase() {
    abstract fun mapPointDao(): MapPointDao
    abstract fun proximityStateDao(): ProximityStateDao
    abstract fun eventLogDao(): EventLogDao
    
    companion object {
        @Volatile
        private var INSTANCE: AutoTiqDatabase? = null
        
        /**
         * Returns a singleton instance of the database.
         * This is used by BroadcastReceivers that can't use Hilt injection.
         * The Hilt-provided instance will also use this singleton.
         */
        fun getInstance(context: Context): AutoTiqDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AutoTiqDatabase::class.java,
                    "autotiq_database"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // SQLite doesn't support changing column nullability directly
        // We need to recreate the table
        
        // 1. Create new table with updated schema
        db.execSQL("""
            CREATE TABLE map_points_new (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                name TEXT NOT NULL DEFAULT '',
                startHour INTEGER NOT NULL DEFAULT 0,
                endHour INTEGER NOT NULL DEFAULT 23,
                createdAt INTEGER NOT NULL
            )
        """.trimIndent())
        
        // 2. Copy data from old table, converting null names to empty strings
        db.execSQL("""
            INSERT INTO map_points_new (id, latitude, longitude, name, startHour, endHour, createdAt)
            SELECT id, latitude, longitude, COALESCE(name, ''), 0, 23, createdAt
            FROM map_points
        """.trimIndent())
        
        // 3. Drop old table
        db.execSQL("DROP TABLE map_points")
        
        // 4. Rename new table to original name
        db.execSQL("ALTER TABLE map_points_new RENAME TO map_points")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Add minute fields to map_points table
        db.execSQL("ALTER TABLE map_points ADD COLUMN startMinute INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE map_points ADD COLUMN endMinute INTEGER NOT NULL DEFAULT 59")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Diagnostic event journal
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS event_log (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                timestamp INTEGER NOT NULL,
                type TEXT NOT NULL,
                message TEXT NOT NULL
            )
        """.trimIndent())
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // The journal became opt-in (off by default): drop what earlier versions recorded unasked
        db.execSQL("DELETE FROM event_log")
        // Entries are now pruned by age
        db.execSQL("CREATE INDEX IF NOT EXISTS index_event_log_timestamp ON event_log (timestamp)")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Time of the last alert per zone, for the anti-bounce delay
        db.execSQL("ALTER TABLE proximity_states ADD COLUMN lastAlertAt INTEGER NOT NULL DEFAULT 0")
    }
}
