package com.synclyric.desktop.ui.panel

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import com.synclyric.desktop.config.HotKeyAction
import com.synclyric.desktop.ui.DesktopIcons
import com.synclyric.desktop.ui.DesktopPalette
import com.synclyric.desktop.ui.DesktopTheme
import com.synclyric.desktop.ui.PanelCard
import com.synclyric.desktop.ui.timedLyricText
import com.synclyric.desktop.win32.Win32WindowHelper
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowScope
import androidx.compose.ui.window.WindowState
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
import java.awt.Cursor
import java.awt.Dimension
import javax.imageio.ImageIO
import kotlin.math.roundToInt

private enum class PanelPage(val label: String, val icon: ImageVector) {
    CONNECTION("连接设备", DesktopIcons.Bluetooth),
    PLAYBACK("播放与歌词", DesktopIcons.Play),
    SEARCH("手动换词", DesktopIcons.Search),
    SETTINGS("设置", DesktopIcons.Settings)
}

@Composable
fun ControlPanelWindow(state: DesktopUiState, controller: DesktopAppController) {
    if (!state.panelOpen) return

    val windowState = rememberWindowState(size = DpSize(960.dp, 720.dp))
    val appIcon = remember { loadAppIconPainter() }
    Window(
        onCloseRequest = { controller.closeControlPanel() },
        title = "SyncLyric 管理面板",
        icon = appIcon,
        undecorated = true,
        state = windowState
    ) {
        LaunchedEffect(window) {
            window.minimumSize = Dimension(760, 520)
            Win32WindowHelper.applyDarkWindowChrome(window)
        }
        LaunchedEffect(state.activationNonce) {
            if ((window.extendedState and java.awt.Frame.ICONIFIED) != 0) {
                window.extendedState = window.extendedState and java.awt.Frame.ICONIFIED.inv()
            }
            window.toFront()
            window.requestFocus()
        }

        val isMaximized = windowState.placement == WindowPlacement.Maximized
        DesktopTheme {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = DesktopPalette.canvas,
                border = if (isMaximized) null else BorderStroke(1.dp, DesktopPalette.line)
            ) {
                Box(Modifier.fillMaxSize()) {
                    var page by remember { mutableStateOf(PanelPage.CONNECTION) }
                    Column(Modifier.fillMaxSize()) {
                        CustomDarkTitleBar(
                            appIcon = appIcon,
                            isMaximized = isMaximized,
                            onMinimize = { windowState.isMinimized = true },
                            onToggleMaximize = {
                                windowState.placement = if (isMaximized) WindowPlacement.Floating else WindowPlacement.Maximized
                            },
                            onClose = { controller.closeControlPanel() }
                        )
                        HorizontalDivider(color = DesktopPalette.line)
                        Row(Modifier.weight(1f).fillMaxWidth()) {
                            PanelNavigation(page = page, appIcon = appIcon, onSelect = { page = it })
                            Box(Modifier.fillMaxHeight().width(1.dp).background(DesktopPalette.line))
                            Column(Modifier.weight(1f).fillMaxHeight()) {
                                PanelHeader(page, state, controller)
                                HorizontalDivider(color = DesktopPalette.line)
                                Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp)) {
                                    when (page) {
                                        PanelPage.CONNECTION -> ConnectionTab(state, controller)
                                        PanelPage.PLAYBACK -> LyricsAndControlsTab(state, controller)
                                        PanelPage.SEARCH -> ManualSearchTab(state, controller)
                                        PanelPage.SETTINGS -> SettingsTab(state, controller)
                                    }
                                }
                            }
                        }
                    }
                    if (!isMaximized) {
                        FramelessResizeEdges(windowState = windowState)
                    }
                }
            }
        }
    }
}

