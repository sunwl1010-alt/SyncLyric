package com.synclyric.desktop.ui.panel

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import com.synclyric.desktop.ui.DesktopIcons
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import com.synclyric.desktop.state.DesktopAppController
import com.synclyric.desktop.state.DesktopUiState
import com.synclyric.desktop.transport.BleDeviceKind
import com.synclyric.desktop.transport.BleDiscoveredDevice
import com.synclyric.desktop.ui.QrCodeGenerator
import com.synclyric.protocol.LyricDisplayMode
import com.synclyric.protocol.LyricFetchMode
import com.synclyric.protocol.PlayStatus
import com.synclyric.protocol.RemoteCommand
import kotlin.math.roundToInt

private val AppDarkColors = darkColorScheme(
    primary = Color(0xFF38BDF8),
    secondary = Color(0xFF818CF8),
    background = Color(0xFF0F172A),
    surface = Color(0xFF1E293B),
    onBackground = Color(0xFFF1F5F9),
    onSurface = Color(0xFFF1F5F9)
)

@Composable
fun ControlPanelWindow(
    state: DesktopUiState,
    controller: DesktopAppController
) {
    if (!state.panelOpen) return

    val windowState = rememberWindowState(size = DpSize(760.dp, 620.dp))
    Window(
        onCloseRequest = { controller.closeControlPanel() },
        title = "SyncLyric 管理面板",
        state = windowState
    ) {
        LaunchedEffect(state.activationNonce) {
            if ((window.extendedState and java.awt.Frame.ICONIFIED) != 0) {
                window.extendedState = window.extendedState and java.awt.Frame.ICONIFIED.inv()
            }
            window.toFront()
            window.requestFocus()
        }

        MaterialTheme(colorScheme = AppDarkColors) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                var selectedTab by remember { mutableStateOf(0) }
                val tabs = listOf("连接配对", "歌词与控播", "手动换词", "设置")

                Column(modifier = Modifier.fillMaxSize()) {
                    TopStatusHeader(state, controller)
                    TabRow(selectedTabIndex = selectedTab) {
                        tabs.forEachIndexed { idx, title ->
                            Tab(
                                selected = selectedTab == idx,
                                onClick = { selectedTab = idx },
                                text = { Text(title) }
                            )
                        }
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(16.dp)) {
                        when (selectedTab) {
                            0 -> ConnectionTab(state, controller)
                            1 -> LyricsAndControlsTab(state, controller)
                            2 -> ManualSearchTab(state, controller)
                            3 -> SettingsTab(state, controller)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopStatusHeader(state: DesktopUiState, controller: DesktopAppController) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF162033))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            val standbySuffix = state.connection.standbyLabel.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            Text(
                text = if (state.connection.isConnected) {
                    "已连接：${state.connection.clientName} (${state.connection.transportLabel})$standbySuffix"
                } else if (state.isDemoMode) {
                    "试听模拟模式运行中"
                } else {
                    "等待手机连接 · 端口 ${state.connection.boundPort}"
                },
                fontWeight = FontWeight.Bold,
                color = if (state.connection.isConnected || state.isDemoMode) Color(0xFF4ADE80) else Color(0xFFFBBF24)
            )
            val trackDesc = state.currentTrack?.let { "${it.title} - ${it.artist}" } ?: "当前无播放曲目"
            Text(text = trackDesc, fontSize = 13.sp, color = Color(0xFF94A3B8))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { controller.toggleOverlayLock() }) {
                Text(if (state.settings.overlayLocked) "解锁悬浮窗" else "锁定穿透")
            }
            OutlinedButton(onClick = { controller.toggleOverlayVisibility() }) {
                Text(if (state.settings.overlayVisible) "隐藏歌词" else "显示歌词")
            }
        }
    }
}

