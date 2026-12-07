package com.synclyric.desktop.state

import com.synclyric.desktop.config.DesktopSettings
import com.synclyric.desktop.config.DesktopSettingsStore
import com.synclyric.desktop.config.HotKeyAction
import com.synclyric.desktop.config.HotKeySettings
import com.synclyric.desktop.config.OverlayAppearance
import com.synclyric.desktop.lyrics.LocalFolderLrcReader
import com.synclyric.desktop.transport.AdbReverseHelper
import com.synclyric.desktop.transport.BleBridgeUiState
import com.synclyric.desktop.transport.BleDiscoveredDevice
import com.synclyric.desktop.transport.BleSidecarTransport
import com.synclyric.desktop.transport.TransportCoordinator
import com.synclyric.desktop.transport.UnifiedConnectionInfo
import com.synclyric.desktop.transport.WsPlaybackServer
import com.synclyric.desktop.win32.GlobalHotKeyManager
import com.synclyric.desktop.win32.Win32AutoStart
import com.synclyric.desktop.win32.Win32WindowHelper
import com.synclyric.lyrics.CircuitBreaker
import com.synclyric.lyrics.LrcParser
import com.synclyric.lyrics.LyricAggregator
import com.synclyric.lyrics.MobileLyricFetcher
import com.synclyric.lyrics.ParsedLyrics
import com.synclyric.lyrics.ProviderCircuitState
import com.synclyric.lyrics.ScoredCandidate
import com.synclyric.lyrics.providers.LrcLibProvider
import com.synclyric.lyrics.providers.LyricCandidate
import com.synclyric.lyrics.providers.NeteaseLyricProvider
import com.synclyric.lyrics.providers.QQMusicLyricProvider
import com.synclyric.platform.createDefaultHttpClient
import com.synclyric.platform.currentMonoTimeMs
import com.synclyric.protocol.LyricDisplayMode
import com.synclyric.protocol.LyricFetchMode
import com.synclyric.protocol.PlayStatus
import com.synclyric.protocol.PlaybackState
import com.synclyric.protocol.RemoteCommand
import com.synclyric.protocol.TrackMetadata
import com.synclyric.storage.SqliteLyricCacheStore
import com.synclyric.sync.PlaybackClockEngine
import com.synclyric.sync.TrackSessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class DesktopUiState(
    val settings: DesktopSettings = DesktopSettings(),
    val connection: UnifiedConnectionInfo = UnifiedConnectionInfo(),
    val bleState: BleBridgeUiState = BleBridgeUiState(),
    val panelOpen: Boolean = false,
    val currentTrack: TrackMetadata? = null,
    val playStatus: PlayStatus = PlayStatus.STOPPED,
    val positionMs: Long = 0L,
    val parsedLyrics: ParsedLyrics? = null,
    val activeLineIndex: Int = -1,
    val sourceTier: String = "none",
    val offsetMs: Long = 0L,
    val isSearchingLyrics: Boolean = false,
    val bluetoothLyricsWarning: Boolean = false,
    val manualCandidates: List<ScoredCandidate> = emptyList(),
    val isManualSearching: Boolean = false,
    val circuitStates: List<ProviderCircuitState> = emptyList(),
    val adbStatusMessage: String = "",
    val hotkeyStatusMessage: String = "",
    val unavailableHotKeys: Set<HotKeyAction> = emptySet(),
    val autoStartAvailable: Boolean = false,
    val autoStartEnabled: Boolean = false,
    val isDemoMode: Boolean = false,
    val activationNonce: Long = 0L
) {
    val pairingQrPayload: String
        get() = "synclyric://${connection.lanIp}:${connection.boundPort}?token=${settings.pairingToken}"

    fun activeHotKeyLabel(action: HotKeyAction): String? =
        settings.hotKeys.binding(action).takeIf {
            settings.hotKeys.enabled && it.enabled && action !in unavailableHotKeys && hotkeyStatusMessage.isEmpty()
        }?.chord?.label
}