private fun loadAppIconPainter(): Painter? = runCatching {
    Thread.currentThread().contextClassLoader.getResourceAsStream("app-icon.png")?.use { stream ->
        val img = ImageIO.read(stream) ?: return null
        BitmapPainter(img.toComposeImageBitmap())
    }
}.getOrNull()

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WindowScope.CustomDarkTitleBar(
    appIcon: Painter?,
    isMaximized: Boolean,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onClose: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
            .background(DesktopPalette.navigation),
        verticalAlignment = Alignment.CenterVertically
    ) {
        WindowDraggableArea(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onDoubleClick = onToggleMaximize
                )
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (appIcon != null) {
                    Image(
                        painter = appIcon,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    "SyncLyric",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = DesktopPalette.text
                )
                Text(
                    "控制面板",
                    fontSize = 11.sp,
                    color = DesktopPalette.muted
                )
                Surface(
                    color = DesktopPalette.raised,
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        "1.3.0",
                        fontSize = 10.sp,
                        color = DesktopPalette.accent,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
        }

        TitleBarCaptionButton(
            kind = CaptionButtonKind.MINIMIZE,
            onClick = onMinimize
        )
        TitleBarCaptionButton(
            kind = if (isMaximized) CaptionButtonKind.RESTORE else CaptionButtonKind.MAXIMIZE,
            onClick = onToggleMaximize
        )
        TitleBarCaptionButton(
            kind = CaptionButtonKind.CLOSE,
            onClick = onClose
        )
    }
}

private enum class CaptionButtonKind {
    MINIMIZE,
    MAXIMIZE,
    RESTORE,
    CLOSE
}

@Composable
private fun TitleBarCaptionButton(kind: CaptionButtonKind, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bgColor = when {
        hovered && kind == CaptionButtonKind.CLOSE -> Color(0xFFC42B1C)
        hovered -> DesktopPalette.raised
        else -> Color.Transparent
    }
    val fgColor = if (hovered && kind == CaptionButtonKind.CLOSE) Color.White else DesktopPalette.muted

    Box(
        modifier = Modifier
            .width(44.dp)
            .height(36.dp)
            .background(bgColor)
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(10.dp)) {
            val stroke = 1.25f.dp.toPx()
            when (kind) {
                CaptionButtonKind.MINIMIZE -> {
                    val y = size.height / 2f
                    drawLine(fgColor, Offset(0f, y), Offset(size.width, y), strokeWidth = stroke)
                }
                CaptionButtonKind.MAXIMIZE -> {
                    drawRect(fgColor, Offset(0.5f, 0.5f), Size(size.width - 1f, size.height - 1f), style = Stroke(stroke))
                }
                CaptionButtonKind.RESTORE -> {
                    val backSize = size.width * 0.76f
                    drawLine(fgColor, Offset(size.width - backSize, 0f), Offset(size.width, 0f), strokeWidth = stroke)
                    drawLine(fgColor, Offset(size.width, 0f), Offset(size.width, backSize), strokeWidth = stroke)
                    drawRect(fgColor, Offset(0f, size.height - backSize), Size(backSize, backSize), style = Stroke(stroke))
                }
                CaptionButtonKind.CLOSE -> {
                    drawLine(fgColor, Offset(0f, 0f), Offset(size.width, size.height), strokeWidth = stroke)
                    drawLine(fgColor, Offset(size.width, 0f), Offset(0f, size.height), strokeWidth = stroke)
                }
            }
        }
    }
}

