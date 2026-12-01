package com.synclyric.desktop.transport

import com.synclyric.protocol.LyricFetchRequest
import com.synclyric.protocol.LyricPayload
import com.synclyric.protocol.PlaybackState
import com.synclyric.protocol.RemoteCommand
import com.synclyric.protocol.TrackMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ActiveTransportKind {
    NONE,
    USB,
    WIFI,
    BLE_ANDROID,
    BLE_IOS
}

data class UnifiedConnectionInfo(
    val isConnected: Boolean = false,
    val activeKind: ActiveTransportKind = ActiveTransportKind.NONE,
    val clientName: String = "",
    val transportLabel: String = "",
    val boundPort: Int = 18421,
    val lanIp: String = "127.0.0.1",
    val wsConnected: Boolean = false,
    val bleConnected: Boolean = false,
    val standbyLabel: String = ""
)

/**
 * Coordinates desktop WebSocket (USB / Wi-Fi) and BLE Sidecar (Android GATT / iOS AMS)
 * channels with priority selection (USB > Wi-Fi > BLE) and zero-gap automatic failover.
 */
class TransportCoordinator(
    private val wsSendCommand: suspend (RemoteCommand) -> Boolean,
    private val bleSendCommand: suspend (RemoteCommand) -> Boolean,
    private val wsRequestLyrics: suspend (LyricFetchRequest) -> LyricPayload?,
    private val bleRequestLyrics: suspend (LyricFetchRequest) -> LyricPayload?,
    private val onActiveTrack: (TrackMetadata) -> Unit,
    private val onActiveState: (PlaybackState) -> Unit
) {
    private val lock = Any()
    private val deliveryLock = Any()

    private var wsInfo = ServerConnectionInfo()
    private var bleInfo = BleConnectionSnapshot()

    private var lastWsTrack: TrackMetadata? = null
    private var lastWsState: PlaybackState? = null
    private var lastBleTrack: TrackMetadata? = null
    private var lastBleState: PlaybackState? = null

    private val _connectionInfo = MutableStateFlow(UnifiedConnectionInfo())
    val connectionInfo: StateFlow<UnifiedConnectionInfo> = _connectionInfo.asStateFlow()

    fun onWsConnectionChanged(info: ServerConnectionInfo) {
        val activeKindChanged = synchronized(lock) {
            val oldKind = _connectionInfo.value.activeKind
            wsInfo = info
            if (!info.isConnected) {
                lastWsTrack = null
                lastWsState = null
            }
            val updated = recomputeConnectionLocked()
            _connectionInfo.value = updated
            updated.activeKind != oldKind
        }
        if (activeKindChanged) {
            deliverLatestActiveSnapshot()
        }
    }

    fun onBleConnectionChanged(info: BleConnectionSnapshot) {
        val activeKindChanged = synchronized(lock) {
            val oldKind = _connectionInfo.value.activeKind
            bleInfo = info
            if (!info.connected) {
                lastBleTrack = null
                lastBleState = null
            }
            val updated = recomputeConnectionLocked()
            _connectionInfo.value = updated
            updated.activeKind != oldKind
        }
        if (activeKindChanged) {
            deliverLatestActiveSnapshot()
        }
    }

    fun onWsTrack(track: TrackMetadata) {
        synchronized(deliveryLock) {
            val forward = synchronized(lock) {
                lastWsTrack = track
                val active = _connectionInfo.value.activeKind
                active == ActiveTransportKind.USB || active == ActiveTransportKind.WIFI
            }
            if (forward) onActiveTrack(track)
        }
    }

    fun onWsState(state: PlaybackState) {
        synchronized(deliveryLock) {
            val forward = synchronized(lock) {
                lastWsState = state
                val active = _connectionInfo.value.activeKind
                active == ActiveTransportKind.USB || active == ActiveTransportKind.WIFI
            }
            if (forward) onActiveState(state)
        }
    }

    fun onBleTrack(track: TrackMetadata) {
        synchronized(deliveryLock) {
            val forward = synchronized(lock) {
                lastBleTrack = track
                val active = _connectionInfo.value.activeKind
                active == ActiveTransportKind.BLE_ANDROID || active == ActiveTransportKind.BLE_IOS
            }
            if (forward) onActiveTrack(track)
        }
    }

    fun onBleState(state: PlaybackState) {
        synchronized(deliveryLock) {
            val forward = synchronized(lock) {
                lastBleState = state
                val active = _connectionInfo.value.activeKind
                active == ActiveTransportKind.BLE_ANDROID || active == ActiveTransportKind.BLE_IOS
            }
            if (forward) onActiveState(state)
        }
    }

    private fun deliverLatestActiveSnapshot() {
        synchronized(deliveryLock) {
            val (track, state) = synchronized(lock) {
                currentReplayForKindLocked(_connectionInfo.value.activeKind)
            }
            track?.let(onActiveTrack)
            state?.let(onActiveState)
        }
    }

    suspend fun sendCommand(command: RemoteCommand): Boolean {
        val (active, wsReady, bleReady) = synchronized(lock) {
            Triple(_connectionInfo.value.activeKind, wsInfo.isConnected, bleInfo.connected)
        }
        return when (active) {
            ActiveTransportKind.USB, ActiveTransportKind.WIFI -> {
                if (wsSendCommand(command)) true else (bleReady && bleSendCommand(command))
            }
            ActiveTransportKind.BLE_ANDROID, ActiveTransportKind.BLE_IOS -> {
                if (bleSendCommand(command)) true else (wsReady && wsSendCommand(command))
            }
            ActiveTransportKind.NONE -> false
        }
    }

    suspend fun requestLyricsFromPhone(request: LyricFetchRequest): LyricPayload? {
        val (active, wsReady, bleAndroidReady) = synchronized(lock) {
            val activeKind = _connectionInfo.value.activeKind
            val canBleLyric = bleInfo.connected && bleInfo.kind == BleDeviceKind.ANDROID_SYNCLYRIC
            Triple(activeKind, wsInfo.isConnected, canBleLyric)
        }
        return when (active) {
            ActiveTransportKind.USB, ActiveTransportKind.WIFI -> {
                val primary = wsRequestLyrics(request)
                if (primary != null && primary.lrcContent.isNotBlank()) {
                    primary
                } else if (bleAndroidReady) {
                    bleRequestLyrics(request) ?: primary
                } else {
                    primary
                }
            }
            ActiveTransportKind.BLE_ANDROID -> {
                val primary = bleRequestLyrics(request)
                if (primary != null && primary.lrcContent.isNotBlank()) {
                    primary
                } else if (wsReady) {
                    wsRequestLyrics(request) ?: primary
                } else {
                    primary
                }
            }
            ActiveTransportKind.BLE_IOS -> {
                if (wsReady) wsRequestLyrics(request) else null
            }
            ActiveTransportKind.NONE -> null
        }
    }

    private fun currentReplayForKindLocked(kind: ActiveTransportKind): Pair<TrackMetadata?, PlaybackState?> = when (kind) {
        ActiveTransportKind.USB, ActiveTransportKind.WIFI -> lastWsTrack to lastWsState
        ActiveTransportKind.BLE_ANDROID, ActiveTransportKind.BLE_IOS -> lastBleTrack to lastBleState
        ActiveTransportKind.NONE -> null to null
    }

    private fun recomputeConnectionLocked(): UnifiedConnectionInfo {
        val wsKind = when {
            !wsInfo.isConnected -> ActiveTransportKind.NONE
            wsInfo.transportLabel.startsWith("USB", ignoreCase = true) -> ActiveTransportKind.USB
            else -> ActiveTransportKind.WIFI
        }
        val bleKind = when {
            !bleInfo.connected -> ActiveTransportKind.NONE
            bleInfo.kind == BleDeviceKind.IOS_AMS -> ActiveTransportKind.BLE_IOS
            else -> ActiveTransportKind.BLE_ANDROID
        }

        val activeKind = if (wsKind != ActiveTransportKind.NONE) wsKind else bleKind

        return when (activeKind) {
            ActiveTransportKind.USB, ActiveTransportKind.WIFI -> {
                val standby = if (bleKind != ActiveTransportKind.NONE) {
                    val label = if (bleKind == ActiveTransportKind.BLE_IOS) "iOS AMS" else "BLE GATT"
                    "备用通道：$label"
                } else {
                    ""
                }
                UnifiedConnectionInfo(
                    isConnected = true,
                    activeKind = activeKind,
                    clientName = wsInfo.clientName,
                    transportLabel = wsInfo.transportLabel,
                    boundPort = wsInfo.boundPort,
                    lanIp = wsInfo.lanIp,
                    wsConnected = true,
                    bleConnected = bleInfo.connected,
                    standbyLabel = standby
                )
            }

            ActiveTransportKind.BLE_ANDROID, ActiveTransportKind.BLE_IOS -> {
                val bleLabel = if (activeKind == ActiveTransportKind.BLE_IOS) {
                    "蓝牙 iOS AMS"
                } else {
                    "蓝牙 BLE GATT (MTU ${bleInfo.mtu})"
                }
                UnifiedConnectionInfo(
                    isConnected = true,
                    activeKind = activeKind,
                    clientName = bleInfo.deviceName.ifBlank { bleInfo.address },
                    transportLabel = bleLabel,
                    boundPort = wsInfo.boundPort,
                    lanIp = wsInfo.lanIp,
                    wsConnected = false,
                    bleConnected = true,
                    standbyLabel = ""
                )
            }

            ActiveTransportKind.NONE -> UnifiedConnectionInfo(
                isConnected = false,
                activeKind = ActiveTransportKind.NONE,
                boundPort = wsInfo.boundPort,
                lanIp = wsInfo.lanIp
            )
        }
    }
}
