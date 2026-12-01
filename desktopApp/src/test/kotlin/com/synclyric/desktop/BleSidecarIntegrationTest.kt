package com.synclyric.desktop

import com.synclyric.desktop.transport.BleDeviceKind
import com.synclyric.desktop.transport.BleSidecarTransport
import com.synclyric.protocol.LyricFetchRequest
import com.synclyric.protocol.PlayStatus
import com.synclyric.protocol.PlaybackState
import com.synclyric.protocol.RemoteCommand
import com.synclyric.protocol.TrackMetadata
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

class BleSidecarIntegrationTest {

    @Test
    fun `real compiled win-ble-bridge mock mode handles scan, android binary state and gzip lyrics, and ios ams`() = runBlocking {
        val osName = System.getProperty("os.name").lowercase()
        if (!osName.contains("win")) return@runBlocking

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val receivedTracks = CopyOnWriteArrayList<TrackMetadata>()
        val receivedStates = CopyOnWriteArrayList<PlaybackState>()
        var androidTrackSignal = CompletableDeferred<TrackMetadata>()
        var androidPlayingSignal = CompletableDeferred<PlaybackState>()
        var androidPausedSignal = CompletableDeferred<PlaybackState>()
        var iosTrackSignal = CompletableDeferred<TrackMetadata>()
        var iosStateSignal = CompletableDeferred<PlaybackState>()

        val bridgeExe = locateExeForTest()
        assertNotNull("Expected compiled win-ble-bridge.exe to exist before desktop test", bridgeExe)

        val transport = BleSidecarTransport(
            scope = scope,
            onTrackReceived = { tr ->
                receivedTracks.add(tr)
                if (tr.title == "晴天") androidTrackSignal.complete(tr)
                if (tr.title == "七里香") iosTrackSignal.complete(tr)
            },
            onStateReceived = { st ->
                receivedStates.add(st)
                if (st.status == PlayStatus.PLAYING && st.positionMs == 32_500L) {
                    androidPlayingSignal.complete(st)
                }
                if (st.status == PlayStatus.PAUSED && st.positionMs == 32_500L) {
                    androidPausedSignal.complete(st)
                }
                if (st.status == PlayStatus.PLAYING && st.positionMs == 15_500L) {
                    iosStateSignal.complete(st)
                }
            },
            executableOverride = bridgeExe,
            extraArgs = listOf("--mock"),
            autoRestartOnCrash = false
        )

        try {
            transport.start()
            val ready = transport.awaitReady(6_000L)
            assertNotNull("Expected ready event from win-ble-bridge --mock", ready)
            assertTrue(ready!!.adapterAvailable)

            transport.startScan()
            withTimeout(5_000L) {
                while (transport.bridgeState.value.discoveredDevices.size < 2) {
                    kotlinx.coroutines.delay(50)
                }
            }
            val devices = transport.bridgeState.value.discoveredDevices
            val androidDev = devices.firstOrNull { it.kind == BleDeviceKind.ANDROID_SYNCLYRIC }
            val iosDev = devices.firstOrNull { it.kind == BleDeviceKind.IOS_AMS }
            assertNotNull(androidDev)
            assertNotNull(iosDev)

            // 1. Android BLE GATT mock path
            transport.connect(androidDev!!.address, androidDev.name)
            val androidTrack = withTimeout(5_000L) { androidTrackSignal.await() }
            assertEquals("晴天", androidTrack.title)
            assertEquals("周杰伦", androidTrack.artist)

            val androidState = withTimeout(5_000L) { androidPlayingSignal.await() }
            assertEquals(32_500L, androidState.positionMs)

            assertTrue(transport.sendCommand(RemoteCommand.PAUSE))
            val paused = withTimeout(5_000L) { androidPausedSignal.await() }
            assertEquals(PlayStatus.PAUSED, paused.status)

            val gzipLyric = transport.requestLyricsFromPhone(
                LyricFetchRequest(
                    requestId = "ble-req-1",
                    trackKey = androidTrack.trackKey(),
                    title = "晴天",
                    artist = "周杰伦",
                    durationMs = 269_000L
                )
            )
            assertNotNull(gzipLyric)
            assertEquals("netease", gzipLyric!!.provider)
            assertTrue(gzipLyric.lrcContent.contains("故事的小黄花"))
            assertEquals("[00:05.00]Little yellow flower", gzipLyric.translatedLrcContent)

            // 2. iOS BLE AMS mock path
            transport.connect(iosDev!!.address, iosDev.name)
            val iosTrack = withTimeout(5_000L) { iosTrackSignal.await() }
            assertEquals("七里香", iosTrack.title)
            assertEquals(240_000L, iosTrack.durationMs)

            val iosState = withTimeout(5_000L) { iosStateSignal.await() }
            assertEquals(PlayStatus.PLAYING, iosState.status)
            assertEquals(15_500L, iosState.positionMs)

            assertTrue(transport.sendCommand(RemoteCommand.NEXT))

            // iOS AMS cannot fetch lyrics from phone -> returns null immediately without waiting
            val startedMs = System.currentTimeMillis()
            val iosLyric = transport.requestLyricsFromPhone(
                LyricFetchRequest(
                    requestId = "ble-req-ios",
                    trackKey = iosTrack.trackKey(),
                    title = "七里香",
                    artist = "周杰伦",
                    durationMs = 240_000L
                )
            )
            val elapsedMs = System.currentTimeMillis() - startedMs
            assertNull(iosLyric)
            assertTrue("Expected iOS lyric request to return immediately, took ${elapsedMs}ms", elapsedMs < 1_000L)
        } finally {
            transport.stop()
            scope.cancel()
        }
    }

    private fun locateExeForTest(): File? {
        val candidates = listOf(
            File("../win-ble-bridge/bin/win-ble-bridge.exe"),
            File("win-ble-bridge/bin/win-ble-bridge.exe"),
            File("build/generated-app-resources/windows/win-ble-bridge.exe")
        )
        return candidates.firstOrNull { it.isFile }
    }
}
