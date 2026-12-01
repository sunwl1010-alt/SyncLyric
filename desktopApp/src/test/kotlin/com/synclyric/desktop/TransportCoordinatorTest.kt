package com.synclyric.desktop

import com.synclyric.desktop.transport.ActiveTransportKind
import com.synclyric.desktop.transport.BleConnectionSnapshot
import com.synclyric.desktop.transport.BleDeviceKind
import com.synclyric.desktop.transport.ServerConnectionInfo
import com.synclyric.desktop.transport.TransportCoordinator
import com.synclyric.protocol.LyricFetchRequest
import com.synclyric.protocol.LyricPayload
import com.synclyric.protocol.PlayStatus
import com.synclyric.protocol.PlaybackState
import com.synclyric.protocol.RemoteCommand
import com.synclyric.protocol.TrackMetadata
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class TransportCoordinatorTest {

    @Test
    fun `prioritizes USB over Wi-Fi over BLE and seamlessly fails over with cached state replay`() = runBlocking {
        val forwardedTracks = mutableListOf<TrackMetadata>()
        val forwardedStates = mutableListOf<PlaybackState>()
        val sentWsCommands = mutableListOf<RemoteCommand>()
        val sentBleCommands = mutableListOf<RemoteCommand>()
        var wsLyricResult: LyricPayload? = LyricPayload("r1", "k", "netease", "[00:01.00]WS歌词")
        var bleLyricResult: LyricPayload? = LyricPayload("r1", "k", "qq", "[00:01.00]BLE歌词")

        val coordinator = TransportCoordinator(
            wsSendCommand = { cmd -> sentWsCommands.add(cmd); true },
            bleSendCommand = { cmd -> sentBleCommands.add(cmd); true },
            wsRequestLyrics = { wsLyricResult },
            bleRequestLyrics = { bleLyricResult },
            onActiveTrack = { forwardedTracks.add(it) },
            onActiveState = { forwardedStates.add(it) }
        )

        val bleTrack = TrackMetadata("晴天", "周杰伦", durationMs = 269_000L)
        val bleState = PlaybackState(PlayStatus.PLAYING, 20_000L, 1.0f, 100L)

        // 1. BLE Android connects first
        coordinator.onBleConnectionChanged(
            BleConnectionSnapshot(
                connected = true,
                deviceName = "Pixel",
                address = "AA:BB:CC:DD:EE:01",
                kind = BleDeviceKind.ANDROID_SYNCLYRIC,
                mtu = 247
            )
        )
        coordinator.onBleTrack(bleTrack)
        coordinator.onBleState(bleState)

        assertEquals(ActiveTransportKind.BLE_ANDROID, coordinator.connectionInfo.value.activeKind)
        assertEquals(1, forwardedTracks.size)
        assertEquals(1, forwardedStates.size)

        // 2. USB WebSocket connects -> takes priority and reports BLE as standby
        val usbTrack = TrackMetadata("七里香", "周杰伦", durationMs = 240_000L)
        val usbState = PlaybackState(PlayStatus.PLAYING, 50_000L, 1.0f, 200L)
        coordinator.onWsConnectionChanged(
            ServerConnectionInfo(isConnected = true, clientName = "Pixel", transportLabel = "USB (127.0.0.1)")
        )
        assertEquals(ActiveTransportKind.USB, coordinator.connectionInfo.value.activeKind)
        assertEquals("备用通道：BLE GATT", coordinator.connectionInfo.value.standbyLabel)

        coordinator.onWsTrack(usbTrack)
        coordinator.onWsState(usbState)
        assertEquals("七里香", forwardedTracks.last().title)

        // Commands & lyric fetch route to USB while active
        assertTrue(coordinator.sendCommand(RemoteCommand.NEXT))
        assertEquals(listOf(RemoteCommand.NEXT), sentWsCommands)
        assertEquals("netease", coordinator.requestLyricsFromPhone(LyricFetchRequest("r1", "k", "七里香", "周杰伦"))?.provider)

        // 3. USB disconnects unexpectedly -> seamless failover back to BLE_ANDROID with replayed BLE state
        val tracksBeforeFailover = forwardedTracks.size
        coordinator.onWsConnectionChanged(ServerConnectionInfo(isConnected = false))
        assertEquals(ActiveTransportKind.BLE_ANDROID, coordinator.connectionInfo.value.activeKind)
        assertEquals("", coordinator.connectionInfo.value.standbyLabel)
        assertEquals(tracksBeforeFailover + 1, forwardedTracks.size)
        assertEquals("晴天", forwardedTracks.last().title)
        assertEquals(20_000L, forwardedStates.last().positionMs)

        // Now commands & lyric requests route over BLE GATT
        assertTrue(coordinator.sendCommand(RemoteCommand.PAUSE))
        assertEquals(listOf(RemoteCommand.PAUSE), sentBleCommands)
        assertEquals("qq", coordinator.requestLyricsFromPhone(LyricFetchRequest("r1", "k", "晴天", "周杰伦"))?.provider)

        // 4. Switch to iOS AMS -> lyric fetch returns null immediately when WS is offline
        coordinator.onBleConnectionChanged(
            BleConnectionSnapshot(
                connected = true,
                deviceName = "iPhone",
                address = "AA:BB:CC:DD:EE:02",
                kind = BleDeviceKind.IOS_AMS,
                mtu = 185
            )
        )
        assertEquals(ActiveTransportKind.BLE_IOS, coordinator.connectionInfo.value.activeKind)
        assertNull(coordinator.requestLyricsFromPhone(LyricFetchRequest("r2", "k", "晴天", "周杰伦")))
    }

    @Test
    fun `concurrent connection updates never leave stale connection info`() {
        val coordinator = TransportCoordinator(
            wsSendCommand = { true },
            bleSendCommand = { true },
            wsRequestLyrics = { null },
            bleRequestLyrics = { null },
            onActiveTrack = {},
            onActiveState = {}
        )

        val pool = Executors.newFixedThreadPool(2)
        val t1 = pool.submit {
            repeat(250) { i ->
                val connected = (i % 2 == 0)
                coordinator.onWsConnectionChanged(
                    ServerConnectionInfo(
                        isConnected = connected,
                        clientName = if (connected) "Phone" else "",
                        transportLabel = if (connected) "USB (127.0.0.1)" else ""
                    )
                )
            }
        }
        val t2 = pool.submit {
            repeat(250) { i ->
                val connected = (i % 2 == 0)
                coordinator.onBleConnectionChanged(
                    BleConnectionSnapshot(
                        connected = connected,
                        deviceName = if (connected) "Phone" else "",
                        address = if (connected) "AA:BB:CC:DD:EE:01" else "",
                        kind = if (connected) BleDeviceKind.ANDROID_SYNCLYRIC else BleDeviceKind.UNKNOWN,
                        mtu = 247
                    )
                )
            }
        }
        t1.get(10, TimeUnit.SECONDS)
        t2.get(10, TimeUnit.SECONDS)
        pool.shutdown()

        coordinator.onWsConnectionChanged(ServerConnectionInfo(isConnected = false))
        coordinator.onBleConnectionChanged(
            BleConnectionSnapshot(
                connected = true,
                deviceName = "Pixel",
                address = "AA:BB:CC:DD:EE:01",
                kind = BleDeviceKind.ANDROID_SYNCLYRIC,
                mtu = 247
            )
        )

        val snapshot = coordinator.connectionInfo.value
        assertEquals(ActiveTransportKind.BLE_ANDROID, snapshot.activeKind)
        assertFalse(snapshot.wsConnected)
        assertTrue(snapshot.bleConnected)
    }
}
