package com.synclyric.desktop

import com.synclyric.desktop.transport.WsPlaybackServer
import com.synclyric.platform.createDefaultHttpClient
import com.synclyric.protocol.LyricFetchRequest
import com.synclyric.protocol.LyricPayload
import com.synclyric.protocol.PlayStatus
import com.synclyric.protocol.PlaybackState
import com.synclyric.protocol.RemoteCommand
import com.synclyric.protocol.TrackMetadata
import com.synclyric.protocol.WireJson
import com.synclyric.protocol.WireMessage
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class WsProtocolIntegrationTest {

    @Test
    fun `handles handshake, track and state sync, mobile lyric fetch, and remote command`() = runBlocking {
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val receivedTrack = CompletableDeferred<TrackMetadata>()
        val receivedState = CompletableDeferred<PlaybackState>()
        val receivedCommand = CompletableDeferred<RemoteCommand>()

        val server = WsPlaybackServer(
            scope = testScope,
            portProvider = { 0 },
            pairingTokenProvider = { "123456" },
            onTrackReceived = { receivedTrack.complete(it) },
            onStateReceived = { receivedState.complete(it) },
            advertiseMdns = false
        )

        val port = server.start()
        assertTrue(port > 0)

        val client = createDefaultHttpClient()
        try {
            val clientSessionDone = CompletableDeferred<Unit>()
            val clientJob = testScope.launch {
                client.webSocket(host = "127.0.0.1", port = port, path = "/ws") {
                    send(Frame.Text(WireJson.encodeToString<WireMessage>(WireMessage.Hello("TestPhone", "123456"))))

                    val ackFrame = withTimeout(5_000L) { incoming.receive() as Frame.Text }
                    val ack = WireJson.decodeFromString<WireMessage>(ackFrame.readText()) as WireMessage.HelloAck
                    assertTrue(ack.accepted)

                    send(
                        Frame.Text(
                            WireJson.encodeToString<WireMessage>(
                                WireMessage.TrackFrame(1, "晴天", "周杰伦", "叶惠美", 269_000L)
                            )
                        )
                    )
                    send(
                        Frame.Text(
                            WireJson.encodeToString<WireMessage>(
                                WireMessage.StateFrame(2, PlayStatus.PLAYING, 12_345L, 1.0f)
                            )
                        )
                    )

                    // Expect a lyric_req and a cmd from desktop
                    repeat(2) {
                        val f = withTimeout(8_000L) { incoming.receive() as Frame.Text }
                        when (val msg = WireJson.decodeFromString<WireMessage>(f.readText())) {
                            is WireMessage.LyricReqFrame -> {
                                val res = WireMessage.LyricResFrame(
                                    requestId = msg.requestId,
                                    trackKey = msg.trackKey,
                                    provider = "netease",
                                    lrcContent = "[00:05.00]代查歌词内容"
                                )
                                send(Frame.Text(WireJson.encodeToString<WireMessage>(res)))
                            }
                            is WireMessage.CommandFrame -> {
                                receivedCommand.complete(msg.command)
                            }
                            else -> Unit
                        }
                    }
                    clientSessionDone.complete(Unit)
                }
            }

            val track = withTimeout(8_000L) { receivedTrack.await() }
            assertEquals("晴天", track.title)
            val state = withTimeout(8_000L) { receivedState.await() }
            assertEquals(12_345L, state.positionMs)

            val lyricResDeferred = async(Dispatchers.IO) {
                server.requestLyricsFromPhone(
                    LyricFetchRequest("req-1", track.trackKey(), "晴天", "周杰伦", 269_000L)
                )
            }
            val lyricPayload = withTimeout(8_000L) { lyricResDeferred.await() }
            assertNotNull(lyricPayload)
            assertEquals("[00:05.00]代查歌词内容", lyricPayload?.lrcContent)

            assertTrue(server.sendCommand(RemoteCommand.NEXT))
            assertEquals(RemoteCommand.NEXT, withTimeout(8_000L) { receivedCommand.await() })

            withTimeout(8_000L) { clientSessionDone.await() }
            clientJob.cancel()
        } finally {
            client.close()
            server.stop()
            testScope.cancel()
        }
    }

    @Test
    fun `replaced session cannot submit track, state, or lyric response to pollute active session`() = runBlocking {
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val receivedTracks = CopyOnWriteArrayList<String>()
        val receivedPositions = CopyOnWriteArrayList<Long>()
        val activeConnected = CompletableDeferred<Unit>()
        val activeTrackSeen = CompletableDeferred<Unit>()
        val oldReadyToPollute = CompletableDeferred<Unit>()

        val server = WsPlaybackServer(
            scope = testScope,
            portProvider = { 0 },
            pairingTokenProvider = { "123456" },
            onTrackReceived = { tr ->
                receivedTracks.add(tr.title)
                if (tr.title == "新曲目") activeTrackSeen.complete(Unit)
            },
            onStateReceived = { st -> receivedPositions.add(st.positionMs) },
            advertiseMdns = false
        )

        val port = server.start()
        val clientA = createDefaultHttpClient()
        val clientB = createDefaultHttpClient()
        try {
            val clientAStarted = CompletableDeferred<Unit>()
            val jobA = testScope.launch {
                runCatching {
                    clientA.webSocket(host = "127.0.0.1", port = port, path = "/ws") {
                        send(Frame.Text(WireJson.encodeToString<WireMessage>(WireMessage.Hello("OldPhone", "123456"))))
                        withTimeout(5_000L) { incoming.receive() }
                        clientAStarted.complete(Unit)
                        activeConnected.await()
                        oldReadyToPollute.await()
                        // Attempt to send stale frames right after Client B took over
                        send(Frame.Text(WireJson.encodeToString<WireMessage>(WireMessage.TrackFrame(1, "旧歌污染", "OldArtist"))))
                        send(Frame.Text(WireJson.encodeToString<WireMessage>(WireMessage.StateFrame(2, PlayStatus.PLAYING, 999_999L, 1.0f))))
                        send(
                            Frame.Text(
                                WireJson.encodeToString<WireMessage>(
                                    WireMessage.LyricResFrame("req-shared", "k", "fake", "[00:01.00]旧连接污染")
                                )
                            )
                        )
                        delay(400L)
                    }
                }
            }

            withTimeout(5_000L) { clientAStarted.await() }

            val lyricFromB = CompletableDeferred<LyricPayload?>()
            val jobB = testScope.launch {
                clientB.webSocket(host = "127.0.0.1", port = port, path = "/ws") {
                    send(Frame.Text(WireJson.encodeToString<WireMessage>(WireMessage.Hello("NewPhone", "123456"))))
                    withTimeout(5_000L) { incoming.receive() }
                    activeConnected.complete(Unit)
                    oldReadyToPollute.complete(Unit)
                    delay(150L)

                    send(Frame.Text(WireJson.encodeToString<WireMessage>(WireMessage.TrackFrame(1, "新曲目", "NewArtist"))))
                    send(Frame.Text(WireJson.encodeToString<WireMessage>(WireMessage.StateFrame(2, PlayStatus.PLAYING, 1_234L, 1.0f))))

                    val f = withTimeout(5_000L) { incoming.receive() as Frame.Text }
                    val req = WireJson.decodeFromString<WireMessage>(f.readText()) as WireMessage.LyricReqFrame
                    send(
                        Frame.Text(
                            WireJson.encodeToString<WireMessage>(
                                WireMessage.LyricResFrame(req.requestId, req.trackKey, "netease", "[00:02.00]新连接正确歌词")
                            )
                        )
                    )
                    delay(200L)
                }
            }

            withTimeout(8_000L) { activeTrackSeen.await() }
            val payload = server.requestLyricsFromPhone(
                LyricFetchRequest("req-shared", "k", "新曲目", "NewArtist", 200_000L),
                timeoutMs = 5_000L
            )
            lyricFromB.complete(payload)

            assertNotNull(payload)
            assertEquals("netease", payload!!.provider)
            assertEquals("[00:02.00]新连接正确歌词", payload.lrcContent)
            assertTrue("Stale track polluted active session: $receivedTracks", !receivedTracks.contains("旧歌污染"))
            assertTrue("Stale state polluted active session: $receivedPositions", !receivedPositions.contains(999_999L))

            jobB.cancel()
            jobA.cancel()
        } finally {
            clientA.close()
            clientB.close()
            server.stop()
            testScope.cancel()
        }
    }

    @Test
    fun `stopping server immediately cancels mDNS startup cleanly without throwing`() = runBlocking {
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = WsPlaybackServer(
            scope = testScope,
            portProvider = { 0 },
            pairingTokenProvider = { "123456" },
            onTrackReceived = {},
            onStateReceived = {},
            advertiseMdns = true
        )
        val port = server.start()
        assertTrue(port > 0)
        // Stop immediately while startMdns is still running on Dispatchers.IO
        server.stop()
        delay(250L)
        testScope.cancel()
    }
}