@Composable
private fun FramelessResizeEdges(windowState: WindowState) {
    val density = LocalDensity.current.density
    val minW = 760f
    val minH = 520f

    Box(Modifier.fillMaxSize()) {
        // Right edge
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .width(5.dp)
                .fillMaxHeight()
                .pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)))
                .pointerInput(density) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val nw = (windowState.size.width.value + dragAmount.x / density).coerceAtLeast(minW)
                        windowState.size = DpSize(nw.dp, windowState.size.height)
                    }
                }
        )
        // Bottom edge
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(5.dp)
                .pointerHoverIcon(PointerIcon(Cursor(Cursor.S_RESIZE_CURSOR)))
                .pointerInput(density) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val nh = (windowState.size.height.value + dragAmount.y / density).coerceAtLeast(minH)
                        windowState.size = DpSize(windowState.size.width, nh.dp)
                    }
                }
        )
        // Left edge
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .width(5.dp)
                .fillMaxHeight()
                .pointerHoverIcon(PointerIcon(Cursor(Cursor.W_RESIZE_CURSOR)))
                .pointerInput(density) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val dx = dragAmount.x / density
                        val candidateW = windowState.size.width.value - dx
                        if (candidateW >= minW) {
                            windowState.size = DpSize(candidateW.dp, windowState.size.height)
                            windowState.position = WindowPosition((windowState.position.x.value + dx).dp, windowState.position.y)
                        }
                    }
                }
        )
        // Bottom-right corner
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(12.dp)
                .pointerHoverIcon(PointerIcon(Cursor(Cursor.SE_RESIZE_CURSOR)))
                .pointerInput(density) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val nw = (windowState.size.width.value + dragAmount.x / density).coerceAtLeast(minW)
                        val nh = (windowState.size.height.value + dragAmount.y / density).coerceAtLeast(minH)
                        windowState.size = DpSize(nw.dp, nh.dp)
                    }
                }
        )
    }
}

