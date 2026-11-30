package com.synclyric.desktop

import com.synclyric.desktop.transport.WsPlaybackServer
import com.synclyric.platform.createDefaultHttpClient
import com.synclyric.protocol.LyricFetchRequest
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
