package com.synclyric.android.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.synclyric.android.discovery.LanServerDiscovery
import com.synclyric.android.media.ActiveMediaSessionMonitor
import com.synclyric.android.media.MediaBridgeRepository
import com.synclyric.android.service.SyncForegroundService
import com.synclyric.android.transport.BleGattServerTransport
import com.synclyric.protocol.PairingUriParser
import com.synclyric.protocol.PlayStatus
import android.widget.Toast
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import java.util.Locale

private val AndroidDarkColors = darkColorScheme(
    primary = Color(0xFF38BDF8),
    secondary = Color(0xFF818CF8),
    background = Color(0xFF0F172A),
    surface = Color(0xFF1E293B),
    onBackground = Color(0xFFF1F5F9),
    onSurface = Color(0xFFF1F5F9)
)

class MainActivity : ComponentActivity() {
    private val incomingPairingUri = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        intent?.dataString?.let { incomingPairingUri.value = it }
        setContent {
            val pendingUri by incomingPairingUri.collectAsState()
            MaterialTheme(colorScheme = AndroidDarkColors) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    CompanionScreen(
                        incomingUri = pendingUri,
                        onConsumeIncomingUri = { incomingPairingUri.value = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.dataString?.let { incomingPairingUri.value = it }
    }
}

private const val DEFAULT_SERVER_PORT = 18421

private enum class AndroidTransportMode {
    BLE,
    WIFI,
    USB
}

@Composable
private fun CompanionScreen(
    incomingUri: String?,
    onConsumeIncomingUri: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefs = remember { context.getSharedPreferences("synclyric_prefs", Context.MODE_PRIVATE) }

    val initialMode = remember {
        val raw = prefs.getString("transport_mode", null)
        when {
            raw != null -> runCatching { AndroidTransportMode.valueOf(raw) }.getOrDefault(AndroidTransportMode.WIFI)
            prefs.getBoolean("use_usb", false) -> AndroidTransportMode.USB
            else -> AndroidTransportMode.WIFI
        }
    }
    var transportMode by remember { mutableStateOf(initialMode) }
    var hostInput by remember { mutableStateOf(prefs.getString("host", "").orEmpty()) }
    val savedPortInt = prefs.getString("port", DEFAULT_SERVER_PORT.toString())?.toIntOrNull()
    val initialPortStr = if (savedPortInt != null && savedPortInt in 1024..65535) {
        savedPortInt.toString()
    } else {
        DEFAULT_SERVER_PORT.toString()
    }
    var portInput by remember { mutableStateOf(initialPortStr) }
    var pinInput by remember { mutableStateOf(prefs.getString("pin", "").orEmpty()) }

    fun startSyncService(
        mode: AndroidTransportMode,
        targetHost: String,
        targetPort: Int,
        targetPin: String
    ) {
        val isUsb = mode == AndroidTransportMode.USB
        val editor = prefs.edit()
            .putString("transport_mode", mode.name)
            .putBoolean("use_usb", isUsb)
            .putBoolean("auto_sync_enabled", true)
            .putString("host", if (mode == AndroidTransportMode.WIFI) targetHost else hostInput.trim())
            .putString("pin", if (mode == AndroidTransportMode.WIFI) targetPin else pinInput.trim())
        if (mode == AndroidTransportMode.WIFI) {
            editor.putString("port", targetPort.toString())
        }
        editor.apply()

        val startIntent = Intent(context, SyncForegroundService::class.java).apply {
            action = SyncForegroundService.ACTION_START
            putExtra(SyncForegroundService.EXTRA_MODE, mode.name)
            putExtra(SyncForegroundService.EXTRA_HOST, targetHost)
            putExtra(SyncForegroundService.EXTRA_PORT, targetPort)
            putExtra(SyncForegroundService.EXTRA_PIN, targetPin)
        }
        ContextCompat.startForegroundService(context, startIntent)
    }

    fun applyPairingUri(raw: String) {
        val parsed = PairingUriParser.parse(raw)
        if (parsed == null) {
            Toast.makeText(context, "无效的配对二维码：$raw", Toast.LENGTH_SHORT).show()
            return
        }
        transportMode = AndroidTransportMode.WIFI
        hostInput = parsed.host
        portInput = parsed.port.toString()
        pinInput = parsed.token
        MediaBridgeRepository.appendLog("扫码识别成功: ${parsed.host}:${parsed.port}")
        Toast.makeText(context, "配对成功，正在连接 ${parsed.host}:${parsed.port}", Toast.LENGTH_SHORT).show()
        startSyncService(AndroidTransportMode.WIFI, parsed.host, parsed.port, parsed.token)
    }

    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents ?: return@rememberLauncherForActivityResult
        applyPairingUri(contents)
    }

    LaunchedEffect(incomingUri) {
        val uri = incomingUri ?: return@LaunchedEffect
        onConsumeIncomingUri()
        applyPairingUri(uri)
    }

    var hasNotifListener by remember { mutableStateOf(ActiveMediaSessionMonitor.isNotificationAccessGranted(context)) }
    var ignoringBattery by remember { mutableStateOf(isIgnoringBatteryOptimizations(context)) }
    var hasPostNotif by remember { mutableStateOf(hasPostNotificationPermission(context)) }
    var hasBlePerm by remember { mutableStateOf(BleGattServerTransport.hasBlePermissions(context)) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPostNotif = granted
    }

    val blePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasBlePerm = BleGattServerTransport.hasBlePermissions(context)
    }

