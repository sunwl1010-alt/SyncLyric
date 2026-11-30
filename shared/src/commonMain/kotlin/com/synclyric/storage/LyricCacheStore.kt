package com.synclyric.storage

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class CachedLyricEntry(
    val trackKey: String,
    val provider: String,
    val title: String,
    val artist: String,
    val rawLrc: String,
    val translatedLrc: String? = null,
    val offsetMs: Long = 0L,
    val isManualBinding: Boolean = false,
    val updatedAtEpochMs: Long = 0L
)

interface LyricCacheStore {
    suspend fun get(trackKey: String): CachedLyricEntry?
    suspend fun save(entry: CachedLyricEntry)
    suspend fun updateOffset(trackKey: String, offsetMs: Long)
    suspend fun delete(trackKey: String)
}

class InMemoryLyricCacheStore : LyricCacheStore {
    private val mutex = Mutex()
    private val map = mutableMapOf<String, CachedLyricEntry>()

    override suspend fun get(trackKey: String): CachedLyricEntry? = mutex.withLock {
        map[trackKey]
    }

    override suspend fun save(entry: CachedLyricEntry) = mutex.withLock {
        map[entry.trackKey] = entry
    }

    override suspend fun updateOffset(trackKey: String, offsetMs: Long) = mutex.withLock {
        val existing = map[trackKey] ?: return@withLock
        map[trackKey] = existing.copy(offsetMs = offsetMs)
    }

    override suspend fun delete(trackKey: String): Unit = mutex.withLock {
        map.remove(trackKey)
        Unit
    }
}
