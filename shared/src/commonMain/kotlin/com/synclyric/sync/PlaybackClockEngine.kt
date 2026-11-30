package com.synclyric.sync

import com.synclyric.platform.currentMonoTimeMs
import com.synclyric.protocol.PlayStatus
import com.synclyric.protocol.PlaybackState

/**
 * Maintains locally extrapolated playback progress using a monotonic clock and
 * an anti-jitter deadband so small network/BLE delays do not cause lyric jumps.
 */
class PlaybackClockEngine(
    private val monoTimeMs: () -> Long = ::currentMonoTimeMs,
    private val deadbandMs: Long = DEFAULT_DEADBAND_MS
) {
    private var status: PlayStatus = PlayStatus.STOPPED
    private var anchorPosMs: Long = 0L
    private var anchorMonoMs: Long = monoTimeMs()
    private var playbackRate: Float = 1.0f
    private var durationMs: Long = 0L
    private var userOffsetMs: Long = 0L

    @Synchronized
    fun resetForTrack(durationMs: Long = 0L, userOffsetMs: Long = 0L) {
        this.durationMs = durationMs.coerceAtLeast(0L)
        this.userOffsetMs = userOffsetMs
        this.anchorPosMs = 0L
        this.anchorMonoMs = monoTimeMs()
        this.status = PlayStatus.STOPPED
        this.playbackRate = 1.0f
    }

    @Synchronized
    fun setDuration(durationMs: Long) {
        this.durationMs = durationMs.coerceAtLeast(0L)
    }

    @Synchronized
    fun setUserOffset(offsetMs: Long) {
        this.userOffsetMs = offsetMs
    }

    @Synchronized
    fun getUserOffset(): Long = userOffsetMs

    @Synchronized
    fun getStatus(): PlayStatus = status

    @Synchronized
    fun updateState(state: PlaybackState) {
        val now = monoTimeMs()
        val capturedAt = if (state.capturedAtMonoMs > 0L) state.capturedAtMonoMs else now
        val sanitizedRate = if (state.playbackRate > 0f) state.playbackRate else 1.0f
        val incomingPos = clampPosition(state.positionMs)

        val isSteadyPlaying = status == PlayStatus.PLAYING &&
            state.status == PlayStatus.PLAYING &&
            playbackRate == sanitizedRate

        if (isSteadyPlaying) {
            val predicted = rawPositionAt(now)
            val delta = kotlin.math.abs(incomingPos - predicted)
            if (delta <= deadbandMs) {
                return
            }
        }

        status = state.status
        playbackRate = sanitizedRate
        anchorPosMs = incomingPos
        anchorMonoMs = capturedAt
    }

    @Synchronized
    fun currentPositionMs(includeOffset: Boolean = true): Long {
        val now = monoTimeMs()
        val base = rawPositionAt(now)
        val raw = if (includeOffset) base + userOffsetMs else base
        return raw.coerceAtLeast(0L)
    }

    private fun rawPositionAt(nowMonoMs: Long): Long {
        val elapsed = if (status == PlayStatus.PLAYING) {
            ((nowMonoMs - anchorMonoMs).coerceAtLeast(0L) * playbackRate).toLong()
        } else {
            0L
        }
        return clampPosition(anchorPosMs + elapsed)
    }

    private fun clampPosition(pos: Long): Long {
        val nonNegative = pos.coerceAtLeast(0L)
        return if (durationMs > 0L) nonNegative.coerceAtMost(durationMs) else nonNegative
    }

    companion object {
        const val DEFAULT_DEADBAND_MS = 350L
    }
}
