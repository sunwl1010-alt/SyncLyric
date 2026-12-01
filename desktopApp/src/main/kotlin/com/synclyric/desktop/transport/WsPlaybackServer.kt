package com.synclyric.desktop.transport

import com.synclyric.platform.currentMonoTimeMs
import com.synclyric.protocol.LyricFetchRequest
import com.synclyric.protocol.LyricPayload
import com.synclyric.protocol.PlaybackState
import com.synclyric.protocol.RemoteCommand
import com.synclyric.protocol.TrackMetadata
import com.synclyric.protocol.WireJson
import com.synclyric.protocol.WireMessage
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo

data class ServerConnectionInfo(
    val isConnected: Boolean = false,
    val clientName: String = "",
    val transportLabel: String = "",
    val boundPort: Int = 18421,
    val lanIp: String = "127.0.0.1"
)

class WsPlaybackServer(
    private val scope: CoroutineScope,
    private val portProvider: () -> Int,
    private val pairingTokenProvider: () -> String,
    private val onTrackReceived: (TrackMetadata) -> Unit,
    private val onStateReceived: (PlaybackState) -> Unit,
    private val onActivateRequested: () -> Unit = {},
    private val advertiseMdns: Boolean = true,
    private val onConnectionChanged: (ServerConnectionInfo) -> Unit = {}
) {
    private val _connectionInfo = MutableStateFlow(ServerConnectionInfo())
    val connectionInfo: StateFlow<ServerConnectionInfo> = _connectionInfo.asStateFlow()

    private val activeSession = AtomicReference<DefaultWebSocketSession?>(null)
    private val pendingLyricRequests = ConcurrentHashMap<String, CompletableDeferred<LyricPayload>>()

    private var server: EmbeddedServer<*, *>? = null
    private var jmdns: JmDNS? = null

    suspend fun start(): Int {
        if (server != null) return _connectionInfo.value.boundPort
        val requestedPort = portProvider()
        val lanIp = detectBestLanIpv4() ?: "127.0.0.1"

        val created = embeddedServer(CIO, port = requestedPort, host = "0.0.0.0") {
            install(WebSockets) {
                pingPeriodMillis = 15_000L
                timeoutMillis = 15_000L
            }
            routing {
                get("/activate") {
                    val remoteIp = runCatching { call.request.local.remoteAddress }.getOrDefault("")
                    if (isLoopbackAddress(remoteIp)) {
                        onActivateRequested()
                        call.respondText("OK", status = HttpStatusCode.OK)
                    } else {
                        call.respondText("Forbidden", status = HttpStatusCode.Forbidden)
                    }
                }
                webSocket("/ws") {
                    handleClientSession(this)
                }
            }
        }.start(wait = false)

        server = created
        val actualPort = runCatching {
            created.engine.resolvedConnectors().firstOrNull()?.port ?: requestedPort
        }.getOrDefault(requestedPort)

        updateConnectionInfo(
            ServerConnectionInfo(
                isConnected = false,
                boundPort = actualPort,
                lanIp = lanIp
            )
        )

        if (advertiseMdns) {
            scope.launch(Dispatchers.IO) {
                startMdns(actualPort, lanIp)
            }
        }
        return actualPort
    }

    fun stop() {
        pendingLyricRequests.values.forEach { it.cancel() }
        pendingLyricRequests.clear()
        runCatching { jmdns?.unregisterAllServices(); jmdns?.close() }
        jmdns = null
        runCatching { server?.stop(300, 1000) }
        server = null
        activeSession.set(null)
        updateConnectionInfo(ServerConnectionInfo())
    }

    suspend fun sendCommand(command: RemoteCommand): Boolean {
        val session = activeSession.get() ?: return false
        return runCatching {
            val payload = WireJson.encodeToString<WireMessage>(WireMessage.CommandFrame(command))
            session.send(Frame.Text(payload))
            true
        }.getOrDefault(false)
    }

    suspend fun requestLyricsFromPhone(
        request: LyricFetchRequest,
        timeoutMs: Long = 8_000L
    ): LyricPayload? {
        val session = activeSession.get() ?: return null
        val deferred = CompletableDeferred<LyricPayload>()
        pendingLyricRequests[request.requestId] = deferred
        return try {
            val frame = WireMessage.LyricReqFrame(
                requestId = request.requestId,
                trackKey = request.trackKey,
                title = request.title,
                artist = request.artist,
                durationMs = request.durationMs
            )
            session.send(Frame.Text(WireJson.encodeToString<WireMessage>(frame)))
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } catch (_: Throwable) {
            null
        } finally {
            pendingLyricRequests.remove(request.requestId)
        }
    }

    private suspend fun handleClientSession(session: DefaultWebSocketServerSession) {
        val remoteIp = runCatching { session.call.request.local.remoteAddress }.getOrDefault("")
        val isLoopback = isLoopbackAddress(remoteIp)
        var authenticated = false
        var clientLabel = ""

        try {
            for (frame in session.incoming) {
                if (frame !is Frame.Text) continue
                val msg = runCatching { WireJson.decodeFromString<WireMessage>(frame.readText()) }.getOrNull()
                    ?: continue

                if (!authenticated) {
                    if (msg is WireMessage.Hello) {
                        val expectedPin = pairingTokenProvider()
                        val valid = msg.token == expectedPin || (isLoopback && msg.token.isBlank())
                        if (valid) {
                            authenticated = true
                            clientLabel = msg.clientName.ifBlank { "Android 伴侣" }
                            activeSession.getAndSet(session)?.let { old ->
                                scope.launch {
                                    runCatching { old.close(CloseReason(CloseReason.Codes.NORMAL, "Replaced")) }
                                }
                            }
                            updateConnectionInfo(
                                _connectionInfo.value.copy(
                                    isConnected = true,
                                    clientName = clientLabel,
                                    transportLabel = if (isLoopback) "USB (127.0.0.1)" else "Wi-Fi ($remoteIp)"
                                )
                            )
                            session.send(Frame.Text(WireJson.encodeToString<WireMessage>(WireMessage.HelloAck(true))))
                        } else {
                            session.send(
                                Frame.Text(
                                    WireJson.encodeToString<WireMessage>(
                                        WireMessage.HelloAck(false, reason = "PIN 配对码不匹配")
                                    )
                                )
                            )
                            session.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Invalid PIN"))
                            return
                        }
                    }
                    continue
                }

                when (msg) {
                    is WireMessage.TrackFrame -> onTrackReceived(msg.toMetadata())
                    is WireMessage.StateFrame -> onStateReceived(msg.toPlaybackState(currentMonoTimeMs()))
                    is WireMessage.LyricResFrame -> {
                        pendingLyricRequests.remove(msg.requestId)?.complete(msg.toPayload())
                    }
                    is WireMessage.PingFrame -> {
                        session.send(Frame.Text(WireJson.encodeToString<WireMessage>(WireMessage.PongFrame(msg.ts))))
                    }
                    else -> Unit
                }
            }
        } finally {
            if (activeSession.compareAndSet(session, null)) {
                updateConnectionInfo(
                    _connectionInfo.value.copy(
                        isConnected = false,
                        clientName = "",
                        transportLabel = ""
                    )
                )
            }
        }
    }

    private fun updateConnectionInfo(next: ServerConnectionInfo) {
        _connectionInfo.value = next
        onConnectionChanged(next)
    }

    private fun startMdns(port: Int, lanIp: String) {
        runCatching {
            val addr = Inet4Address.getByName(lanIp)
            val dns = JmDNS.create(addr, "SyncLyric-PC")
            val info = ServiceInfo.create(
                "_synclyric._tcp.local.",
                "SyncLyric-PC",
                port,
                "path=/ws"
            )
            dns.registerService(info)
            jmdns = dns
        }
    }

    companion object {
        fun isLoopbackAddress(ip: String): Boolean =
            ip == "127.0.0.1" || ip == "::1" || ip == "0:0:0:0:0:0:0:1"

        fun detectBestLanIpv4(): String? {
            return runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces().toList()
                val candidates = interfaces
                    .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                    .flatMap { iface ->
                        iface.inetAddresses.toList()
                            .filterIsInstance<Inet4Address>()
                            .filter { !it.isLoopbackAddress && it.isSiteLocalAddress }
                            .map { iface.displayName.lowercase() to it.hostAddress }
                    }
                // Prefer physical Wi-Fi / Ethernet over virtual adapters (WSL, VMware, VirtualBox)
                val preferred = candidates.firstOrNull { (name, _) ->
                    !name.contains("vmware") && !name.contains("virtual") &&
                        !name.contains("vethernet") && !name.contains("hyper-v") &&
                        !name.contains("wsl")
                }
                preferred?.second ?: candidates.firstOrNull()?.second
            }.getOrNull()
        }
    }
}