@Composable
private fun PanelNavigation(page: PanelPage, appIcon: Painter?, onSelect: (PanelPage) -> Unit) {
    Column(
        Modifier.width(176.dp).fillMaxHeight().background(DesktopPalette.navigation).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (appIcon != null) {
                Image(
                    painter = appIcon,
                    contentDescription = null,
                    modifier = Modifier.size(34.dp).clip(RoundedCornerShape(9.dp))
                )
            } else {
                Box(
                    Modifier.size(34.dp).background(DesktopPalette.accent, RoundedCornerShape(9.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf(9, 17, 13).forEach { height ->
                            Box(Modifier.width(3.dp).height(height.dp).background(DesktopPalette.onAccent, RoundedCornerShape(2.dp)))
                        }
                    }
                }
            }
            Text("SyncLyric", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp)
        }
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PanelPage.entries.forEach { entry ->
                val selected = page == entry
                val ink = if (selected) DesktopPalette.accent else DesktopPalette.muted
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 46.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(if (selected) DesktopPalette.selected else Color.Transparent)
                        .selectable(selected = selected, onClick = { onSelect(entry) }, role = Role.Tab)
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(entry.icon, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
                    Text(entry.label, color = ink, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
private fun PanelHeader(page: PanelPage, state: DesktopUiState, controller: DesktopAppController) {
    val connected = state.connection.isConnected || state.isDemoMode
    val status = when {
        state.connection.isConnected -> "${state.connection.clientName} · ${state.connection.transportLabel}" +
            state.connection.standbyLabel.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()
        state.isDemoMode -> "试听模式"
        else -> "等待手机连接"
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(page.label, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val color = if (connected) DesktopPalette.positive else DesktopPalette.outline
                Box(Modifier.size(7.dp).background(color, CircleShape))
                Text(status, style = MaterialTheme.typography.bodySmall, color = DesktopPalette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            state.currentTrack?.let { track ->
                Text(
                    text = listOf(track.title, track.artist).filter(String::isNotBlank).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        OutlinedButton(onClick = { controller.toggleOverlayLock() }) {
            Icon(
                if (state.settings.overlayLocked) DesktopIcons.Lock else DesktopIcons.LockOpen,
                contentDescription = null, modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(if (state.settings.overlayLocked) "解除穿透" else "锁定穿透")
        }
        FilledTonalButton(onClick = { controller.toggleOverlayVisibility() }) {
            Text(if (state.settings.overlayVisible) "隐藏歌词" else "显示歌词")
        }
    }
}

@Composable
private fun ConnectionTab(state: DesktopUiState, controller: DesktopAppController) {
    val qrBitmap = remember(state.pairingQrPayload) { QrCodeGenerator.generate(state.pairingQrPayload) }

    ScrollablePanel {
        if (state.bluetoothLyricsWarning) {
            Card(colors = CardDefaults.cardColors(containerColor = DesktopPalette.warningSurface)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "检测到手机歌名正在被「车载蓝牙歌词」高频替换，已暂停误搜，请在手机音乐软件中关闭蓝牙歌词开关。",
                        modifier = Modifier.weight(1f),
                        fontSize = 13.sp,
                        color = DesktopPalette.warning
                    )
                    TextButton(onClick = { controller.dismissBluetoothWarning() }) {
                        Text("知道了")
                    }
                }
            }
        }

        if (!state.settings.overlayVisible) {
            Card(colors = CardDefaults.cardColors(containerColor = DesktopPalette.selected)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = state.activeHotKeyLabel(HotKeyAction.TOGGLE_VISIBILITY)?.let {
                            "悬浮歌词已隐藏，按 $it 可恢复显示。"
                        } ?: "悬浮歌词已隐藏。",
                        modifier = Modifier.weight(1f),
                        fontSize = 13.sp,
                        color = DesktopPalette.text
                    )
                    TextButton(onClick = { controller.toggleOverlayVisibility() }) {
                        Text("立即显示")
                    }
                }
            }
        }

        BleConnectionCard(state = state, controller = controller)

        PanelCard(Modifier.fillMaxWidth()) {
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
                    Text("Wi-Fi 配对", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text("电脑 IP：${state.connection.lanIp}:${state.connection.boundPort}")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("配对 PIN：${state.settings.pairingToken}", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Spacer(Modifier.width(8.dp))
                        IconButton(onClick = { controller.regeneratePairingPin() }) {
                            Icon(DesktopIcons.Refresh, contentDescription = "刷新 PIN")
                        }
                    }
                    Text(
                        "在 Android 伴侣端扫码配对，或在发现电脑后输入 PIN。",
                        fontSize = 12.sp,
                        color = DesktopPalette.muted
                    )
                }
            }
        }

        PanelCard(Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Android USB 连接", fontWeight = FontWeight.SemiBold)
                Text(
                    "前置条件：电脑需已有 adb 环境（Android Platform-Tools 或已加入 PATH）且手机开启「USB 调试」并点允许；若他人电脑未装 adb，可改用手机「USB 网络共享」走上方局域网配对，或切到「蓝牙 BLE」。",
                    fontSize = 12.sp,
                    color = DesktopPalette.muted
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { controller.setupAdbReverse() }) {
                        Icon(DesktopIcons.Usb, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("配置 USB 连接")
                    }
                    OutlinedButton(onClick = { controller.toggleDemoTrack() }) {
                        Text(if (state.isDemoMode) "停止试听模拟" else "试听示例")
                    }
                }
                if (state.adbStatusMessage.isNotBlank()) {
                    Text(state.adbStatusMessage, fontSize = 13.sp, color = DesktopPalette.accent)
                }
            }
        }

        ConnectionGuideCard()
    }
}

@Composable
private fun ConnectionGuideCard() {
    var expanded by remember { mutableStateOf(true) }
    PanelCard(Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("使用场景与连接说明", fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起" else "展开", fontSize = 12.sp)
                }
            }
            if (expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GuideScenarioRow(
                        title = "1. iPhone / iPad（蓝牙直连 · 免装 App）",
                        detail = "适合有蓝牙或免驱 USB 蓝牙适配器的电脑。先在 Windows「设置 → 蓝牙」或「手机连接」完成低功耗蓝牙（BLE）配对，再点上方「扫描蓝牙设备」，连接带「可同步歌词」标签的 iPhone。"
                    )
                    GuideScenarioRow(
                        title = "2. Android 局域网 Wi-Fi（推荐日常使用）",
                        detail = "手机与电脑在同一 Wi-Fi 且未开启访客/AP 隔离时使用。手机安装 SyncLyric 伴侣 App 后扫上方二维码或输入 PIN 即可连接，支持同步歌曲、切歌与手机代查歌词。"
                    )
                    GuideScenarioRow(
                        title = "3. Android 纯蓝牙 BLE（无 Wi-Fi / 公司隔离最省心）",
                        detail = "手机和电脑不在同一局域网、且电脑没装 adb 时使用。在手机伴侣 App 切到「蓝牙 BLE」开启广播，再在上方扫描连接 SyncLyric 设备。"
                    )
                    GuideScenarioRow(
                        title = "4. Android USB 线连接（超稳低延迟）",
                        detail = "电脑已有 adb 时开启手机「USB 调试」后点击「配置 USB 连接」；若电脑无 adb，可在手机打开「USB 网络共享」后走上方 Wi-Fi/IP 配对。"
                    )
                    HorizontalDivider(color = DesktopPalette.line)
                    Text(
                        "桌面操作提示：未锁定时按住悬浮歌词任意处可平滑拖动位置；在「设置 → 悬浮歌词」可切换「隐蔽摸鱼 + 极简摸鱼条」，锁定穿透后不影响点击底层工作窗口，按全局热键可一键秒隐/控播。",
                        fontSize = 12.sp,
                        color = DesktopPalette.muted
                    )
                }
            }
        }
    }
}

@Composable
private fun GuideScenarioRow(title: String, detail: String) {
    Surface(
        color = DesktopPalette.inset,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = DesktopPalette.accent)
            Text(detail, fontSize = 12.sp, color = DesktopPalette.muted)
        }
    }
}

