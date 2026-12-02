package com.mrx.music.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mrx.music.db.dao.LocalLibraryDao
import com.mrx.music.db.entities.DownloadRecordEntity
import com.mrx.music.db.entities.FavoriteTrackEntity
import com.mrx.music.db.entities.ListeningHistoryEntity
import com.mrx.music.db.entities.ListeningProgressEntity
import com.mrx.music.db.entities.LocalTrackEntity
import com.mrx.music.db.entities.PlaylistEntity
import com.mrx.music.db.entities.PlaylistTrackCrossRef
import com.mrx.music.db.entities.SearchHistoryRecordEntity

/**
 * Local-first Room SQLite database storing personal MRX Music library metadata
 * (tracks, favorites, user playlists, track ordering, listening history,
 * playback progress, download records, and search history).
 *
 * Intentionally excludes user registration/login tables: MRX Music runs local-first
 * without mandatory accounts, and update safety is preserved with explicit
 * non-destructive migrations (never calling fallbackToDestructiveMigration).
 */
@Database(
    entities = [
        LocalTrackEntity::class,
        FavoriteTrackEntity::class,
        PlaylistEntity::class,
        PlaylistTrackCrossRef::class,
        ListeningHistoryEntity::class,
        ListeningProgressEntity::class,
        DownloadRecordEntity::class,
        SearchHistoryRecordEntity::class,
    ],
    version = MrxLocalDatabase.SCHEMA_VERSION,
    exportSchema = true,
)
abstract class MrxLocalDatabase : RoomDatabase() {

    abstract fun localLibraryDao(): LocalLibraryDao

    companion object {
        const val SCHEMA_VERSION = 1
        const val DATABASE_NAME = "mrx_local.db"

        /**
         * Registry of explicit forward schema migrations for APK updates.
         * Append additive Migration(N, N + 1) blocks here whenever SCHEMA_VERSION increases.
         */
        val ALL_MIGRATIONS: Array<Migration> = emptyArray()

        @Volatile
        private var instance: MrxLocalDatabase? = null

        private val foreignKeyCallback = object : Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                db.execSQL("PRAGMA foreign_keys=ON")
            }
        }

        fun getInstance(context: Context): MrxLocalDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    MrxLocalDatabase::class.java,
                    DATABASE_NAME,
                )
                    .addMigrations(*ALL_MIGRATIONS)
                    .addCallback(foreignKeyCallback)
                    .build()
                    .also { instance = it }
            }

        internal fun inMemory(context: Context): MrxLocalDatabase =
            Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                MrxLocalDatabase::class.java,
            )
                .addCallback(foreignKeyCallback)
                .build()
    }
}
