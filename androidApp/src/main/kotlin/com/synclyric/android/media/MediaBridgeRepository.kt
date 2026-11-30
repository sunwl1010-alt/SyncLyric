package com.synclyric.android.media

import com.synclyric.protocol.PlaybackState
import com.synclyric.protocol.RemoteCommand
import com.synclyric.protocol.TrackMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SyncServiceUiStatus(
    val running: Boolean = false,
    val connected: Boolean = false,
    val statusText: String = "未连接"
)

object MediaBridgeRepository {
    private val _currentTrack = MutableStateFlow<TrackMetadata?>(null)
    val currentTrack: StateFlow<TrackMetadata?> = _currentTrack.asStateFlow()

    private val _currentState = MutableStateFlow<PlaybackState?>(null)
    val currentState: StateFlow<PlaybackState?> = _currentState.asStateFlow()

    private val _listenerBound = MutableStateFlow(false)
    val listenerBound: StateFlow<Boolean> = _listenerBound.asStateFlow()

    private val _syncStatus = MutableStateFlow(SyncServiceUiStatus())
    val syncStatus: StateFlow<SyncServiceUiStatus> = _syncStatus.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    @Volatile
    private var commandExecutor: ((RemoteCommand) -> Unit)? = null

    fun setListenerBound(bound: Boolean) {
        _listenerBound.value = bound
    }

    fun updateMedia(track: TrackMetadata?, state: PlaybackState?) {
        if (track != null) {
            _currentTrack.value = track
        }
        if (state != null) {
            _currentState.value = state
        }
    }

    fun clearMedia() {
        _currentTrack.value = null
        _currentState.value = null
    }

    fun registerCommandExecutor(executor: ((RemoteCommand) -> Unit)?) {
        commandExecutor = executor
    }

    fun dispatchRemoteCommand(command: RemoteCommand) {
        commandExecutor?.invoke(command)
        appendLog("执行控播指令: $command")
    }

    fun updateSyncStatus(running: Boolean, connected: Boolean, text: String) {
        _syncStatus.value = SyncServiceUiStatus(running = running, connected = connected, statusText = text)
    }

    fun appendLog(message: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        _logs.update { current ->
            (listOf("[$ts] $message") + current).take(30)
        }
    }
}
