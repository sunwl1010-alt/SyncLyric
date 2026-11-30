package com.synclyric.sync

import com.synclyric.protocol.PlayStatus
import com.synclyric.protocol.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackClockEngineTest {

    @Test
    fun `extrapolates playing position and ignores jitter within 350ms deadband`() {
        var now = 1_000L
        val engine = PlaybackClockEngine(monoTimeMs = { now }, deadbandMs = 350L)
        engine.resetForTrack(durationMs = 200_000L, userOffsetMs = 0L)

        engine.updateState(PlaybackState(PlayStatus.PLAYING, positionMs = 10_000L, playbackRate = 1.0f, capturedAtMonoMs = 1_000L))

        now = 3_000L
        assertEquals(12_000L, engine.currentPositionMs())

        // Incoming state has 250ms jitter (11_750 vs 12_000) -> ignored
        engine.updateState(PlaybackState(PlayStatus.PLAYING, positionMs = 11_750L, playbackRate = 1.0f, capturedAtMonoMs = 3_000L))
        assertEquals(12_000L, engine.currentPositionMs())

        // Incoming seek jumps by 5_000ms (> 350ms) -> snaps immediately
        engine.updateState(PlaybackState(PlayStatus.PLAYING, positionMs = 17_000L, playbackRate = 1.0f, capturedAtMonoMs = 3_000L))
        assertEquals(17_000L, engine.currentPositionMs())

        now = 4_000L
        assertEquals(18_000L, engine.currentPositionMs())
    }

    @Test
    fun `stops advancing when paused and applies user offset`() {
        var now = 1_000L
        val engine = PlaybackClockEngine(monoTimeMs = { now })
        engine.resetForTrack(durationMs = 100_000L, userOffsetMs = 500L)

        engine.updateState(PlaybackState(PlayStatus.PLAYING, positionMs = 10_000L, capturedAtMonoMs = 1_000L))
        now = 2_000L
        assertEquals(11_500L, engine.currentPositionMs(includeOffset = true))
        assertEquals(11_000L, engine.currentPositionMs(includeOffset = false))

        engine.updateState(PlaybackState(PlayStatus.PAUSED, positionMs = 11_000L, capturedAtMonoMs = 2_000L))
        now = 10_000L
        assertEquals(11_500L, engine.currentPositionMs(includeOffset = true))
    }

    @Test
    fun `setDuration updates track bound without wiping active playback state`() {
        var now = 1_000L
        val engine = PlaybackClockEngine(monoTimeMs = { now })
        engine.updateState(PlaybackState(PlayStatus.PLAYING, positionMs = 26_000L, capturedAtMonoMs = 1_000L))

        engine.setDuration(269_000L)
        engine.setUserOffset(0L)

        now = 2_000L
        assertEquals(PlayStatus.PLAYING, engine.getStatus())
        assertEquals(27_000L, engine.currentPositionMs())
    }
}