    val discovery = remember { LanServerDiscovery(context) }
    val discoveredServers by discovery.servers.collectAsState()

    DisposableEffect(lifecycleOwner) {
        discovery.start()
        if (ActiveMediaSessionMonitor.isNotificationAccessGranted(context)) {
            ActiveMediaSessionMonitor.ensureStarted(context, forceRefresh = true)
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotifListener = ActiveMediaSessionMonitor.isNotificationAccessGranted(context)
                ignoringBattery = isIgnoringBatteryOptimizations(context)
                hasPostNotif = hasPostNotificationPermission(context)
                hasBlePerm = BleGattServerTransport.hasBlePermissions(context)
                if (hasNotifListener) {
                    ActiveMediaSessionMonitor.ensureStarted(context, forceRefresh = true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            discovery.stop()
        }
    }

    val currentTrack by MediaBridgeRepository.currentTrack.collectAsState()
    val currentState by MediaBridgeRepository.currentState.collectAsState()
    val syncStatus by MediaBridgeRepository.syncStatus.collectAsState()
    val logs by MediaBridgeRepository.logs.collectAsState()

    LaunchedEffect(Unit) {
        if (incomingUri == null &&
            prefs.getBoolean("auto_sync_enabled", false) &&
            !MediaBridgeRepository.syncStatus.value.running
        ) {
            when (transportMode) {
                AndroidTransportMode.USB -> {
                    startSyncService(AndroidTransportMode.USB, "127.0.0.1", DEFAULT_SERVER_PORT, "")
                }
                AndroidTransportMode.WIFI -> {
                    val savedHost = hostInput.trim()
                    val savedPin = pinInput.trim()
                    if (savedHost.isNotBlank() && savedPin.isNotBlank()) {
                        val validPort = portInput.trim().toIntOrNull()?.takeIf { it in 1024..65535 }
                            ?: DEFAULT_SERVER_PORT
                        startSyncService(AndroidTransportMode.WIFI, savedHost, validPort, savedPin)
                    }
                }
                AndroidTransportMode.BLE -> {
                    if (hasBlePerm) {
                        startSyncService(AndroidTransportMode.BLE, "", DEFAULT_SERVER_PORT, "")
                    }
                }
            }
        }
    }

    var displayPositionMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(currentState, currentTrack) {
        val st = currentState
        val dur = currentTrack?.durationMs ?: 0L
        if (st == null) {
            displayPositionMs = 0L
            return@LaunchedEffect
        }
        fun computeLivePosition(): Long {
            val raw = if (st.status == PlayStatus.PLAYING && st.capturedAtMonoMs > 0L) {
                val elapsed = (SystemClock.elapsedRealtime() - st.capturedAtMonoMs).coerceAtLeast(0L)
                st.positionMs + (elapsed * st.playbackRate).toLong()
            } else {
                st.positionMs
            }
            return if (dur > 0L) raw.coerceIn(0L, dur) else raw.coerceAtLeast(0L)
        }
        displayPositionMs = computeLivePosition()
        while (isActive && st.status == PlayStatus.PLAYING) {
            delay(500L)
            displayPositionMs = computeLivePosition()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("SyncLyric 伴侣", fontSize = 22.sp, fontWeight = FontWeight.Bold)

        // 1. Permissions checklist
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("权限与后台健康检查", fontWeight = FontWeight.SemiBold)
                PermissionRow(
                    title = "通知使用权（读取媒体播放状态）",
                    granted = hasNotifListener,
                    onRequest = {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                )
                PermissionRow(
                    title = "忽略电池优化（防止息屏断连）",
                    granted = ignoringBattery,
                    onRequest = {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        runCatching { context.startActivity(intent) }.onFailure {
                            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }
                    }
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    PermissionRow(
                        title = "通知权限（常驻同步提示）",
                        granted = hasPostNotif,
                        onRequest = { notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PermissionRow(
                        title = "蓝牙广播与连接权限（纯蓝牙免网络模式）",
                        granted = hasBlePerm,
                        onRequest = {
                            blePermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.BLUETOOTH_ADVERTISE,
                                    Manifest.permission.BLUETOOTH_CONNECT
                                )
                            )
                        }
                    )
                }
            }
        }

        // 2. Live captured media
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("本机媒体捕获状态", fontWeight = FontWeight.SemiBold)
                    if (hasNotifListener) {
                        TextButton(
                            onClick = { ActiveMediaSessionMonitor.ensureStarted(context, forceRefresh = true) }
                        ) {
                            Text("重新检测")
                        }
                    }
                }
                if (currentTrack == null) {
                    Text("暂未检测到正在播放的音乐（打开网易云/QQ/Apple Music 播放任意歌曲即可）", fontSize = 13.sp, color = Color(0xFF94A3B8))
                } else {
                    Text("${currentTrack?.title} - ${currentTrack?.artist}", fontWeight = FontWeight.Medium, color = Color(0xFF38BDF8))
                    val statusLabel = when (currentState?.status) {
                        PlayStatus.PLAYING -> "播放中"
                        PlayStatus.PAUSED -> "已暂停"
                        else -> "已停止"
                    }
                    val durationMs = currentTrack?.durationMs ?: 0L
                    Text(
                        "$statusLabel · ${formatTimeMs(displayPositionMs)} / ${formatTimeMs(durationMs)}",
                        fontSize = 12.sp,
                        color = Color(0xFF94A3B8)
                    )
                    if (durationMs > 0L) {
                        LinearProgressIndicator(
                            progress = { (displayPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(4.dp)
                        )
                    }
                }
            }
        }

        // 3. Connection config
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("连接电脑端", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = transportMode == AndroidTransportMode.BLE,
                        onClick = { transportMode = AndroidTransportMode.BLE },
                        label = { Text("蓝牙 BLE") }
                    )
                    FilterChip(
                        selected = transportMode == AndroidTransportMode.WIFI,
                        onClick = { transportMode = AndroidTransportMode.WIFI },
                        label = { Text("局域网 Wi-Fi") }
                    )
                    FilterChip(
                        selected = transportMode == AndroidTransportMode.USB,
                        onClick = { transportMode = AndroidTransportMode.USB },
                        label = { Text("USB 数据线") }
                    )
                }

                when (transportMode) {
                    AndroidTransportMode.BLE -> {
                        Text(
                            "无需 Wi-Fi 与 USB 线！开启后手机作为蓝牙低功耗 (BLE) 外设广播，Windows 电脑端扫描连接后即可实时同步并支持纯蓝牙 Gzip 手机代查歌词。",
                            fontSize = 12.sp,
                            color = Color(0xFF7DD3FC)
                        )
                        if (!hasBlePerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            OutlinedButton(
                                onClick = {
                                    blePermissionLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.BLUETOOTH_ADVERTISE,
                                            Manifest.permission.BLUETOOTH_CONNECT
                                        )
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("一键授予蓝牙广播与连接权限")
                            }
                        }
                    }
                    AndroidTransportMode.USB -> {
                        Text(
                            "请在电脑端点击「一键配置 USB adb reverse」，即可直接连接 127.0.0.1:$DEFAULT_SERVER_PORT（固定端口，无需输入 PIN）。",
                            fontSize = 12.sp,
                            color = Color(0xFF7DD3FC)
                        )
                    }
                    AndroidTransportMode.WIFI -> {
                        OutlinedButton(
                            onClick = {
                                val options = ScanOptions().apply {
                                    setCaptureActivity(QrScanActivity::class.java)
                                    setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                    setPrompt("对准电脑端 SyncLyric 管理面板上的二维码")
                                    setBeepEnabled(false)
                                    setOrientationLocked(true)
                                }
                                scanLauncher.launch(options)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("扫码配对电脑（一扫即连）")
                        }

                        if (discoveredServers.isNotEmpty()) {
                            Text("局域网自动发现的电脑：", fontSize = 12.sp, color = Color(0xFF94A3B8))
                            discoveredServers.forEach { srv ->
                                Surface(
                                    color = Color(0xFF0F172A),
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        hostInput = srv.host
                                        portInput = srv.port.toString()
                                    }
                                ) {
                                    Text(
                                        "${srv.name} (${srv.host}:${srv.port}) — 点击填入",
                                        modifier = Modifier.padding(10.dp),
                                        fontSize = 13.sp,
                                        color = Color(0xFF38BDF8)
                                    )
                                }
                            }
                        }
                        OutlinedTextField(
                            value = hostInput,
                            onValueChange = { hostInput = it },
                            label = { Text("电脑 IP 地址（如 192.168.1.20）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = portInput,
                                onValueChange = { input ->
                                    portInput = input.filter { it.isDigit() }.take(5)
                                },
                                label = { Text("端口") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = pinInput,
                                onValueChange = { pinInput = it },
                                label = { Text("6位配对 PIN") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = {
                            if (syncStatus.running) {
                                prefs.edit().putBoolean("auto_sync_enabled", false).apply()
                                val stopIntent = Intent(context, SyncForegroundService::class.java).apply {
                                    action = SyncForegroundService.ACTION_STOP
                                }
                                context.startService(stopIntent)
                            } else {
                                when (transportMode) {
                                    AndroidTransportMode.BLE -> {
                                        startSyncService(AndroidTransportMode.BLE, "", DEFAULT_SERVER_PORT, "")
                                    }
                                    AndroidTransportMode.USB -> {
                                        startSyncService(AndroidTransportMode.USB, "127.0.0.1", DEFAULT_SERVER_PORT, "")
                                    }
                                    AndroidTransportMode.WIFI -> {
                                        val parsed = portInput.trim().toIntOrNull()
                                        val targetPort = if (parsed != null && parsed in 1024..65535) {
                                            parsed
                                        } else {
                                            portInput = DEFAULT_SERVER_PORT.toString()
                                            DEFAULT_SERVER_PORT
                                        }
                                        startSyncService(AndroidTransportMode.WIFI, hostInput.trim(), targetPort, pinInput.trim())
                                    }
                                }
                            }
                        },
                        enabled = syncStatus.running ||
                            (transportMode == AndroidTransportMode.BLE && hasBlePerm) ||
                            transportMode == AndroidTransportMode.USB ||
                            (transportMode == AndroidTransportMode.WIFI && hostInput.isNotBlank() && pinInput.isNotBlank()),
                        colors = if (syncStatus.running) {
                            ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val buttonText = when {
                            syncStatus.running -> "停止同步"
                            transportMode == AndroidTransportMode.BLE && !hasBlePerm -> "请先授予蓝牙权限"
                            transportMode == AndroidTransportMode.BLE -> "开启蓝牙 BLE 后台同步"
                            else -> "开始后台同步"
                        }
                        Text(buttonText)
                    }
                }

                Text(
                    "连接状态：${syncStatus.statusText}",
                    fontSize = 13.sp,
                    color = if (syncStatus.connected) Color(0xFF4ADE80) else Color(0xFFFBBF24)
                )
            }
        }

        // 4. Logs (including Mobile-Assisted Fetch logs)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("运行与手机代查日志", fontWeight = FontWeight.SemiBold)
                if (logs.isEmpty()) {
                    Text("暂无日志", fontSize = 12.sp, color = Color(0xFF94A3B8))
                } else {
                    logs.take(10).forEach { entry ->
                        Text(entry, fontSize = 12.sp, color = Color(0xFFCBD5E1))
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PermissionRow(
    title: String,
    granted: Boolean,
    onRequest: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp)
            Text(
                if (granted) "已授权" else "未授权",
                fontSize = 12.sp,
                color = if (granted) Color(0xFF4ADE80) else Color(0xFFFBBF24)
            )
        }
        if (!granted) {
            OutlinedButton(onClick = onRequest) {
                Text("去开启")
            }
        }
    }
}

private fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}

private fun hasPostNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
}

private fun formatTimeMs(ms: Long): String {
    val totalSec = (ms / 1_000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d", min, sec)
}
