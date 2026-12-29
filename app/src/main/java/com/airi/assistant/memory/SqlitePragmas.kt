package com.airi.assistant.memory

import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Connection tuning shared by every Room database (journal mode is set on the builder).
 *
 * synchronous=NORMAL: in WAL mode this survives an app crash or process kill, but the
 * most recent commits can be lost on power failure or an OS crash.
 *
 * cache_size=-4000: about 4000 KiB of page cache.
 *
 * Both PRAGMAs are per-connection. onOpen runs on the writer connection only, so
 * WAL reader connections keep the platform defaults.
 */
internal object SqlitePragmas : RoomDatabase.Callback() {
    private const val TAG = "SqlitePragmas"

    override fun onOpen(db: SupportSQLiteDatabase) {
        super.onOpen(db)
        // Prepared-statement cache for every connection (100 is the platform maximum).
        runCatching { db.setMaxSqlCacheSize(SQLiteDatabase.MAX_SQL_CACHE_SIZE) }
            .onFailure { Log.w(TAG, "statement cache resize failed: ${it.message}") }
        listOf("PRAGMA synchronous = NORMAL", "PRAGMA cache_size = -4000").forEach { pragma ->
            // Tuning must never stop the database from opening.
            runCatching { db.execSQL(pragma) }
                .onFailure { Log.w(TAG, "$pragma failed: ${it.message}") }
        }
    }
}