@Composable
private fun ConnectionTab(state: DesktopUiState, controller: DesktopAppController) {
    val qrBitmap = remember(state.pairingQrPayload) { QrCodeGenerator.generate(state.pairingQrPayload) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (state.bluetoothLyricsWarning) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF7C2D12))) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "检测到手机歌名正在被「车载蓝牙歌词」高频替换，已暂停误搜，请在手机音乐软件中关闭蓝牙歌词开关。",
                        modifier = Modifier.weight(1f),
                        fontSize = 13.sp
                    )
                    TextButton(onClick = { controller.dismissBluetoothWarning() }) {
                        Text("知道了")
                    }
                }
            }
        }

        if (!state.settings.overlayVisible) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1E3A5F))) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "桌面悬浮歌词当前处于隐藏状态，按 Ctrl+Alt+L 或点击右侧即可恢复显示。",
                        modifier = Modifier.weight(1f),
                        fontSize = 13.sp,
                        color = Color(0xFFE0F2FE)
                    )
                    TextButton(onClick = { controller.toggleOverlayVisibility() }) {
                        Text("立即显示")
                    }
                }
            }
        }

        BleConnectionCard(state = state, controller = controller)

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (qrBitmap != null) {
                    Image(
                        bitmap = qrBitmap,
                        contentDescription = "配对二维码",
                        modifier = Modifier.size(160.dp).background(Color.White, RoundedCornerShape(8.dp)).padding(6.dp)
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                    Text("局域网 Wi-Fi 配对信息", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text("电脑 IP：${state.connection.lanIp}:${state.connection.boundPort}")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("配对 PIN：${state.settings.pairingToken}", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Spacer(Modifier.width(8.dp))
                        IconButton(onClick = { controller.regeneratePairingPin() }) {
                            Icon(DesktopIcons.Refresh, contentDescription = "刷新 PIN")
                        }
                    }
                    Text(
                        "用手机端「扫码配对」或手机自带相机扫码即可一扫即连；也可自动发现后手动填 PIN。",
                        fontSize = 12.sp,
                        color = Color(0xFF94A3B8)
                    )
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("USB 数据线直连（完全无视公司内网隔离与防火墙）", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { controller.setupAdbReverse() }) {
                        Icon(DesktopIcons.Usb, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("一键配置 USB adb reverse")
                    }
                    OutlinedButton(onClick = { controller.toggleDemoTrack() }) {
                        Text(if (state.isDemoMode) "停止试听模拟" else "试听模拟歌曲（无需手机测试）")
                    }
                }
                if (state.adbStatusMessage.isNotBlank()) {
                    Text(state.adbStatusMessage, fontSize = 13.sp, color = Color(0xFF7DD3FC))
                }
            }
        }
    }
}

@Composable
private fun BleConnectionCard(state: DesktopUiState, controller: DesktopAppController) {
    val ble = state.bleState
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        DesktopIcons.Bluetooth,
                        contentDescription = null,
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.size(18.dp)
                    )
                    Text("蓝牙 BLE 直连（iPhone 免装 App / Android 纯蓝牙）", fontWeight = FontWeight.SemiBold)
                }
                Text(
                    text = if (ble.adapterAvailable) "适配器就绪" else "未检测到蓝牙适配器",
                    fontSize = 12.sp,
                    color = if (ble.adapterAvailable) Color(0xFF4ADE80) else Color(0xFFFBBF24)
                )
            }

            Text(
                text = ble.statusMessage.ifBlank { ble.adapterMessage },
                fontSize = 13.sp,
                color = Color(0xFFCBD5E1)
            )

            if (ble.lastError.isNotBlank()) {
                Text(ble.lastError, fontSize = 12.sp, color = Color(0xFFFCA5A5))
            }

            ble.connectedDevice?.let { dev ->
                val kindDesc = when (ble.connectedKind) {
                    BleDeviceKind.IOS_AMS -> "iPhone BLE AMS"
                    BleDeviceKind.ANDROID_SYNCLYRIC -> "Android BLE GATT"
                    else -> "BLE 已连接"
                }
                Surface(
                    color = Color(0xFF0F172A),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${dev.name} (${dev.address})", fontWeight = FontWeight.Medium, color = Color(0xFF4ADE80))
                            Text("$kindDesc · MTU ${ble.negotiatedMtu}", fontSize = 12.sp, color = Color(0xFF94A3B8))
                        }
                        OutlinedButton(onClick = { controller.disconnectBleDevice() }) {
                            Text("断开蓝牙")
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { if (ble.isScanning) controller.stopBleScan() else controller.startBleScan() },
                        enabled = ble.sidecarRunning && ble.adapterAvailable
                    ) {
                        Text(if (ble.isScanning) "停止扫描" else "扫描蓝牙设备")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("自动重连上次设备", fontSize = 12.sp, color = Color(0xFFCBD5E1))
                    Switch(
                        checked = state.settings.bleAutoReconnect,
                        onCheckedChange = { controller.setBleAutoReconnect(it) }
                    )
                }
            }

            if (ble.discoveredDevices.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ble.discoveredDevices.take(6).forEach { dev: BleDiscoveredDevice ->
                        val kindLabel = when (dev.kind) {
                            BleDeviceKind.ANDROID_SYNCLYRIC -> "Android SyncLyric"
                            BleDeviceKind.IOS_AMS -> "iPhone BLE"
                            BleDeviceKind.IOS_CLASSIC -> "经典蓝牙 · 未发现 BLE"
                            BleDeviceKind.PAIRED_BLE -> "已配对蓝牙"
                            BleDeviceKind.UNKNOWN -> "BLE 设备"
                        }
                        val signalText = if (dev.paired) "已配对" else "RSSI ${dev.rssi} dBm"
                        val isCurrent = ble.connectedDevice?.address?.equals(dev.address, ignoreCase = true) == true
                        Surface(
                            color = Color(0xFF0F172A),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(dev.name, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                    Text(
                                        "${dev.address} · $kindLabel · $signalText",
                                        fontSize = 11.sp,
                                        color = Color(0xFF94A3B8)
                                    )
                                }
                                Button(
                                    onClick = { controller.connectBleDevice(dev) },
                                    enabled = ble.adapterAvailable
                                ) {
                                    Text(if (isCurrent) "重连" else "连接")
                                }
                            }
                        }
                    }
                }
            }

            Text(
                "iPhone 无需安装 App，先在 Windows「设置 → 蓝牙」配对后再点击扫描连接；Android 在伴侣 App 切至「蓝牙 BLE」即可免网络同步与手机代查歌词。",
                fontSize = 12.sp,
                color = Color(0xFF94A3B8)
            )
        }
    }
}

