package com.synclyric.sync

import com.synclyric.protocol.TrackMetadata
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TrackSessionManagerTest {

    @Test
    fun `debounces rapid metadata changes within 200ms window`() = runTest {
        val manager = TrackSessionManager(
            scope = backgroundScope,
            debounceMs = 200L,
            monoTimeMs = { testScheduler.currentTime }
        )

        manager.onIncomingTrack(TrackMetadata(title = "晴天", artist = "旧歌手", durationMs = 269_000L))
        advanceTimeBy(100L)
        runCurrent()
        assertNull(manager.stableTrack.value)

        // Second burst arrives within 200ms -> resets debounce window
        manager.onIncomingTrack(TrackMetadata(title = "晴天", artist = "周杰伦", durationMs = 269_000L))
        advanceTimeBy(150L)
        runCurrent()
        assertNull(manager.stableTrack.value)

        advanceTimeBy(60L)
        runCurrent()
        assertEquals("周杰伦", manager.stableTrack.value?.artist)
        assertFalse(manager.bluetoothLyricsWarning.value)
    }

    @Test
    fun `detects domestic car bluetooth lyrics pollution when title changes repeatedly with same duration`() = runTest {
        val manager = TrackSessionManager(
            scope = backgroundScope,
            debounceMs = 200L,
            monoTimeMs = { testScheduler.currentTime }
        )

        val sameDuration = 240_000L
        manager.onIncomingTrack(TrackMetadata(title = "第一句歌词", artist = "周杰伦", durationMs = sameDuration))
        advanceTimeBy(250L)
        runCurrent()
        assertFalse(manager.bluetoothLyricsWarning.value)

        advanceTimeBy(2_000L)
        manager.onIncomingTrack(TrackMetadata(title = "第二句歌词", artist = "周杰伦", durationMs = sameDuration))
        advanceTimeBy(250L)
        runCurrent()
        assertFalse(manager.bluetoothLyricsWarning.value)

        advanceTimeBy(2_000L)
        manager.onIncomingTrack(TrackMetadata(title = "第三句歌词", artist = "周杰伦", durationMs = sameDuration))
        runCurrent()
        assertTrue(manager.bluetoothLyricsWarning.value)
        // When polluted, the fake lyric-title does not replace the stable track
        assertEquals("第二句歌词", manager.stableTrack.value?.title)
    }
}
