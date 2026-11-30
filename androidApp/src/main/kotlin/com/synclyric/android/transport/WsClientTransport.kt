package com.synclyric.android.transport

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.synclyric.android.media.MediaBridgeRepository
import com.synclyric.lyrics.CircuitBreaker
import com.synclyric.lyrics.LyricAggregator
import com.synclyric.lyrics.providers.LrcLibProvider
import com.synclyric.lyrics.providers.NeteaseLyricProvider
import com.synclyric.lyrics.providers.QQMusicLyricProvider
import com.synclyric.platform.createDefaultHttpClient
import com.synclyric.protocol.PlayStatus
import com.synclyric.protocol.PlaybackState
import com.synclyric.protocol.TrackMetadata
import com.synclyric.protocol.WireJson
import com.synclyric.protocol.WireMessage
import com.synclyric.storage.AndroidSqliteLyricCacheStore
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import java.util.concurrent.atomic.AtomicLong

class WsClientTransport(
    context: Context,
    private val scope: CoroutineScope
) {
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

    private val seqCounter = AtomicLong(1L)
    private var connectionJob: Job? = null

    fun start(host: String, port: Int, pin: String, onStatusChanged: (Boolean, String) -> Unit) {
        stop()
        connectionJob = scope.launch(Dispatchers.IO) {
            var backoffMs = 1_000L
            while (isActive) {
                try {
                    onStatusChanged(false, "正在连接 $host:$port ...")
                    runSession(host, port, pin, onStatusChanged)
                    backoffMs = 1_000L
                } catch (t: Throwable) {
                    val msg = t.message?.take(60) ?: "连接断开"
                    onStatusChanged(false, "未连接 ($msg)，${backoffMs / 1000}s 后重试")
                    MediaBridgeRepository.appendLog("连接中断: $msg")
                }
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(15_000L)
            }
        }
    }

    fun stop() {
        connectionJob?.cancel()
        connectionJob = null
    }

    fun close() {
        stop()
        httpClient.close()
    }

    private suspend fun runSession(
        host: String,
        port: Int,
        pin: String,
        onStatusChanged: (Boolean, String) -> Unit
    ) {
        httpClient.webSocket(host = host, port = port, path = "/ws") {
            val clientName = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
            send(
                Frame.Text(
                    WireJson.encodeToString<WireMessage>(
                        WireMessage.Hello(clientName = clientName, token = pin)
                    )
                )
            )

            val firstFrame = incoming.receive() as? Frame.Text
                ?: throw IllegalStateException("未收到服务端握手响应")
            val ack = WireJson.decodeFromString<WireMessage>(firstFrame.readText()) as? WireMessage.HelloAck
                ?: throw IllegalStateException("非法握手帧")
            if (!ack.accepted) {
                throw IllegalStateException(ack.reason ?: "配对 PIN 校验失败")
            }

            onStatusChanged(true, "已连接 ${ack.serverName} ($host:$port)")
            MediaBridgeRepository.appendLog("已连接电脑端 ${ack.serverName} ($host:$port)")

            coroutineScope {
                val trackJob = launch {
                    MediaBridgeRepository.currentTrack.collectLatest { track ->
                        if (track != null) {
                            sendTrack(this@webSocket::send, track)
                        }
                    }
                }

                val stateJob = launch {
                    MediaBridgeRepository.currentState.collectLatest { state ->
                        if (state != null) {
                            sendState(this@webSocket::send, state)
                        }
                    }
                }

                // Periodic 5-second resync while playing + 10-second heartbeat
                val resyncJob = launch {
                    var tick = 0
                    while (isActive) {
                        delay(5_000L)
                        tick++
                        val st = MediaBridgeRepository.currentState.value
                        if (st != null && st.status == PlayStatus.PLAYING) {
                            sendState(this@webSocket::send, st)
                        }
                        if (tick % 2 == 0) {
                            send(
                                Frame.Text(
                                    WireJson.encodeToString<WireMessage>(
                                        WireMessage.PingFrame(SystemClock.elapsedRealtime())
                                    )
                                )
                            )
                        }
                    }
                }

                try {
                    for (frame in incoming) {
                        if (frame !is Frame.Text) continue
                        val msg = runCatching {
                            WireJson.decodeFromString<WireMessage>(frame.readText())
                        }.getOrNull() ?: continue

                        when (msg) {
                            is WireMessage.CommandFrame -> {
                                MediaBridgeRepository.dispatchRemoteCommand(msg.command)
                            }
                            is WireMessage.LyricReqFrame -> {
                                launch {
                                    MediaBridgeRepository.appendLog("收到手机代查请求: ${msg.title}")
                                    val payload = aggregator.fetchForRemoteRequest(msg.toRequest())
                                    val resFrame = WireMessage.LyricResFrame(
                                        requestId = payload.requestId,
                                        trackKey = payload.trackKey,
                                        provider = payload.provider,
                                        lrcContent = payload.lrcContent,
                                        translatedLrcContent = payload.translatedLrcContent
                                    )
                                    send(Frame.Text(WireJson.encodeToString<WireMessage>(resFrame)))
                                    MediaBridgeRepository.appendLog(
                                        if (payload.lrcContent.isNotBlank()) {
                                            "代查成功 (${payload.provider}): ${msg.title}"
                                        } else {
                                            "代查未找到歌词: ${msg.title}"
                                        }
                                    )
                                }
                            }
                            else -> Unit
                        }
                    }
                } finally {
                    trackJob.cancel()
                    stateJob.cancel()
                    resyncJob.cancel()
                }
            }
        }
    }

    private suspend fun sendTrack(sendFn: suspend (Frame) -> Unit, track: TrackMetadata) {
        val frame = WireMessage.TrackFrame(
            seq = seqCounter.getAndIncrement(),
            title = track.title,
            artist = track.artist,
            album = track.album,
            durationMs = track.durationMs,
            sourcePackage = track.sourcePackage
        )
        sendFn(Frame.Text(WireJson.encodeToString<WireMessage>(frame)))
    }

    private suspend fun sendState(sendFn: suspend (Frame) -> Unit, state: PlaybackState) {
        val livePosition = if (state.status == PlayStatus.PLAYING && state.capturedAtMonoMs > 0L) {
            val delta = (SystemClock.elapsedRealtime() - state.capturedAtMonoMs).coerceAtLeast(0L)
            state.positionMs + (delta * state.playbackRate).toLong()
        } else {
            state.positionMs
        }
        val frame = WireMessage.StateFrame(
            seq = seqCounter.getAndIncrement(),
            status = state.status,
            positionMs = livePosition,
            rate = state.playbackRate
        )
        sendFn(Frame.Text(WireJson.encodeToString<WireMessage>(frame)))
    }
}
