package com.synclyric.storage

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SqliteLyricCacheStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `persists, updates offset, and deletes cached lyrics in sqlite`() = runTest {
        val dbFile = tempFolder.newFile("test_cache.db")
        val store = SqliteLyricCacheStore(dbFile)

        val key = "晴天|周杰伦|269"
        assertNull(store.get(key))

        store.save(
            CachedLyricEntry(
                trackKey = key,
                provider = "netease",
                title = "晴天",
                artist = "周杰伦",
                rawLrc = "[00:01.00]Line",
                translatedLrc = "[00:01.00]Trans",
                offsetMs = 200L,
                isManualBinding = true,
                updatedAtEpochMs = 123456L
            )
        )

        val loaded = store.get(key)
        assertNotNull(loaded)
        assertEquals("netease", loaded?.provider)
        assertEquals(200L, loaded?.offsetMs)
        assertEquals(true, loaded?.isManualBinding)

        store.updateOffset(key, -400L)
        assertEquals(-400L, store.get(key)?.offsetMs)

        store.delete(key)
        assertNull(store.get(key))
    }
}
