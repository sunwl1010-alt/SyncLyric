package com.synclyric.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AndroidSqliteLyricCacheStore(
    context: Context,
    dbName: String = "synclyric_cache.db"
) : SQLiteOpenHelper(context.applicationContext, dbName, null, 1), LyricCacheStore {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS lyric_cache (
                track_key TEXT PRIMARY KEY,
                provider TEXT NOT NULL,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                raw_lrc TEXT NOT NULL,
                translated_lrc TEXT,
                offset_ms INTEGER NOT NULL DEFAULT 0,
                is_manual_binding INTEGER NOT NULL DEFAULT 0,
                updated_at_ms INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    override suspend fun get(trackKey: String): CachedLyricEntry? = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            """
            SELECT track_key, provider, title, artist, raw_lrc, translated_lrc,
                   offset_ms, is_manual_binding, updated_at_ms
            FROM lyric_cache
            WHERE track_key = ?
            """.trimIndent(),
            arrayOf(trackKey)
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@withContext null
            CachedLyricEntry(
                trackKey = cursor.getString(0),
                provider = cursor.getString(1),
                title = cursor.getString(2),
                artist = cursor.getString(3),
                rawLrc = cursor.getString(4),
                translatedLrc = if (cursor.isNull(5)) null else cursor.getString(5),
                offsetMs = cursor.getLong(6),
                isManualBinding = cursor.getInt(7) != 0,
                updatedAtEpochMs = cursor.getLong(8)
            )
        }
    }

    override suspend fun save(entry: CachedLyricEntry): Unit = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("track_key", entry.trackKey)
            put("provider", entry.provider)
            put("title", entry.title)
            put("artist", entry.artist)
            put("raw_lrc", entry.rawLrc)
            if (entry.translatedLrc != null) put("translated_lrc", entry.translatedLrc) else putNull("translated_lrc")
            put("offset_ms", entry.offsetMs)
            put("is_manual_binding", if (entry.isManualBinding) 1 else 0)
            put("updated_at_ms", entry.updatedAtEpochMs)
        }
        writableDatabase.insertWithOnConflict("lyric_cache", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override suspend fun updateOffset(trackKey: String, offsetMs: Long): Unit = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("offset_ms", offsetMs)
        }
        writableDatabase.update("lyric_cache", values, "track_key = ?", arrayOf(trackKey))
    }

    override suspend fun delete(trackKey: String): Unit = withContext(Dispatchers.IO) {
        writableDatabase.delete("lyric_cache", "track_key = ?", arrayOf(trackKey))
    }
}