@Composable
private fun LyricsAndControlsTab(state: DesktopUiState, controller: DesktopAppController) {
    val lines = state.parsedLyrics?.lines.orEmpty()
    val listState = rememberLazyListState()

    LaunchedEffect(state.activeLineIndex) {
        if (state.activeLineIndex >= 0 && state.activeLineIndex < lines.size) {
            listState.animateScrollToItem((state.activeLineIndex - 2).coerceAtLeast(0))
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { controller.sendRemoteCommand(RemoteCommand.PREVIOUS) }) {
                    Icon(DesktopIcons.SkipPrevious, "上一首")
                }
                IconButton(onClick = { controller.sendRemoteCommand(RemoteCommand.TOGGLE_PLAY_PAUSE) }) {
                    Icon(
                        if (state.playStatus == PlayStatus.PLAYING) DesktopIcons.Pause else DesktopIcons.Play,
                        "播放/暂停"
                    )
                }
                IconButton(onClick = { controller.sendRemoteCommand(RemoteCommand.NEXT) }) {
                    Icon(DesktopIcons.SkipNext, "下一首")
                }
                IconButton(onClick = { controller.sendRemoteCommand(RemoteCommand.VOLUME_DOWN) }) {
                    Icon(DesktopIcons.VolumeDown, "音量-")
                }
                IconButton(onClick = { controller.sendRemoteCommand(RemoteCommand.VOLUME_UP) }) {
                    Icon(DesktopIcons.VolumeUp, "音量+")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = state.settings.displayMode == LyricDisplayMode.BILINGUAL,
                    onClick = { controller.updateDisplayMode(LyricDisplayMode.BILINGUAL) },
                    label = { Text("双语") }
                )
                FilterChip(
                    selected = state.settings.displayMode == LyricDisplayMode.ORIGINAL_ONLY,
                    onClick = { controller.updateDisplayMode(LyricDisplayMode.ORIGINAL_ONLY) },
                    label = { Text("仅原文") }
                )
                FilterChip(
                    selected = state.settings.displayMode == LyricDisplayMode.TRANSLATED_ONLY,
                    onClick = { controller.updateDisplayMode(LyricDisplayMode.TRANSLATED_ONLY) },
                    label = { Text("仅译文") }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("时间轴微调 (${state.offsetMs} ms)：", fontSize = 13.sp)
            OutlinedButton(onClick = { controller.adjustOffset(-500L) }) { Text("-500ms") }
            OutlinedButton(onClick = { controller.adjustOffset(-100L) }) { Text("-100ms") }
            OutlinedButton(onClick = { controller.resetOffset() }) { Text("归零") }
            OutlinedButton(onClick = { controller.adjustOffset(100L) }) { Text("+100ms") }
            OutlinedButton(onClick = { controller.adjustOffset(500L) }) { Text("+500ms") }
            Spacer(Modifier.weight(1f))
            Text("词源：${state.sourceTier}", fontSize = 12.sp, color = Color(0xFF94A3B8))
        }

        HorizontalDivider()

        if (lines.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    if (state.isSearchingLyrics) "正在检索歌词..." else "暂无歌词，可在「手动换词」中指定或切换试听模式",
                    color = Color(0xFF94A3B8)
                )
            }
        } else {
            LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
                itemsIndexed(lines) { index, line ->
                    val isActive = index == state.activeLineIndex
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (isActive) Color(0x3338BDF8) else Color.Transparent, RoundedCornerShape(6.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = line.original.ifBlank { "♪" },
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                            color = if (isActive) Color(0xFF38BDF8) else Color(0xFFE2E8F0),
                            fontSize = if (isActive) 16.sp else 14.sp
                        )
                        if (!line.translated.isNullOrBlank()) {
                            Text(
                                text = line.translated!!,
                                color = if (isActive) Color(0xFFBAE6FD) else Color(0xFF94A3B8),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ManualSearchTab(state: DesktopUiState, controller: DesktopAppController) {
    var keyword by remember(state.currentTrack) {
        mutableStateOf(
            state.currentTrack?.let { "${it.title} ${it.artist}".trim() }.orEmpty()
        )
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it },
                label = { Text("输入歌名 / 歌手关键词") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { controller.searchManualLyrics(keyword) },
                enabled = !state.isManualSearching && keyword.isNotBlank()
            ) {
                Icon(DesktopIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("搜索")
            }
        }

        if (state.isManualSearching) {
            Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(state.manualCandidates) { _, scored ->
                    val c = scored.candidate
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth().clickable {
                            controller.bindManualCandidate(c)
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${c.title} - ${c.artist}", fontWeight = FontWeight.Medium)
                                Text(
                                    "来源: ${c.providerId} · 专辑: ${c.album.ifBlank { "-" }} · 时长: ${c.durationMs / 1000}s · 匹配分: ${scored.score.roundToInt()}",
                                    fontSize = 12.sp,
                                    color = Color(0xFF94A3B8)
                                )
                            }
                            Button(
                                onClick = { controller.bindManualCandidate(c) },
                                enabled = state.currentTrack != null
                            ) {
                                Text("绑定歌词")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(state: DesktopUiState, controller: DesktopAppController) {
    var offlineDir by remember(state.settings.offlineLrcDir) { mutableStateOf(state.settings.offlineLrcDir) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("受限办公网搜词策略", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = state.settings.fetchMode == LyricFetchMode.AUTO_FALLBACK,
                onClick = { controller.updateFetchMode(LyricFetchMode.AUTO_FALLBACK) },
                label = { Text("自动降级（推荐）") }
            )
            FilterChip(
                selected = state.settings.fetchMode == LyricFetchMode.ALWAYS_MOBILE,
                onClick = { controller.updateFetchMode(LyricFetchMode.ALWAYS_MOBILE) },
                label = { Text("始终手机代查") }
            )
            FilterChip(
                selected = state.settings.fetchMode == LyricFetchMode.DESKTOP_ONLY,
                onClick = { controller.updateFetchMode(LyricFetchMode.DESKTOP_ONLY) },
                label = { Text("仅电脑直连") }
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = offlineDir,
                onValueChange = { offlineDir = it },
                label = { Text("本地离线 .lrc 文件夹路径（可选，L0 优先检索）") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(onClick = { controller.updateOfflineLrcDir(offlineDir) }) {
                Text("保存")
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("悬浮歌词字号：${state.settings.fontSizeSp.roundToInt()} sp")
            Slider(
                value = state.settings.fontSizeSp,
                onValueChange = { controller.updateFontSize(it) },
                valueRange = 16f..40f,
                modifier = Modifier.weight(1f)
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("锁定悬浮窗（鼠标完全穿透）")
            Switch(checked = state.settings.overlayLocked, onCheckedChange = { controller.toggleOverlayLock() })
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("词源健康与 10 分钟熔断状态", fontWeight = FontWeight.Medium)
                    TextButton(onClick = { controller.resetCircuitBreakers() }) {
                        Text("重置所有熔断")
                    }
                }
                state.circuitStates.forEach { cs ->
                    val statusText = if (!cs.isOpen) {
                        "正常"
                    } else {
                        "熔断中 (${cs.reason}) · 剩余 ${cs.remainingMs / 1000}s"
                    }
                    Text("${cs.providerId}：$statusText", fontSize = 13.sp, color = if (cs.isOpen) Color(0xFFFCA5A5) else Color(0xFF86EFAC))
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(state.hotkeyStatusMessage.ifBlank { "全局快捷键" }, fontWeight = FontWeight.Medium)
                Text("Ctrl + Alt + L：老板键（秒隐 / 恢复悬浮歌词）", fontSize = 12.sp, color = Color(0xFF94A3B8))
                Text("Ctrl + Alt + K：切换锁定 / 鼠标穿透", fontSize = 12.sp, color = Color(0xFF94A3B8))
                Text("Ctrl + Alt + Space / Left / Right / Up / Down：播放暂停 / 上一首 / 下一首 / 音量调节", fontSize = 12.sp, color = Color(0xFF94A3B8))
            }
        }
    }
}