class DesktopAppController(
    private val settingsStore: DesktopSettingsStore = DesktopSettingsStore()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val httpClient = createDefaultHttpClient()
    private val cacheStore = SqliteLyricCacheStore(settingsStore.cacheDbFile)
    private val circuitBreaker = CircuitBreaker()

    private val initialSettings = clampSettingsBounds(settingsStore.load())
    private val _uiState = MutableStateFlow(DesktopUiState(settings = initialSettings))
    val uiState: StateFlow<DesktopUiState> = _uiState.asStateFlow()

    private val clockEngine = PlaybackClockEngine()
    private val sessionManager = TrackSessionManager(scope)

    private lateinit var wsServer: WsPlaybackServer
    private lateinit var bleSidecar: BleSidecarTransport
    private lateinit var transportCoordinator: TransportCoordinator
    private lateinit var aggregator: LyricAggregator
    private var hotKeyManager: GlobalHotKeyManager? = null

    private var lyricLoadJob: Job? = null
    private var demoJob: Job? = null

    fun start() {
        transportCoordinator = TransportCoordinator(
            wsSendCommand = { cmd -> wsServer.sendCommand(cmd) },
            bleSendCommand = { cmd -> bleSidecar.sendCommand(cmd) },
            wsRequestLyrics = { req -> wsServer.requestLyricsFromPhone(req) },
            bleRequestLyrics = { req -> bleSidecar.requestLyricsFromPhone(req) },
            onActiveTrack = { track ->
                if (!_uiState.value.isDemoMode) {
                    sessionManager.onIncomingTrack(track)
                }
            },
            onActiveState = { state ->
                if (!_uiState.value.isDemoMode) {
                    clockEngine.updateState(state)
                    syncPositionSnapshot()
                }
            }
        )

        wsServer = WsPlaybackServer(
            scope = scope,
            portProvider = { _uiState.value.settings.serverPort },
            pairingTokenProvider = { _uiState.value.settings.pairingToken },
            onTrackReceived = { track -> transportCoordinator.onWsTrack(track) },
            onStateReceived = { state -> transportCoordinator.onWsState(state) },
            onActivateRequested = { openControlPanel() },
            onConnectionChanged = { conn -> transportCoordinator.onWsConnectionChanged(conn) }
        )

        bleSidecar = BleSidecarTransport(
            scope = scope,
            onTrackReceived = { track -> transportCoordinator.onBleTrack(track) },
            onStateReceived = { state -> transportCoordinator.onBleState(state) },
            onConnectionChanged = { snapshot ->
                transportCoordinator.onBleConnectionChanged(snapshot)
                if (snapshot.connected && snapshot.address.isNotBlank()) {
                    updateSettings {
                        it.copy(
                            lastBleDeviceAddress = snapshot.address,
                            lastBleDeviceName = snapshot.deviceName.ifBlank { it.lastBleDeviceName }
                        )
                    }
                }
            },
            autoReconnectAddressProvider = { _uiState.value.settings.lastBleDeviceAddress },
            autoReconnectEnabledProvider = { _uiState.value.settings.bleAutoReconnect }
        )

        aggregator = LyricAggregator(
            primaryProviders = listOf(
                NeteaseLyricProvider(httpClient),
                QQMusicLyricProvider(httpClient)
            ),
            fallbackProviders = listOf(LrcLibProvider(httpClient)),
            cacheStore = cacheStore,
            circuitBreaker = circuitBreaker,
            localLrcReader = LocalFolderLrcReader { _uiState.value.settings.offlineLrcDir },
            mobileFetcher = MobileLyricFetcher { req ->
                transportCoordinator.requestLyricsFromPhone(req)
            }
        )

        scope.launch {
            wsServer.start()
        }
        if (_uiState.value.settings.bleEnabled) {
            bleSidecar.start()
        }
        scope.launch {
            transportCoordinator.connectionInfo.collect { conn ->
                _uiState.update { it.copy(connection = conn) }
            }
        }
        scope.launch {
            bleSidecar.bridgeState.collect { ble ->
                _uiState.update { it.copy(bleState = ble) }
            }
        }
        scope.launch {
            sessionManager.stableTrack.collect { track ->
                onStableTrackChanged(track)
            }
        }
        scope.launch {
            sessionManager.bluetoothLyricsWarning.collect { warning ->
                _uiState.update { it.copy(bluetoothLyricsWarning = warning) }
            }
        }

        // Smooth 30fps+ clock extrapolation ticker
        scope.launch {
            while (isActive) {
                delay(33L)
                if (clockEngine.getStatus() == PlayStatus.PLAYING) {
                    syncPositionSnapshot()
                }
            }
        }

        // Periodically refresh circuit breaker countdowns when panel is open
        scope.launch {
            while (isActive) {
                delay(1_000L)
                if (_uiState.value.panelOpen) {
                    _uiState.update { it.copy(circuitStates = aggregator.circuitSnapshot()) }
                }
            }
        }

        val manager = GlobalHotKeyManager { action ->
            when (action) {
                HotKeyAction.TOGGLE_VISIBILITY -> toggleOverlayVisibility()
                HotKeyAction.TOGGLE_LOCK -> toggleOverlayLock()
                HotKeyAction.PLAY_PAUSE -> sendRemoteCommand(RemoteCommand.TOGGLE_PLAY_PAUSE)
                HotKeyAction.PREVIOUS -> sendRemoteCommand(RemoteCommand.PREVIOUS)
                HotKeyAction.NEXT -> sendRemoteCommand(RemoteCommand.NEXT)
                HotKeyAction.VOLUME_UP -> sendRemoteCommand(RemoteCommand.VOLUME_UP)
                HotKeyAction.VOLUME_DOWN -> sendRemoteCommand(RemoteCommand.VOLUME_DOWN)
            }
        }
        hotKeyManager = manager
        val hotKeys = manager.start(_uiState.value.settings.hotKeys)
        _uiState.update {
            it.copy(
                hotkeyStatusMessage = hotKeys.error.orEmpty(),
                unavailableHotKeys = hotKeys.unavailable,
                autoStartAvailable = Win32AutoStart.available,
                autoStartEnabled = Win32AutoStart.isEnabled(),
                circuitStates = aggregator.circuitSnapshot()
            )
        }
    }

    fun shutdown() {
        hotKeyManager?.stop()
        if (::bleSidecar.isInitialized) {
            bleSidecar.stop()
        }
        if (::wsServer.isInitialized) {
            wsServer.stop()
        }
        httpClient.close()
        scope.cancel()
    }

    fun startBleScan() {
        if (!::bleSidecar.isInitialized) return
        if (!_uiState.value.settings.bleEnabled) {
            updateSettings { it.copy(bleEnabled = true) }
            bleSidecar.start()
        }
        bleSidecar.startScan()
    }

    fun stopBleScan() {
        if (::bleSidecar.isInitialized) {
            bleSidecar.stopScan()
        }
    }

    fun connectBleDevice(device: BleDiscoveredDevice) {
        if (::bleSidecar.isInitialized) {
            bleSidecar.connect(device.address, device.name)
        }
    }

    fun disconnectBleDevice() {
        if (::bleSidecar.isInitialized) {
            bleSidecar.disconnect()
        }
    }

    fun setBleAutoReconnect(enabled: Boolean) {
        updateSettings { it.copy(bleAutoReconnect = enabled) }
    }

    fun setBleEnabled(enabled: Boolean) {
        updateSettings { it.copy(bleEnabled = enabled) }
        if (!::bleSidecar.isInitialized) return
        if (enabled) bleSidecar.start() else bleSidecar.stop()
    }

    fun openControlPanel() {
        val circuits = if (::aggregator.isInitialized) aggregator.circuitSnapshot() else emptyList()
        _uiState.update {
            it.copy(
                panelOpen = true,
                circuitStates = circuits,
                activationNonce = it.activationNonce + 1L
            )
        }
    }

    fun closeControlPanel() {
        _uiState.update { it.copy(panelOpen = false) }
    }

    fun toggleOverlayVisibility() {
        updateSettings { it.copy(overlayVisible = !it.overlayVisible) }
    }

    fun toggleOverlayLock() {
        updateSettings { it.copy(overlayLocked = !it.overlayLocked) }
    }

    fun updateHotKeys(settings: HotKeySettings): String? {
        val result = hotKeyManager?.update(settings) ?: return "全局热键服务尚未就绪"
        result.error?.let { return it }
        updateSettings { it.copy(hotKeys = settings) }
        _uiState.update { it.copy(hotkeyStatusMessage = "", unavailableHotKeys = result.unavailable) }
        return null
    }

    fun updateOverlayPosition(x: Int, y: Int) {
        val settings = _uiState.value.settings
        val layout = settings.overlayAppearance.layout
        val (clampedX, clampedY) = Win32WindowHelper.clampToVisibleMonitor(
            x, y, layout.widthDp(settings.overlayWidth), layout.heightDp
        )
        updateSettings { it.copy(overlayX = clampedX, overlayY = clampedY) }
    }

    fun updateOverlayAppearance(appearance: OverlayAppearance) {
        updateSettings { settings ->
            val updated = settings.copy(overlayAppearance = appearance.copy(outlineDp = appearance.outlineDp.coerceIn(0f, 4f)))
            if (settings.overlayAppearance.layout == appearance.layout) updated else clampSettingsBounds(updated)
        }
    }

    fun updateAutoStart(enabled: Boolean): String? =
        Win32AutoStart.setEnabled(enabled).fold(
            onSuccess = {
                _uiState.update { it.copy(autoStartEnabled = enabled) }
                null
            },
            onFailure = { "无法更新开机自启，请检查当前 Windows 用户的权限。" }
        )

    fun updateFontSize(fontSizeSp: Float) {
        updateSettings { it.copy(fontSizeSp = fontSizeSp.coerceIn(16f, 40f)) }
    }

    fun updateDisplayMode(mode: LyricDisplayMode) {
        updateSettings { it.copy(displayMode = mode) }
    }

    fun updateFetchMode(mode: LyricFetchMode) {
        updateSettings { it.copy(fetchMode = mode) }
    }

    fun updateOfflineLrcDir(dir: String) {
        updateSettings { it.copy(offlineLrcDir = dir) }
    }

    fun regeneratePairingPin() {
        updateSettings { it.copy(pairingToken = DesktopSettings.generateDefaultPin()) }
    }

    fun dismissBluetoothWarning() {
        sessionManager.dismissBluetoothLyricsWarning()
    }

    fun sendRemoteCommand(command: RemoteCommand) {
        if (_uiState.value.isDemoMode) {
            when (command) {
                RemoteCommand.TOGGLE_PLAY_PAUSE -> {
                    val next = if (clockEngine.getStatus() == PlayStatus.PLAYING) PlayStatus.PAUSED else PlayStatus.PLAYING
                    clockEngine.updateState(PlaybackState(next, clockEngine.currentPositionMs(includeOffset = false), 1f, currentMonoTimeMs()))
                    syncPositionSnapshot()
                }
                RemoteCommand.PLAY -> {
                    clockEngine.updateState(PlaybackState(PlayStatus.PLAYING, clockEngine.currentPositionMs(includeOffset = false), 1f, currentMonoTimeMs()))
                    syncPositionSnapshot()
                }
                RemoteCommand.PAUSE -> {
                    clockEngine.updateState(PlaybackState(PlayStatus.PAUSED, clockEngine.currentPositionMs(includeOffset = false), 1f, currentMonoTimeMs()))
                    syncPositionSnapshot()
                }
                else -> Unit
            }
            return
        }
        scope.launch {
            if (::transportCoordinator.isInitialized) {
                transportCoordinator.sendCommand(command)
            }
        }
    }

    fun adjustOffset(deltaMs: Long) {
        val newOffset = _uiState.value.offsetMs + deltaMs
        clockEngine.setUserOffset(newOffset)
        _uiState.update { it.copy(offsetMs = newOffset) }
        syncPositionSnapshot()

        val track = _uiState.value.currentTrack ?: return
        scope.launch {
            aggregator.updateOffset(track, newOffset)
        }
    }

    fun resetOffset() {
        val current = _uiState.value.offsetMs
        if (current != 0L) adjustOffset(-current)
    }

    fun searchManualLyrics(keyword: String) {
        scope.launch {
            _uiState.update { it.copy(isManualSearching = true) }
            val candidates = aggregator.searchManualCandidates(keyword, _uiState.value.currentTrack)
            _uiState.update {
                it.copy(
                    isManualSearching = false,
                    manualCandidates = candidates,
                    circuitStates = aggregator.circuitSnapshot()
                )
            }
        }
    }

    fun bindManualCandidate(candidate: LyricCandidate) {
        val track = _uiState.value.currentTrack ?: return
        scope.launch {
            _uiState.update { it.copy(isSearchingLyrics = true) }
            val result = aggregator.bindManualCandidate(track, candidate, _uiState.value.offsetMs)
            if (result != null) {
                _uiState.update {
                    it.copy(
                        parsedLyrics = result.lyrics,
                        sourceTier = result.sourceTier,
                        isSearchingLyrics = false
                    )
                }
                syncPositionSnapshot()
            } else {
                _uiState.update { it.copy(isSearchingLyrics = false) }
            }
        }
    }

    fun resetCircuitBreakers() {
        circuitBreaker.resetAll()
        _uiState.update { it.copy(circuitStates = aggregator.circuitSnapshot()) }
        _uiState.value.currentTrack?.let { reloadCurrentTrackLyrics(it) }
    }

    fun setupAdbReverse() {
        scope.launch {
            _uiState.update { it.copy(adbStatusMessage = "正在检测 USB 设备并执行 adb reverse...") }
            val res = AdbReverseHelper.setupReverse(_uiState.value.settings.serverPort)
            _uiState.update { it.copy(adbStatusMessage = res.message) }
        }
    }

    fun toggleDemoTrack() {
        if (_uiState.value.isDemoMode) {
            demoJob?.cancel()
            demoJob = null
            _uiState.update { it.copy(isDemoMode = false) }
            sessionManager.onIncomingTrack(null)
            return
        }

        _uiState.update { it.copy(isDemoMode = true) }
        val demoTrack = TrackMetadata(
            title = "晴天",
            artist = "周杰伦",
            album = "叶惠美",
            durationMs = 269_000L,
            sourcePackage = "demo"
        )
        sessionManager.onIncomingTrack(demoTrack)
        clockEngine.resetForTrack(demoTrack.durationMs)
        clockEngine.updateState(PlaybackState(PlayStatus.PLAYING, positionMs = 26_000L, playbackRate = 1.0f, capturedAtMonoMs = currentMonoTimeMs()))
        syncPositionSnapshot()
    }

    private fun onStableTrackChanged(track: TrackMetadata?) {
        lyricLoadJob?.cancel()
        if (track == null) {
            clockEngine.resetForTrack()
            _uiState.update {
                it.copy(
                    currentTrack = null,
                    parsedLyrics = null,
                    activeLineIndex = -1,
                    sourceTier = "none",
                    offsetMs = 0L,
                    isSearchingLyrics = false,
                    manualCandidates = emptyList()
                )
            }
            return
        }

        // Clear previous track lyrics immediately to avoid displaying stale lines
        // without wiping concurrent PLAYING state received during the debounce window
        clockEngine.setDuration(track.durationMs)
        clockEngine.setUserOffset(0L)
        _uiState.update {
            it.copy(
                currentTrack = track,
                parsedLyrics = null,
                activeLineIndex = -1,
                sourceTier = "searching",
                offsetMs = 0L,
                isSearchingLyrics = true,
                manualCandidates = emptyList()
            )
        }
        reloadCurrentTrackLyrics(track)
    }

    private fun reloadCurrentTrackLyrics(track: TrackMetadata) {
        lyricLoadJob?.cancel()
        lyricLoadJob = scope.launch {
            val res = aggregator.resolve(track, _uiState.value.settings.fetchMode)
            clockEngine.setUserOffset(res.offsetMs)
            _uiState.update {
                it.copy(
                    parsedLyrics = res.lyrics,
                    offsetMs = res.offsetMs,
                    sourceTier = res.sourceTier,
                    isSearchingLyrics = false,
                    circuitStates = aggregator.circuitSnapshot()
                )
            }
            syncPositionSnapshot()
        }
    }

    private fun syncPositionSnapshot() {
        val pos = clockEngine.currentPositionMs(includeOffset = true)
        val status = clockEngine.getStatus()
        val lines = _uiState.value.parsedLyrics?.lines.orEmpty()
        val activeIdx = LrcParser.findActiveLineIndex(lines, pos)
        _uiState.update { state ->
            if (state.positionMs == pos && state.playStatus == status && state.activeLineIndex == activeIdx) {
                state
            } else {
                state.copy(
                    positionMs = pos,
                    playStatus = status,
                    activeLineIndex = activeIdx
                )
            }
        }
    }

    @Synchronized
    private fun updateSettings(transform: (DesktopSettings) -> DesktopSettings) {
        val updated = transform(_uiState.value.settings)
        _uiState.update { it.copy(settings = updated) }
        settingsStore.save(updated)
    }

    private fun clampSettingsBounds(settings: DesktopSettings): DesktopSettings {
        val layout = settings.overlayAppearance.layout
        val (cx, cy) = Win32WindowHelper.clampToVisibleMonitor(
            settings.overlayX,
            settings.overlayY,
            layout.widthDp(settings.overlayWidth),
            layout.heightDp
        )
        return if (cx == settings.overlayX && cy == settings.overlayY) {
            settings
        } else {
            settings.copy(overlayX = cx, overlayY = cy)
        }
    }
}
