package com.synclyric.desktop.transport

import com.synclyric.platform.currentMonoTimeMs
import com.synclyric.protocol.LyricFetchRequest
import com.synclyric.protocol.LyricPayload
import com.synclyric.protocol.PlayStatus
import com.synclyric.protocol.PlaybackState
import com.synclyric.protocol.RemoteCommand
import com.synclyric.protocol.TrackMetadata
import com.synclyric.protocol.WireJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

enum class BleDeviceKind {
    ANDROID_SYNCLYRIC,
    IOS_AMS,
    IOS_CLASSIC,
    PAIRED_BLE,
    UNKNOWN;

    companion object {
        fun fromWire(value: String): BleDeviceKind = when (value.trim().lowercase()) {
            "android_synclyric" -> ANDROID_SYNCLYRIC
            "ios_ams" -> IOS_AMS
            "ios_classic" -> IOS_CLASSIC
            "paired_ble" -> PAIRED_BLE
            else -> UNKNOWN
        }
    }
}

data class BleDiscoveredDevice(
    val address: String,
    val name: String,
    val rssi: Int = 0,
    val paired: Boolean = false,
    val kind: BleDeviceKind = BleDeviceKind.UNKNOWN
)

data class BleConnectionSnapshot(
    val connected: Boolean = false,
    val deviceName: String = "",
    val address: String = "",
    val kind: BleDeviceKind = BleDeviceKind.UNKNOWN,
    val mtu: Int = 23
)

data class BleBridgeUiState(
    val sidecarRunning: Boolean = false,
    val adapterAvailable: Boolean = false,
    val adapterName: String = "",
    val adapterMessage: String = "正在初始化蓝牙桥接...",
    val isScanning: Boolean = false,
    val discoveredDevices: List<BleDiscoveredDevice> = emptyList(),
    val connectedDevice: BleDiscoveredDevice? = null,
    val connectedKind: BleDeviceKind = BleDeviceKind.UNKNOWN,
    val negotiatedMtu: Int = 23,
    val statusMessage: String = "",
    val lastError: String = ""
)

@Serializable
private data class BleSidecarEvent(
    val type: String = "",
    val adapterAvailable: Boolean = false,
    val adapterName: String = "",
    val message: String = "",
    val scanning: Boolean = false,
    val address: String = "",
    val name: String = "",
    val rssi: Int = 0,
    val paired: Boolean = false,
    val kind: String = "",
    val mtu: Int = 23,
    val reason: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val sourcePackage: String = "",
    val status: String = "",
    val positionMs: Long = 0L,
    val rate: Float = 1.0f,
    val requestId: String = "",
    val trackKey: String = "",
    val provider: String = "",
    val lrcContent: String = "",
    val translatedLrcContent: String? = null,
    val command: String = "",
    val ok: Boolean = false
)