@Composable
private fun BleConnectionCard(state: DesktopUiState, controller: DesktopAppController) {
    val ble = state.bleState
    PanelCard(Modifier.fillMaxWidth()) {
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
                        tint = DesktopPalette.accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Text("蓝牙连接", fontWeight = FontWeight.SemiBold)
                }
                Text(
                    text = if (ble.adapterAvailable) "适配器就绪" else "未检测到蓝牙适配器",
                    fontSize = 12.sp,
                    color = if (ble.adapterAvailable) DesktopPalette.positive else DesktopPalette.warning
                )
            }

            Text(
                text = ble.statusMessage.ifBlank { ble.adapterMessage },
                fontSize = 13.sp,
                color = DesktopPalette.text
            )

            if (ble.lastError.isNotBlank()) {
                Text(ble.lastError, fontSize = 12.sp, color = DesktopPalette.error)
            }

            ble.connectedDevice?.let { dev ->
                val kindDesc = when (ble.connectedKind) {
                    BleDeviceKind.IOS_AMS -> "iPhone BLE AMS"
                    BleDeviceKind.ANDROID_SYNCLYRIC -> "Android BLE GATT"
                    else -> "BLE 已连接"
                }
                Surface(
                    color = DesktopPalette.inset,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${dev.name} (${dev.address})", fontWeight = FontWeight.Medium, color = DesktopPalette.positive)
                            Text("$kindDesc · MTU ${ble.negotiatedMtu}", fontSize = 12.sp, color = DesktopPalette.muted)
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
                    Text("自动重连上次设备", fontSize = 12.sp, color = DesktopPalette.text)
                    Switch(
                        checked = state.settings.bleAutoReconnect,
                        onCheckedChange = { controller.setBleAutoReconnect(it) }
                    )
                }
            }

            if (ble.discoveredDevices.isNotEmpty()) {
                var showOtherBle by remember { mutableStateOf(false) }
                val hasIosAms = ble.discoveredDevices.any { it.kind == BleDeviceKind.IOS_AMS } ||
                    ble.connectedKind == BleDeviceKind.IOS_AMS
                val primaryDevices = ble.discoveredDevices.filter { dev ->
                    dev.kind == BleDeviceKind.ANDROID_SYNCLYRIC ||
                        dev.kind == BleDeviceKind.IOS_AMS ||
                        dev.kind == BleDeviceKind.PAIRED_BLE ||
                        (dev.kind == BleDeviceKind.IOS_CLASSIC && !hasIosAms)
                }
                val otherDevices = ble.discoveredDevices.filter { dev ->
                    dev.kind == BleDeviceKind.UNKNOWN ||
                        (dev.kind == BleDeviceKind.IOS_CLASSIC && hasIosAms)
                }
                val visibleDevices = if (showOtherBle) {
                    primaryDevices + otherDevices.take(8)
                } else {
                    primaryDevices
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (visibleDevices.isEmpty()) {
                        Text(
                            "暂未发现已配对或专用 SyncLyric 设备，可点击下方展开附近其他蓝牙设备。",
                            fontSize = 12.sp,
                            color = DesktopPalette.muted
                        )
                    }
                    visibleDevices.forEach { dev: BleDiscoveredDevice ->
                        val kindLabel = when (dev.kind) {
                            BleDeviceKind.ANDROID_SYNCLYRIC -> "Android SyncLyric · 可直接同步"
                            BleDeviceKind.IOS_AMS -> "iPhone 媒体服务 (AMS) · 可直接同步"
                            BleDeviceKind.IOS_CLASSIC -> "仅系统经典蓝牙（仅支持音频，请配对 iPhone BLE）"
                            BleDeviceKind.PAIRED_BLE -> "系统已配对低功耗蓝牙"
                            BleDeviceKind.UNKNOWN -> "附近未配对 BLE 设备"
                        }
                        val signalText = if (dev.paired) "已配对" else "RSSI ${dev.rssi} dBm"
                        val isCurrent = ble.connectedDevice?.address?.equals(dev.address, ignoreCase = true) == true
                        val isLastUsed = state.settings.lastBleDeviceAddress.equals(dev.address, ignoreCase = true)
                        val isRecommended = dev.kind == BleDeviceKind.IOS_AMS || dev.kind == BleDeviceKind.ANDROID_SYNCLYRIC
                        Surface(
                            color = DesktopPalette.inset,
                            shape = RoundedCornerShape(8.dp),
                            border = if (isRecommended) BorderStroke(1.dp, DesktopPalette.accent.copy(alpha = 0.35f)) else null,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            dev.name,
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 13.sp,
                                            color = if (isRecommended) DesktopPalette.accent else DesktopPalette.text,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (isRecommended) {
                                            Surface(color = DesktopPalette.selected, shape = RoundedCornerShape(4.dp)) {
                                                Text(
                                                    "可同步歌词",
                                                    fontSize = 10.sp,
                                                    color = DesktopPalette.accent,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                        if (isLastUsed && !isCurrent) {
                                            Surface(color = DesktopPalette.raised, shape = RoundedCornerShape(4.dp)) {
                                                Text(
                                                    "上次连接",
                                                    fontSize = 10.sp,
                                                    color = DesktopPalette.muted,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        "${dev.address} · $kindLabel · $signalText",
                                        fontSize = 11.sp,
                                        color = DesktopPalette.muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                if (dev.kind == BleDeviceKind.IOS_CLASSIC) {
                                    OutlinedButton(
                                        onClick = { controller.connectBleDevice(dev) },
                                        enabled = ble.adapterAvailable
                                    ) {
                                        Text("检测")
                                    }
                                } else {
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
                    if (otherDevices.isNotEmpty()) {
                        TextButton(
                            onClick = { showOtherBle = !showOtherBle },
                            modifier = Modifier.align(Alignment.Start)
                        ) {
                            Text(
                                if (showOtherBle) "收起附近其他未识别设备 (${otherDevices.size})"
                                else "显示附近其他未识别设备 (${otherDevices.size})",
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            Text(
                "已默认过滤周围无关蓝牙广播；标有「可同步歌词」的设备即可直接连接（iPhone 需先在 Windows 完成 BLE 配对；Android 在伴侣端选「蓝牙 BLE」）。",
                fontSize = 12.sp,
                color = DesktopPalette.muted
            )
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun LyricsAndControlsTab(state: DesktopUiState, controller: DesktopAppController) {
    val lines = state.parsedLyrics?.lines.orEmpty()
    val listState = rememberLazyListState()

    LaunchedEffect(state.activeLineIndex) {
        if (state.activeLineIndex >= 0 && state.activeLineIndex < lines.size) {
            listState.animateScrollToItem((state.activeLineIndex - 2).coerceAtLeast(0))
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { controller.sendRemoteCommand(RemoteCommand.PREVIOUS) }) {
                    Icon(DesktopIcons.SkipPrevious, "上一首")
                }
                FilledIconButton(onClick = { controller.sendRemoteCommand(RemoteCommand.TOGGLE_PLAY_PAUSE) }) {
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

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Text("时间轴微调 (${state.offsetMs} ms)：", fontSize = 13.sp)
            OutlinedButton(onClick = { controller.adjustOffset(-500L) }) { Text("-500ms") }
            OutlinedButton(onClick = { controller.adjustOffset(-100L) }) { Text("-100ms") }
            OutlinedButton(onClick = { controller.resetOffset() }) { Text("归零") }
            OutlinedButton(onClick = { controller.adjustOffset(100L) }) { Text("+100ms") }
            OutlinedButton(onClick = { controller.adjustOffset(500L) }) { Text("+500ms") }
            if (state.parsedLyrics != null) {
                Text("词源 · ${state.sourceTier}", fontSize = 12.sp, color = DesktopPalette.muted)
            }
        }

        HorizontalDivider()

        if (lines.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    if (state.isSearchingLyrics) "正在检索歌词..." else "暂无歌词。可在「手动换词」中搜索。",
                    color = DesktopPalette.muted
                )
            }
        } else {
            LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
                itemsIndexed(lines) { index, line ->
                    val isActive = index == state.activeLineIndex
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (isActive) DesktopPalette.selected else Color.Transparent, RoundedCornerShape(6.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        val timedLine = line.takeIf { isActive && state.settings.overlayAppearance.wordHighlight && it.words.isNotEmpty() }
                        val lyricColor = if (isActive && timedLine == null) DesktopPalette.accent else DesktopPalette.text
                        Text(
                            text = timedLyricText(line.original.ifBlank { "♪" }, timedLine, state.positionMs, lyricColor, DesktopPalette.accent),
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                            color = lyricColor,
                            fontSize = if (isActive) 16.sp else 14.sp
                        )
                        if (!line.translated.isNullOrBlank()) {
                            Text(
                                text = line.translated!!,
                                color = if (isActive) DesktopPalette.accent else DesktopPalette.muted,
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
                    PanelCard(Modifier.fillMaxWidth().clickable(enabled = state.currentTrack != null) {
                        controller.bindManualCandidate(c)
                    }) {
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
                                    color = DesktopPalette.muted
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

    ScrollablePanel {
        HotKeySettingsCard(state, controller)

        OverlayAppearanceCard(state, controller)

        PanelCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("歌词来源", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        LyricFetchMode.AUTO_FALLBACK to "自动降级",
                        LyricFetchMode.ALWAYS_MOBILE to "始终手机代查",
                        LyricFetchMode.DESKTOP_ONLY to "仅电脑直连"
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = state.settings.fetchMode == mode,
                            onClick = { controller.updateFetchMode(mode) },
                            label = { Text(label) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = offlineDir,
                        onValueChange = { offlineDir = it },
                        label = { Text("本地歌词文件夹（LRC / YRC / QRC）") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = { controller.updateOfflineLrcDir(offlineDir) }) { Text("保存") }
                }
                HorizontalDivider(color = DesktopPalette.line, modifier = Modifier.padding(top = 6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("歌词源状态", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    TextButton(onClick = { controller.resetCircuitBreakers() }) { Text("重置熔断") }
                }
                state.circuitStates.forEach { source ->
                    val status = if (source.isOpen) {
                        "暂停查询 · ${source.reason} · 剩余 ${source.remainingMs / 1000} 秒"
                    } else {
                        "正常"
                    }
                    Text(
                        "${source.providerId} · $status",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (source.isOpen) DesktopPalette.error else DesktopPalette.positive
                    )
                }
            }
        }
    }
}

@Composable
private fun ScrollablePanel(content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(end = 12.dp).verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
        if (scroll.maxValue > 0) {
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(scroll),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                style = LocalScrollbarStyle.current.copy(
                    thickness = 6.dp,
                    unhoverColor = DesktopPalette.outline,
                    hoverColor = DesktopPalette.muted
                )
            )
        }
    }
}
