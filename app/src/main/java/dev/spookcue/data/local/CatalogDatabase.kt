package dev.spookcue.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

// Schema v8 adds audioTimeScale and audioSyncSig for calibrated piecewise/scale sync alignment.
@Database(
    entities = [MovieEntity::class, MovieFtsEntity::class],
    version = 8,
    exportSchema = false
)
abstract class CatalogDatabase : RoomDatabase() {
    abstract fun movieDao(): MovieDao

    companion object {
        const val DATABASE_NAME = "spookcue_catalog.db"
    }
}
