package com.synclyric.sync

import com.synclyric.platform.currentMonoTimeMs
import com.synclyric.protocol.TrackMetadata
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Stabilizes rapid track-change bursts via a 200ms debounce window and detects
 * domestic music apps' "car Bluetooth lyrics" polluting the track title field.
 */
class TrackSessionManager(
    private val scope: CoroutineScope,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val monoTimeMs: () -> Long = ::currentMonoTimeMs,
    private val pollutionWindowMs: Long = POLLUTION_WINDOW_MS,
    private val pollutionThreshold: Int = POLLUTION_THRESHOLD
) {
    private val _stableTrack = MutableStateFlow<TrackMetadata?>(null)
    val stableTrack: StateFlow<TrackMetadata?> = _stableTrack.asStateFlow()

    private val _bluetoothLyricsWarning = MutableStateFlow(false)
    val bluetoothLyricsWarning: StateFlow<Boolean> = _bluetoothLyricsWarning.asStateFlow()

    private var pendingJob: Job? = null
    private var lastRawTrack: TrackMetadata? = null

    private var trackedDurationMs: Long = -1L
    private val recentTitleEvents = ArrayDeque<Pair<Long, String>>()

    fun onIncomingTrack(track: TrackMetadata?) {
        pendingJob?.cancel()
        if (track == null || track.title.isBlank()) {
            lastRawTrack = null
            trackedDurationMs = -1L
            recentTitleEvents.clear()
            _bluetoothLyricsWarning.value = false
            _stableTrack.value = null
            return
        }

        if (track == lastRawTrack && _stableTrack.value == track) {
            return
        }
        lastRawTrack = track

        val isPolluted = evaluateBluetoothLyricsPollution(track)
        if (isPolluted) {
            _bluetoothLyricsWarning.value = true
            return
        }

        if (debounceMs <= 0L) {
            _stableTrack.value = track
            return
        }

        pendingJob = scope.launch {
            delay(debounceMs)
            _stableTrack.value = track
        }
    }

    fun dismissBluetoothLyricsWarning() {
        _bluetoothLyricsWarning.value = false
        recentTitleEvents.clear()
    }

    private fun evaluateBluetoothLyricsPollution(track: TrackMetadata): Boolean {
        val now = monoTimeMs()
        if (track.durationMs <= 0L) {
            trackedDurationMs = -1L
            recentTitleEvents.clear()
            _bluetoothLyricsWarning.value = false
            return false
        }

        if (track.durationMs != trackedDurationMs) {
            trackedDurationMs = track.durationMs
            recentTitleEvents.clear()
            _bluetoothLyricsWarning.value = false
        }

        recentTitleEvents.addLast(now to track.title)
        while (recentTitleEvents.isNotEmpty() && now - recentTitleEvents.first().first > pollutionWindowMs) {
            recentTitleEvents.removeFirst()
        }

        val distinctTitles = recentTitleEvents.map { it.second }.distinct().size
        return distinctTitles >= pollutionThreshold
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 200L
        const val POLLUTION_WINDOW_MS = 15_000L
        const val POLLUTION_THRESHOLD = 3
    }
}
