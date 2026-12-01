package com.synclyric.android.transport

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.synclyric.android.media.MediaBridgeRepository
import com.synclyric.lyrics.CircuitBreaker
import com.synclyric.lyrics.LyricAggregator
import com.synclyric.lyrics.providers.LrcLibProvider
import com.synclyric.lyrics.providers.NeteaseLyricProvider
import com.synclyric.lyrics.providers.QQMusicLyricProvider
import com.synclyric.platform.createDefaultHttpClient
import com.synclyric.protocol.BleChunkCodec
import com.synclyric.protocol.BleChunkReassembler
import com.synclyric.protocol.BleNotificationAckTracker
import com.synclyric.protocol.BlePlaybackStateCodec
import com.synclyric.protocol.BleRemoteCommandCodec
import com.synclyric.protocol.BleUuids
import com.synclyric.protocol.PlayStatus
import com.synclyric.protocol.PlaybackState
import com.synclyric.protocol.TrackMetadata
import com.synclyric.storage.AndroidSqliteLyricCacheStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@SuppressLint("MissingPermission")
class BleGattServerTransport(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private data class NotifyItem(
        val device: BluetoothDevice,
        val characteristic: BluetoothGattCharacteristic,
        val payload: ByteArray
    )

    private data class PendingAdvertisingConfig(
        val advertiser: BluetoothLeAdvertiser,
        val settings: AdvertiseSettings,
        val data: AdvertiseData,
        val scanResponse: AdvertiseData,
        val callback: AdvertiseCallback,
        val started: AtomicBoolean = AtomicBoolean(false)
    )

    private val httpClient = createDefaultHttpClient()
    private val aggregator = LyricAggregator(
        primaryProviders = listOf(
            NeteaseLyricProvider(httpClient),
            QQMusicLyricProvider(httpClient)
        ),
        fallbackProviders = listOf(LrcLibProvider(httpClient)),
        cacheStore = AndroidSqliteLyricCacheStore(context),
        circuitBreaker = CircuitBreaker()
    )

    private val connectedDevices = ConcurrentHashMap<String, BluetoothDevice>()
    private val deviceMtus = ConcurrentHashMap<String, Int>()
    private val subscriptions = ConcurrentHashMap<UUID, ConcurrentHashMap<String, BluetoothDevice>>()
    private val lyricReqReassemblers = ConcurrentHashMap<String, BleChunkReassembler>()

    private val stateSeq = AtomicInteger(1)
    private val transferIdGen = AtomicInteger(1)
    private val ackTracker = BleNotificationAckTracker()

    private var gattServer: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var advertiseCallback: AdvertiseCallback? = null
    @Volatile
    private var pendingAdvertising: PendingAdvertisingConfig? = null

    private var trackCharacteristic: BluetoothGattCharacteristic? = null
    private var stateCharacteristic: BluetoothGattCharacteristic? = null
    private var remoteCharacteristic: BluetoothGattCharacteristic? = null
    private var lyricCharacteristic: BluetoothGattCharacteristic? = null

    private var sessionJob: Job? = null
    private var reliableChannel: Channel<NotifyItem>? = null
    private var stateChannel: Channel<NotifyItem>? = null

    @Volatile
    private var statusCallback: ((Boolean, String) -> Unit)? = null

    fun start(onStatusChanged: (Boolean, String) -> Unit) {
        stop()
        val generation = ackTracker.resetAll(BluetoothGatt.GATT_FAILURE)
        statusCallback = onStatusChanged

        if (!hasBlePermissions(context)) {
            onStatusChanged(false, "缺少蓝牙广播或连接权限，请在上方授予蓝牙权限")
            MediaBridgeRepository.appendLog("BLE 启动失败：缺少蓝牙权限")
            return
        }

        val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter? = bluetoothManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            onStatusChanged(false, "手机蓝牙未开启，请先打开系统蓝牙开关")
            MediaBridgeRepository.appendLog("BLE 启动失败：手机蓝牙未开启")
            return
        }

        val leAdvertiser = adapter.bluetoothLeAdvertiser
        if (leAdvertiser == null) {
            onStatusChanged(false, "当前手机硬件或系统不支持 BLE 外设广播")
            MediaBridgeRepository.appendLog("BLE 启动失败：不支持 BLE Advertiser")
            return
        }

        val trackChar = BluetoothGattCharacteristic(
            TRACK_CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        ).apply {
            addDescriptor(
                BluetoothGattDescriptor(
                    CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                )
            )
        }

        val stateChar = BluetoothGattCharacteristic(
            STATE_CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        ).apply {
            addDescriptor(
                BluetoothGattDescriptor(
                    CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                )
            )
        }

        val remoteChar = BluetoothGattCharacteristic(
            REMOTE_CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )

        val lyricChar = BluetoothGattCharacteristic(
            LYRIC_CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        ).apply {
            addDescriptor(
                BluetoothGattDescriptor(
                    CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                )
            )
        }

        trackCharacteristic = trackChar
        stateCharacteristic = stateChar
        remoteCharacteristic = remoteChar
        lyricCharacteristic = lyricChar

        val reliableCh = Channel<NotifyItem>(capacity = 512)
        val stateCh = Channel<NotifyItem>(capacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        reliableChannel = reliableCh
        stateChannel = stateCh

        val server = bluetoothManager.openGattServer(context, createGattCallback(generation))
        if (server == null) {
            reliableCh.close()
            stateCh.close()
            reliableChannel = null
            stateChannel = null
            onStatusChanged(false, "无法创建系统 BLE GATT 服务端")
            MediaBridgeRepository.appendLog("BLE 启动失败：openGattServer 返回 null")
            return
        }
        gattServer = server

        val advSettings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val advData = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .build()

        val advCb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                if (!ackTracker.isCurrent(generation)) return
                onStatusChanged(false, "BLE 广播中（请在电脑端点击扫描蓝牙连接）")
                MediaBridgeRepository.appendLog("已开启 BLE GATT 广播，等待电脑端连接")
            }

            override fun onStartFailure(errorCode: Int) {
                if (!ackTracker.isCurrent(generation)) return
                onStatusChanged(false, "BLE 广播启动失败 (code=$errorCode)")
                MediaBridgeRepository.appendLog("BLE 广播失败: errorCode=$errorCode")
            }
        }
        advertiser = leAdvertiser
        advertiseCallback = advCb
        pendingAdvertising = PendingAdvertisingConfig(
            advertiser = leAdvertiser,
            settings = advSettings,
            data = advData,
            scanResponse = scanResponse,
            callback = advCb
        )

        val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(trackChar)
            addCharacteristic(stateChar)
            addCharacteristic(remoteChar)
            addCharacteristic(lyricChar)
        }
        if (!server.addService(service)) {
            onStatusChanged(false, "BLE GATT 服务添加被系统拒绝")
            MediaBridgeRepository.appendLog("BLE 启动失败：addService 返回 false")
            stop()
            return
        }

        sessionJob = scope.launch(Dispatchers.IO) {
            val senderJob = launch {
                var reliableOpen = true
                var stateOpen = true
                while (isActive && (reliableOpen || stateOpen)) {
                    val nextItem = select<NotifyItem?> {
                        if (reliableOpen) {
                            reliableCh.onReceiveCatching { res ->
                                if (res.isClosed) {
                                    reliableOpen = false
                                    null
                                } else {
                                    res.getOrNull()
                                }
                            }
                        }
                        if (stateOpen) {
                            stateCh.onReceiveCatching { res ->
                                if (res.isClosed) {
                                    stateOpen = false
                                    null
                                } else {
                                    res.getOrNull()
                                }
                            }
                        }
                    } ?: continue
                    sendNotificationSerialized(server, generation, nextItem)
                }
            }

            val trackJob = launch {
                MediaBridgeRepository.currentTrack.collect { track ->
                    if (track != null) {
                        broadcastTrackToSubscribers(track)
                    }
                }
            }

            val stateJob = launch {
                MediaBridgeRepository.currentState.collect { st ->
                    if (st != null) {
                        broadcastStateToSubscribers(st)
                    }
                }
            }

            val resyncJob = launch {
                while (isActive) {
                    delay(5_000L)
                    val st = MediaBridgeRepository.currentState.value
                    if (st != null && st.status == PlayStatus.PLAYING) {
                        broadcastStateToSubscribers(st)
                    }
                }
            }

            senderJob.join()
            trackJob.cancel()
            stateJob.cancel()
            resyncJob.cancel()
        }
    }

    fun stop() {
        ackTracker.resetAll(BluetoothGatt.GATT_FAILURE)
        pendingAdvertising = null

        sessionJob?.cancel()
        sessionJob = null

        reliableChannel?.close()
        reliableChannel = null
        stateChannel?.close()
        stateChannel = null

        val cb = advertiseCallback
        advertiseCallback = null
        if (cb != null && hasBlePermissions(context)) {
            runCatching { advertiser?.stopAdvertising(cb) }
        }
        advertiser = null

        if (hasBlePermissions(context)) {
            runCatching { gattServer?.close() }
        }
        gattServer = null

        connectedDevices.clear()
        deviceMtus.clear()
        subscriptions.clear()
        lyricReqReassemblers.clear()
        statusCallback = null
    }

    fun close() {
        stop()
        httpClient.close()
    }

    private fun createGattCallback(generation: Long): BluetoothGattServerCallback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            if (!ackTracker.isCurrent(generation) || service.uuid != SERVICE_UUID) return
            val pending = pendingAdvertising ?: return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                statusCallback?.invoke(false, "BLE GATT 服务注册失败 (status=$status)")
                MediaBridgeRepository.appendLog("BLE GATT onServiceAdded 失败: status=$status")
                return
            }
            if (pending.started.compareAndSet(false, true)) {
                runCatching {
                    pending.advertiser.startAdvertising(
                        pending.settings,
                        pending.data,
                        pending.scanResponse,
                        pending.callback
                    )
                }.onFailure { t ->
                    statusCallback?.invoke(false, "BLE 广播异常: ${t.message}")
                    MediaBridgeRepository.appendLog("BLE 广播异常: ${t.message}")
                }
            }
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (!ackTracker.isCurrent(generation)) return
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectedDevices[device.address] = device
                deviceMtus.putIfAbsent(device.address, 23)
                val name = runCatching { device.name }.getOrNull().takeIf { !it.isNullOrBlank() } ?: device.address
                statusCallback?.invoke(true, "已通过蓝牙 BLE 连接 $name")
                MediaBridgeRepository.appendLog("BLE 已连接电脑: $name (${device.address})")
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                ackTracker.onDeviceDisconnected(generation, device.address, BluetoothGatt.GATT_FAILURE)
                connectedDevices.remove(device.address)
                deviceMtus.remove(device.address)
                lyricReqReassemblers.remove(device.address)
                subscriptions.values.forEach { it.remove(device.address) }
                if (connectedDevices.isEmpty()) {
                    statusCallback?.invoke(false, "BLE 广播中（等待电脑端连接）")
                }
                MediaBridgeRepository.appendLog("BLE 设备断开: ${device.address}")
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            if (!ackTracker.isCurrent(generation)) return
            deviceMtus[device.address] = mtu.coerceAtLeast(23)
            MediaBridgeRepository.appendLog("BLE MTU 协商完成: $mtu")
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (!ackTracker.isCurrent(generation)) return
            val bytes = when (characteristic.uuid) {
                TRACK_CHAR_UUID -> {
                    val track = MediaBridgeRepository.currentTrack.value
                    if (track == null) {
                        ByteArray(0)
                    } else {
                        val mtu = deviceMtus[device.address] ?: 23
                        val tid = transferIdGen.getAndIncrement()
                        BleChunkCodec.encodeTrackChunks(track, tid, mtu).firstOrNull() ?: ByteArray(0)
                    }
                }
                STATE_CHAR_UUID -> {
                    val st = MediaBridgeRepository.currentState.value
                    if (st == null) {
                        BlePlaybackStateCodec.encode(PlaybackState(PlayStatus.STOPPED, 0L, 1.0f, 0L), 0)
                    } else {
                        encodeLiveStateFrame(st)
                    }
                }
                else -> ByteArray(0)
            }
            val slice = sliceAtOffset(bytes, offset)
            runCatching {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice)
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (!ackTracker.isCurrent(generation)) return
            if (characteristic.uuid == REMOTE_CHAR_UUID && value != null && value.isNotEmpty()) {
                handleRemoteWrite(generation, device, value)
            }
            if (responseNeeded) {
                runCatching {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
                }
            }
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            descriptor: BluetoothGattDescriptor
        ) {
            if (!ackTracker.isCurrent(generation)) return
            val payload = if (descriptor.uuid == CCCD_UUID) {
                val enabled = subscriptions[descriptor.characteristic.uuid]?.containsKey(device.address) == true
                if (enabled) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            } else {
                ByteArray(0)
            }
            runCatching {
                gattServer?.sendResponse(
                    device,
                    requestId,
                    BluetoothGatt.GATT_SUCCESS,
                    offset,
                    sliceAtOffset(payload, offset)
                )
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (!ackTracker.isCurrent(generation)) return
            if (descriptor.uuid == CCCD_UUID) {
                val charUuid = descriptor.characteristic.uuid
                val map = subscriptions.getOrPut(charUuid) { ConcurrentHashMap() }
                val enableNotify = value != null && (
                    value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ||
                        value.contentEquals(BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)
                    )
                if (enableNotify) {
                    map[device.address] = device
                } else {
                    map.remove(device.address)
                }

                if (responseNeeded) {
                    runCatching {
                        gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
                    }
                }

                if (enableNotify) {
                    pushInitialSnapshotOnSubscribe(generation, device, charUuid)
                }
            } else if (responseNeeded) {
                runCatching {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
                }
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            ackTracker.onNotificationSent(generation, device.address, status)
        }
    }

    private fun pushInitialSnapshotOnSubscribe(generation: Long, device: BluetoothDevice, charUuid: UUID) {
        when (charUuid) {
            TRACK_CHAR_UUID -> {
                val char = trackCharacteristic ?: return
                val ch = reliableChannel ?: return
                val track = MediaBridgeRepository.currentTrack.value ?: return
                scope.launch(Dispatchers.IO) {
                    if (!ackTracker.isCurrent(generation)) return@launch
                    val mtu = deviceMtus[device.address] ?: 23
                    val tid = transferIdGen.getAndIncrement()
                    for (chunk in BleChunkCodec.encodeTrackChunks(track, tid, mtu)) {
                        runCatching { ch.send(NotifyItem(device, char, chunk)) }.getOrNull() ?: break
                    }
                }
            }
            STATE_CHAR_UUID -> {
                val char = stateCharacteristic ?: return
                val state = MediaBridgeRepository.currentState.value ?: return
                stateChannel?.trySend(NotifyItem(device, char, encodeLiveStateFrame(state)))
            }
        }
    }

    private fun handleRemoteWrite(generation: Long, device: BluetoothDevice, value: ByteArray) {
        if (value[0] == BleRemoteCommandCodec.OP_LYRIC_REQ) {
            val reassembler = lyricReqReassemblers.getOrPut(device.address) { BleChunkReassembler() }
            val completeBytes = reassembler.accept(value.copyOfRange(1, value.size)) ?: return
            val req = BleChunkCodec.decodeLyricRequest(completeBytes) ?: return
            scope.launch(Dispatchers.IO) {
                if (!ackTracker.isCurrent(generation)) return@launch
                MediaBridgeRepository.appendLog("收到蓝牙代查歌词请求: ${req.title}")
                val payload = aggregator.fetchForRemoteRequest(req)
                if (!ackTracker.isCurrent(generation)) return@launch
                val lyricChar = lyricCharacteristic ?: return@launch
                val channel = reliableChannel ?: return@launch
                val subscribers = subscriptions[LYRIC_CHAR_UUID]?.values.orEmpty().ifEmpty {
                    listOf(device)
                }
                for (sub in subscribers) {
                    val mtu = deviceMtus[sub.address] ?: 23
                    val tid = transferIdGen.getAndIncrement()
                    val chunks = BleChunkCodec.encodeLyricPayloadChunks(payload, tid, mtu)
                    for (chunk in chunks) {
                        runCatching { channel.send(NotifyItem(sub, lyricChar, chunk)) }
                    }
                }
                MediaBridgeRepository.appendLog(
                    if (payload.lrcContent.isNotBlank()) {
                        "蓝牙 Gzip 代查回传 (${payload.provider}): ${req.title}"
                    } else {
                        "蓝牙代查未找到歌词: ${req.title}"
                    }
                )
            }
        } else {
            val cmd = BleRemoteCommandCodec.decode(value[0]) ?: return
            MediaBridgeRepository.dispatchRemoteCommand(cmd)
        }
    }

    private suspend fun broadcastTrackToSubscribers(track: TrackMetadata) {
        val char = trackCharacteristic ?: return
        val channel = reliableChannel ?: return
        val subscribers = subscriptions[TRACK_CHAR_UUID]?.values.orEmpty()
        for (device in subscribers) {
            val mtu = deviceMtus[device.address] ?: 23
            val tid = transferIdGen.getAndIncrement()
            for (chunk in BleChunkCodec.encodeTrackChunks(track, tid, mtu)) {
                runCatching { channel.send(NotifyItem(device, char, chunk)) }.getOrNull() ?: break
            }
        }
    }

    private fun broadcastStateToSubscribers(state: PlaybackState) {
        val char = stateCharacteristic ?: return
        val channel = stateChannel ?: return
        val frame16 = encodeLiveStateFrame(state)
        val subscribers = subscriptions[STATE_CHAR_UUID]?.values.orEmpty()
        for (device in subscribers) {
            channel.trySend(NotifyItem(device, char, frame16))
        }
    }

    private fun encodeLiveStateFrame(state: PlaybackState): ByteArray {
        val livePos = if (state.status == PlayStatus.PLAYING && state.capturedAtMonoMs > 0L) {
            val delta = (SystemClock.elapsedRealtime() - state.capturedAtMonoMs).coerceAtLeast(0L)
            state.positionMs + (delta * state.playbackRate).toLong()
        } else {
            state.positionMs
        }
        return BlePlaybackStateCodec.encode(
            state = state.copy(positionMs = livePos.coerceAtLeast(0L)),
            seq = stateSeq.getAndIncrement()
        )
    }

    private suspend fun sendNotificationSerialized(
        server: BluetoothGattServer,
        generation: Long,
        item: NotifyItem
    ): Boolean {
        if (!hasBlePermissions(context) || !ackTracker.isCurrent(generation)) return false
        val deviceAddress = item.device.address
        val deferred = ackTracker.beginWait(generation, deviceAddress) ?: return false

        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                server.notifyCharacteristicChanged(item.device, item.characteristic, false, item.payload) ==
                    BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                item.characteristic.value = item.payload
                @Suppress("DEPRECATION")
                server.notifyCharacteristicChanged(item.device, item.characteristic, false)
            }
        }.getOrDefault(false)

        if (!started) {
            ackTracker.onNotificationSent(generation, deviceAddress, BluetoothGatt.GATT_FAILURE)
            return false
        }

        val status = withTimeoutOrNull(1_500L) { deferred.await() }
        if (status == null) {
            ackTracker.onTimeout(generation, deviceAddress, deferred)
            return false
        }
        return status == BluetoothGatt.GATT_SUCCESS
    }

    private fun sliceAtOffset(source: ByteArray, offset: Int): ByteArray {
        if (offset <= 0) return source
        if (offset >= source.size) return ByteArray(0)
        return source.copyOfRange(offset, source.size)
    }

    companion object {
        private val SERVICE_UUID = UUID.fromString(BleUuids.SYNCLYRIC_SERVICE)
        private val TRACK_CHAR_UUID = UUID.fromString(BleUuids.CHAR_TRACK_INFO)
        private val STATE_CHAR_UUID = UUID.fromString(BleUuids.CHAR_PLAYBACK_STATE)
        private val REMOTE_CHAR_UUID = UUID.fromString(BleUuids.CHAR_REMOTE_COMMAND)
        private val LYRIC_CHAR_UUID = UUID.fromString(BleUuids.CHAR_LYRIC_TRANSFER)
        private val CCCD_UUID = UUID.fromString(BleUuids.CCCD)

        fun hasBlePermissions(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
            val canAdvertise = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_ADVERTISE
            ) == PackageManager.PERMISSION_GRANTED
            val canConnect = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
            return canAdvertise && canConnect
        }
    }
}
