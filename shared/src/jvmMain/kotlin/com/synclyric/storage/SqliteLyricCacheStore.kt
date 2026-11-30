package com.synclyric.storage

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

class SqliteLyricCacheStore(
    dbFile: File
) : LyricCacheStore {

    private val jdbcUrl: String

    init {
        dbFile.parentFile?.mkdirs()
        jdbcUrl = "jdbc:sqlite:${dbFile.absolutePath}"
        initSchema()
    }

    private fun openConnection(): Connection = DriverManager.getConnection(jdbcUrl)

    private fun initSchema() {
        openConnection().use { conn ->
            conn.createStatement().use { stmt ->
                stmt.executeUpdate(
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
        }
    }

    override suspend fun get(trackKey: String): CachedLyricEntry? = withContext(Dispatchers.IO) {
        openConnection().use { conn ->
            conn.prepareStatement(
                """
                SELECT track_key, provider, title, artist, raw_lrc, translated_lrc,
                       offset_ms, is_manual_binding, updated_at_ms
                FROM lyric_cache
                WHERE track_key = ?
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, trackKey)
                ps.executeQuery().use { rs ->
                    if (!rs.next()) return@withContext null
                    CachedLyricEntry(
                        trackKey = rs.getString("track_key"),
                        provider = rs.getString("provider"),
                        title = rs.getString("title"),
                        artist = rs.getString("artist"),
                        rawLrc = rs.getString("raw_lrc"),
                        translatedLrc = rs.getString("translated_lrc"),
                        offsetMs = rs.getLong("offset_ms"),
                        isManualBinding = rs.getInt("is_manual_binding") != 0,
                        updatedAtEpochMs = rs.getLong("updated_at_ms")
                    )
                }
            }
        }
    }

    override suspend fun save(entry: CachedLyricEntry): Unit = withContext(Dispatchers.IO) {
        openConnection().use { conn ->
            conn.prepareStatement(
                """
                INSERT INTO lyric_cache (
                    track_key, provider, title, artist, raw_lrc, translated_lrc,
                    offset_ms, is_manual_binding, updated_at_ms
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(track_key) DO UPDATE SET
                    provider = excluded.provider,
                    title = excluded.title,
                    artist = excluded.artist,
                    raw_lrc = excluded.raw_lrc,
                    translated_lrc = excluded.translated_lrc,
                    offset_ms = excluded.offset_ms,
                    is_manual_binding = excluded.is_manual_binding,
                    updated_at_ms = excluded.updated_at_ms
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, entry.trackKey)
                ps.setString(2, entry.provider)
                ps.setString(3, entry.title)
                ps.setString(4, entry.artist)
                ps.setString(5, entry.rawLrc)
                if (entry.translatedLrc != null) {
                    ps.setString(6, entry.translatedLrc)
                } else {
                    ps.setNull(6, java.sql.Types.VARCHAR)
                }
                ps.setLong(7, entry.offsetMs)
                ps.setInt(8, if (entry.isManualBinding) 1 else 0)
                ps.setLong(9, entry.updatedAtEpochMs)
                ps.executeUpdate()
            }
        }
    }

    override suspend fun updateOffset(trackKey: String, offsetMs: Long): Unit = withContext(Dispatchers.IO) {
        openConnection().use { conn ->
            conn.prepareStatement(
                "UPDATE lyric_cache SET offset_ms = ? WHERE track_key = ?"
            ).use { ps ->
                ps.setLong(1, offsetMs)
                ps.setString(2, trackKey)
                ps.executeUpdate()
            }
        }
    }

    override suspend fun delete(trackKey: String): Unit = withContext(Dispatchers.IO) {
        openConnection().use { conn ->
            conn.prepareStatement("DELETE FROM lyric_cache WHERE track_key = ?").use { ps ->
                ps.setString(1, trackKey)
                ps.executeUpdate()
            }
        }
    }
}