class BleSidecarTransport(
    private val scope: CoroutineScope,
    private val onTrackReceived: (TrackMetadata) -> Unit,
    private val onStateReceived: (PlaybackState) -> Unit,
    private val onConnectionChanged: (BleConnectionSnapshot) -> Unit = {},
    private val autoReconnectAddressProvider: () -> String = { "" },
    private val autoReconnectEnabledProvider: () -> Boolean = { true },
    private val executableOverride: File? = null,
    private val extraArgs: List<String> = emptyList(),
    private val autoRestartOnCrash: Boolean = true
) {
    private val _bridgeState = MutableStateFlow(BleBridgeUiState())
    val bridgeState: StateFlow<BleBridgeUiState> = _bridgeState.asStateFlow()

    private val running = AtomicBoolean(false)
    private val writeLock = Any()
    private val processRef = AtomicReference<Process?>(null)
    private var stdinWriter: BufferedWriter? = null

    private var supervisorJob: Job? = null
    private var reconnectJob: Job? = null

    private val pendingLyrics = ConcurrentHashMap<String, CompletableDeferred<LyricPayload>>()
    private val pendingRemoteAcks = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private var readySignal: CompletableDeferred<BleBridgeUiState>? = null

    @Volatile
    private var manualDisconnect = false

    @Volatile
    private var lastTargetAddress = ""

    @Volatile
    private var lastTargetName = ""

    @Volatile
    private var attemptedStartupReconnect = false

    fun start() {
        if (!running.compareAndSet(false, true)) return
        attemptedStartupReconnect = false
        supervisorJob = scope.launch(Dispatchers.IO) {
            var backoffMs = 1_000L
            while (isActive && running.get()) {
                val exe = locateBridgeExecutable()
                if (exe == null) {
                    _bridgeState.update {
                        it.copy(
                            sidecarRunning = false,
                            adapterAvailable = false,
                            adapterMessage = "未找到 win-ble-bridge.exe（纯蓝牙模块未部署）"
                        )
                    }
                    break
                }

                val exitedCleanly = runSingleSidecarSession(exe)
                if (!running.get() || !autoRestartOnCrash) break
                if (exitedCleanly) {
                    backoffMs = 1_000L
                }
                _bridgeState.update {
                    it.copy(
                        sidecarRunning = false,
                        isScanning = false,
                        statusMessage = "蓝牙桥接进程异常退出，${backoffMs / 1000}s 后自动重启..."
                    )
                }
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(15_000L)
            }
        }
    }

    suspend fun awaitReady(timeoutMs: Long = 5_000L): BleBridgeUiState? {
        val current = _bridgeState.value
        if (current.sidecarRunning && current.adapterMessage != "正在初始化蓝牙桥接...") {
            return current
        }
        val deferred = CompletableDeferred<BleBridgeUiState>()
        readySignal = deferred
        return withTimeoutOrNull(timeoutMs) { deferred.await() }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        reconnectJob?.cancel()
        reconnectJob = null
        supervisorJob?.cancel()
        supervisorJob = null

        pendingLyrics.values.forEach { it.cancel() }
        pendingLyrics.clear()
        pendingRemoteAcks.values.forEach { it.complete(false) }
        pendingRemoteAcks.clear()

        sendRawJson(buildJsonObject { put("cmd", "shutdown") }.toString())
        val proc = processRef.getAndSet(null)
        synchronized(writeLock) {
            runCatching { stdinWriter?.close() }
            stdinWriter = null
        }
        if (proc != null) {
            runCatching {
                if (!proc.waitFor(600, TimeUnit.MILLISECONDS)) {
                    proc.destroyForcibly()
                }
            }
        }
        _bridgeState.value = BleBridgeUiState(adapterMessage = "蓝牙桥接已停止")
        onConnectionChanged(BleConnectionSnapshot())
    }

    fun startScan() {
        _bridgeState.update { it.copy(discoveredDevices = emptyList(), lastError = "") }
        sendRawJson(buildJsonObject { put("cmd", "scan") }.toString())
    }

    fun stopScan() {
        sendRawJson(buildJsonObject { put("cmd", "stop_scan") }.toString())
    }

    fun connect(address: String, fallbackName: String = "") {
        if (address.isBlank()) return
        reconnectJob?.cancel()
        reconnectJob = null
        manualDisconnect = false
        lastTargetAddress = address
        if (fallbackName.isNotBlank()) {
            lastTargetName = fallbackName
        }
        _bridgeState.update {
            it.copy(
                lastError = "",
                statusMessage = "正在连接 ${fallbackName.ifBlank { address }}..."
            )
        }
        sendRawJson(
            buildJsonObject {
                put("cmd", "connect")
                put("address", address)
            }.toString()
        )
    }

    fun disconnect() {
        reconnectJob?.cancel()
        reconnectJob = null
        manualDisconnect = true
        sendRawJson(buildJsonObject { put("cmd", "disconnect") }.toString())
    }

    suspend fun sendCommand(command: RemoteCommand): Boolean {
        val state = _bridgeState.value
        if (!state.sidecarRunning || state.connectedDevice == null) return false
        val key = command.name
        val deferred = CompletableDeferred<Boolean>()
        pendingRemoteAcks[key] = deferred
        val written = sendRawJson(
            buildJsonObject {
                put("cmd", "remote")
                put("command", command.name)
            }.toString()
        )
        if (!written) {
            pendingRemoteAcks.remove(key)
            return false
        }
        return withTimeoutOrNull(2_000L) { deferred.await() } ?: false
    }

    suspend fun requestLyricsFromPhone(
        request: LyricFetchRequest,
        timeoutMs: Long = 10_000L
    ): LyricPayload? {
        val state = _bridgeState.value
        if (!state.sidecarRunning || state.connectedDevice == null) return null
        if (state.connectedKind != BleDeviceKind.ANDROID_SYNCLYRIC) {
            return null
        }

        val deferred = CompletableDeferred<LyricPayload>()
        pendingLyrics[request.requestId] = deferred
        return try {
            val sent = sendRawJson(
                buildJsonObject {
                    put("cmd", "lyric_req")
                    put("requestId", request.requestId)
                    put("trackKey", request.trackKey)
                    put("title", request.title)
                    put("artist", request.artist)
                    put("durationMs", request.durationMs)
                }.toString()
            )
            if (!sent) return null
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } finally {
            pendingLyrics.remove(request.requestId)
        }
    }

    fun locateBridgeExecutable(): File? {
        if (executableOverride != null && executableOverride.isFile) {
            return executableOverride
        }
        val composeResourceDir = System.getProperty("compose.application.resources.dir")
        val candidates = buildList {
            if (!composeResourceDir.isNullOrBlank()) {
                add(File(composeResourceDir, "win-ble-bridge.exe"))
            }
            add(File("win-ble-bridge.exe"))
            add(File("app/resources/win-ble-bridge.exe"))
            add(File("win-ble-bridge/bin/win-ble-bridge.exe"))
            add(File("../win-ble-bridge/bin/win-ble-bridge.exe"))
            add(File("desktopApp/build/generated-app-resources/windows/win-ble-bridge.exe"))
        }
        return candidates.firstOrNull { it.isFile }
    }

    private fun runSingleSidecarSession(exe: File): Boolean {
        val cmd = listOf(exe.absolutePath) + extraArgs
        val process = runCatching {
            ProcessBuilder(cmd)
                .redirectErrorStream(false)
                .start()
        }.getOrElse { err ->
            _bridgeState.update {
                it.copy(
                    sidecarRunning = false,
                    lastError = "启动蓝牙桥接失败：${err.message}"
                )
            }
            return false
        }

        processRef.set(process)
        synchronized(writeLock) {
            stdinWriter = BufferedWriter(OutputStreamWriter(process.outputStream, StandardCharsets.UTF_8))
        }
        _bridgeState.update { it.copy(sidecarRunning = true) }

        val stderrReader = Thread({
            runCatching {
                BufferedReader(InputStreamReader(process.errorStream, StandardCharsets.UTF_8)).use { errIn ->
                    while (errIn.readLine() != null) {
                        // Drain stderr to prevent buffer stall
                    }
                }
            }
        }, "win-ble-bridge-stderr").apply {
            isDaemon = true
            start()
        }

        try {
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                while (running.get()) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) continue
                    handleStdoutLine(line)
                }
            }
        } catch (_: Throwable) {
        } finally {
            synchronized(writeLock) {
                runCatching { stdinWriter?.close() }
                stdinWriter = null
            }
            processRef.compareAndSet(process, null)
            val exitCode = runCatching { process.waitFor() }.getOrDefault(-1)
            stderrReader.interrupt()
            pendingRemoteAcks.values.forEach { it.complete(false) }
            pendingRemoteAcks.clear()
            pendingLyrics.values.forEach { it.cancel() }
            pendingLyrics.clear()
            if (_bridgeState.value.connectedDevice != null) {
                _bridgeState.update {
                    it.copy(
                        sidecarRunning = false,
                        isScanning = false,
                        connectedDevice = null,
                        connectedKind = BleDeviceKind.UNKNOWN
                    )
                }
                onConnectionChanged(BleConnectionSnapshot())
            }
            return exitCode == 0
        }
    }

    private fun handleStdoutLine(line: String) {
        val ev = runCatching { WireJson.decodeFromString<BleSidecarEvent>(line) }.getOrNull() ?: return
        when (ev.type.lowercase()) {
            "ready" -> {
                _bridgeState.update {
                    val updated = it.copy(
                        sidecarRunning = true,
                        adapterAvailable = ev.adapterAvailable,
                        adapterName = ev.adapterName,
                        adapterMessage = ev.message
                    )
                    updated
                }
                readySignal?.complete(_bridgeState.value)
                readySignal = null

                if (ev.adapterAvailable &&
                    !attemptedStartupReconnect &&
                    _bridgeState.value.connectedDevice == null &&
                    autoReconnectEnabledProvider()
                ) {
                    val addr = autoReconnectAddressProvider().trim()
                    if (addr.isNotBlank()) {
                        attemptedStartupReconnect = true
                        connect(addr)
                    }
                }
            }

            "scan_state" -> {
                _bridgeState.update {
                    it.copy(
                        isScanning = ev.scanning,
                        statusMessage = ev.message
                    )
                }
            }

            "device" -> {
                if (ev.address.isBlank()) return
                val dev = BleDiscoveredDevice(
                    address = ev.address,
                    name = ev.name.ifBlank { "BLE-${ev.address}" },
                    rssi = ev.rssi,
                    paired = ev.paired,
                    kind = BleDeviceKind.fromWire(ev.kind)
                )
                _bridgeState.update { state ->
                    val existing = state.discoveredDevices.toMutableList()
                    val idx = existing.indexOfFirst { it.address.equals(dev.address, ignoreCase = true) }
                    if (idx >= 0) {
                        val old = existing[idx]
                        existing[idx] = dev.copy(
                            kind = if (dev.kind != BleDeviceKind.UNKNOWN) dev.kind else old.kind,
                            paired = dev.paired || old.paired
                        )
                    } else {
                        existing.add(dev)
                    }
                    existing.sortWith(
                        compareBy<BleDiscoveredDevice>(
                            {
                                when (it.kind) {
                                    BleDeviceKind.ANDROID_SYNCLYRIC -> 0
                                    BleDeviceKind.IOS_AMS -> 1
                                    BleDeviceKind.IOS_CLASSIC -> 2
                                    BleDeviceKind.PAIRED_BLE -> 3
                                    BleDeviceKind.UNKNOWN -> 4
                                }
                            },
                            { -it.rssi }
                        )
                    )
                    state.copy(discoveredDevices = existing)
                }
            }

            "connected" -> {
                reconnectJob?.cancel()
                reconnectJob = null
                val kind = BleDeviceKind.fromWire(ev.kind)
                val device = BleDiscoveredDevice(
                    address = ev.address,
                    name = ev.name.ifBlank { lastTargetName.ifBlank { ev.address } },
                    rssi = 0,
                    paired = kind == BleDeviceKind.IOS_AMS,
                    kind = kind
                )
                lastTargetAddress = ev.address
                lastTargetName = device.name
                val mtu = ev.mtu.coerceAtLeast(23)
                _bridgeState.update {
                    it.copy(
                        isScanning = false,
                        connectedDevice = device,
                        connectedKind = kind,
                        negotiatedMtu = mtu,
                        lastError = "",
                        statusMessage = "已连接 ${device.name} (MTU $mtu)"
                    )
                }
                onConnectionChanged(
                    BleConnectionSnapshot(
                        connected = true,
                        deviceName = device.name,
                        address = device.address,
                        kind = kind,
                        mtu = mtu
                    )
                )
            }

            "disconnected" -> {
                val droppedUnexpectedly = !manualDisconnect && ev.reason != "reconnecting" && ev.reason != "shutdown"
                _bridgeState.update {
                    it.copy(
                        connectedDevice = null,
                        connectedKind = BleDeviceKind.UNKNOWN,
                        statusMessage = if (droppedUnexpectedly) "蓝牙连接已断开" else "已断开蓝牙连接"
                    )
                }
                onConnectionChanged(BleConnectionSnapshot())
                if (droppedUnexpectedly && autoReconnectEnabledProvider()) {
                    val addr = ev.address.ifBlank { lastTargetAddress }
                    if (addr.isNotBlank()) {
                        scheduleAutoReconnect(addr)
                    }
                }
            }

            "connect_failed" -> {
                _bridgeState.update {
                    it.copy(
                        connectedDevice = null,
                        connectedKind = BleDeviceKind.UNKNOWN,
                        lastError = ev.message,
                        statusMessage = "连接失败"
                    )
                }
                onConnectionChanged(BleConnectionSnapshot())
            }

            "track" -> {
                if (ev.title.isNotBlank() || ev.artist.isNotBlank()) {
                    onTrackReceived(
                        TrackMetadata(
                            title = ev.title,
                            artist = ev.artist,
                            album = ev.album,
                            durationMs = ev.durationMs,
                            sourcePackage = ev.sourcePackage
                        )
                    )
                }
            }

            "state" -> {
                val playStatus = runCatching { PlayStatus.valueOf(ev.status.uppercase()) }
                    .getOrDefault(PlayStatus.STOPPED)
                onStateReceived(
                    PlaybackState(
                        status = playStatus,
                        positionMs = ev.positionMs.coerceAtLeast(0L),
                        playbackRate = ev.rate.takeIf { it.isFinite() && it >= 0f } ?: 1.0f,
                        capturedAtMonoMs = currentMonoTimeMs()
                    )
                )
            }

            "lyric_res" -> {
                val deferred = pendingLyrics.remove(ev.requestId) ?: return
                deferred.complete(
                    LyricPayload(
                        requestId = ev.requestId,
                        trackKey = ev.trackKey,
                        provider = ev.provider,
                        lrcContent = ev.lrcContent,
                        translatedLrcContent = ev.translatedLrcContent
                    )
                )
            }

            "remote_ack" -> {
                pendingRemoteAcks.remove(ev.command)?.complete(ev.ok)
            }

            "error" -> {
                if (ev.message.isNotBlank()) {
                    _bridgeState.update { it.copy(lastError = ev.message) }
                }
            }
        }
    }

    private fun scheduleAutoReconnect(address: String) {
        reconnectJob?.cancel()
        reconnectJob = scope.launch(Dispatchers.IO) {
            var backoffMs = 3_000L
            repeat(5) { attempt ->
                delay(backoffMs)
                if (!isActive || !running.get() || manualDisconnect || !autoReconnectEnabledProvider()) return@launch
                if (_bridgeState.value.connectedDevice != null) return@launch
                _bridgeState.update {
                    it.copy(statusMessage = "正在自动重连蓝牙设备（第 ${attempt + 1} 次）...")
                }
                sendRawJson(
                    buildJsonObject {
                        put("cmd", "connect")
                        put("address", address)
                    }.toString()
                )
                delay(4_000L)
                if (_bridgeState.value.connectedDevice != null) return@launch
                backoffMs = (backoffMs * 2).coerceAtMost(15_000L)
            }
        }
    }

    private fun sendRawJson(jsonLine: String): Boolean {
        synchronized(writeLock) {
            val writer = stdinWriter ?: return false
            return runCatching {
                writer.write(jsonLine)
                writer.newLine()
                writer.flush()
                true
            }.getOrDefault(false)
        }
    }
}
