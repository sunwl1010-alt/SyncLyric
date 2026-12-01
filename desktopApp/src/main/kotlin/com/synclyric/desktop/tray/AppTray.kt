package com.synclyric.desktop.tray

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.synclyric.desktop.state.DesktopAppController
import com.synclyric.desktop.state.DesktopUiState
import com.synclyric.desktop.ui.DesktopIcons
import com.synclyric.desktop.win32.Win32WindowHelper
import com.synclyric.protocol.PlayStatus
import com.synclyric.protocol.RemoteCommand
import java.awt.Color as AwtColor
import java.awt.MouseInfo
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.awt.image.BufferedImage
import javax.swing.SwingUtilities

private const val POPUP_WIDTH_DP = 272
private const val POPUP_HEIGHT_DP = 294

private val TrayDarkColors = darkColorScheme(
    primary = Color(0xFF38BDF8),
    background = Color(0xFF131926),
    surface = Color(0xFF1A2233),
    onSurface = Color(0xFFF1F5F9)
)

@Composable
fun ApplicationScope.AppTray(
    state: DesktopUiState,
    controller: DesktopAppController
) {
    var menuOpen by remember { mutableStateOf(false) }
    var menuPosX by remember { mutableIntStateOf(0) }
    var menuPosY by remember { mutableIntStateOf(0) }

    val statusLine = state.currentTrack?.let { "SyncLyric · ${it.title} - ${it.artist}" } ?: "SyncLyric"

    val trayIcon = remember {
        if (SystemTray.isSupported()) {
            TrayIcon(createTrayIconImage(), "SyncLyric").apply {
                isImageAutoSize = true
            }
        } else {
            null
        }
    }

    LaunchedEffect(trayIcon, statusLine) {
        trayIcon?.toolTip = statusLine
    }

    DisposableEffect(trayIcon) {
        if (trayIcon == null) {
            onDispose {}
        } else {
            val mouseListener = object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    if (SwingUtilities.isLeftMouseButton(e) && e.clickCount == 1) {
                        menuOpen = false
                        controller.openControlPanel()
                    }
                }

                override fun mouseReleased(e: MouseEvent) {
                    if (e.isPopupTrigger || SwingUtilities.isRightMouseButton(e)) {
                        val pt = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull() ?: e.locationOnScreen
                        val (px, py) = Win32WindowHelper.positionPopupNearCursor(
                            cursorX = pt.x,
                            cursorY = pt.y,
                            widthDp = POPUP_WIDTH_DP,
                            heightDp = POPUP_HEIGHT_DP
                        )
                        SwingUtilities.invokeLater {
                            menuPosX = px
                            menuPosY = py
                            menuOpen = true
                        }
                    }
                }
            }
            trayIcon.addMouseListener(mouseListener)
            runCatching { SystemTray.getSystemTray().add(trayIcon) }

            onDispose {
                trayIcon.removeMouseListener(mouseListener)
                runCatching { SystemTray.getSystemTray().remove(trayIcon) }
            }
        }
    }

    if (menuOpen) {
        TrayPopupMenuWindow(
            state = state,
            x = menuPosX,
            y = menuPosY,
            onDismiss = { menuOpen = false },
            onOpenPanel = {
                menuOpen = false
                controller.openControlPanel()
            },
            onToggleVisibility = {
                menuOpen = false
                controller.toggleOverlayVisibility()
            },
            onToggleLock = {
                menuOpen = false
                controller.toggleOverlayLock()
            },
            onRemoteCommand = { cmd -> controller.sendRemoteCommand(cmd) },
            onExit = {
                menuOpen = false
                controller.shutdown()
                exitApplication()
            }
        )
    }
}

@Composable
private fun TrayPopupMenuWindow(
    state: DesktopUiState,
    x: Int,
    y: Int,
    onDismiss: () -> Unit,
    onOpenPanel: () -> Unit,
    onToggleVisibility: () -> Unit,
    onToggleLock: () -> Unit,
    onRemoteCommand: (RemoteCommand) -> Unit,
    onExit: () -> Unit
) {
    val windowState = rememberWindowState(
        size = DpSize(POPUP_WIDTH_DP.dp, POPUP_HEIGHT_DP.dp),
        position = WindowPosition(x.dp, y.dp)
    )

    LaunchedEffect(x, y) {
        windowState.position = WindowPosition(x.dp, y.dp)
    }

    Window(
        onCloseRequest = onDismiss,
        title = "SyncLyric Tray Menu",
        transparent = true,
        undecorated = true,
        alwaysOnTop = true,
        resizable = false,
        focusable = true,
        state = windowState
    ) {
        DisposableEffect(window) {
            val focusListener = object : WindowFocusListener {
                override fun windowGainedFocus(e: WindowEvent?) = Unit
                override fun windowLostFocus(e: WindowEvent?) {
                    onDismiss()
                }
            }
            window.addWindowFocusListener(focusListener)
            SwingUtilities.invokeLater {
                Win32WindowHelper.applyToolWindowStyle(window)
                window.toFront()
                window.requestFocus()
            }
            onDispose {
                window.removeWindowFocusListener(focusListener)
            }
        }

        MaterialTheme(colorScheme = TrayDarkColors) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                            onDismiss()
                            true
                        } else {
                            false
                        }
                    },
                shape = RoundedCornerShape(12.dp),
                color = Color(0xF5141B29),
                border = BorderStroke(1.dp, Color(0x3394A3B8)),
                shadowElevation = 10.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    // Status Header
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val dotColor = when {
                                state.connection.isConnected || state.isDemoMode -> Color(0xFF4ADE80)
                                else -> Color(0xFFFBBF24)
                            }
                            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                            Text(
                                text = when {
                                    state.connection.isConnected -> "已连接 ${state.connection.clientName}"
                                    state.isDemoMode -> "试听模拟模式"
                                    else -> "等待手机连接 · :${state.connection.boundPort}"
                                },
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFF8FAFC),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        val sub = state.currentTrack?.let { "${it.title} - ${it.artist}" }
                            ?: "左键点击托盘图标可打开管理面板"
                        Text(
                            text = sub,
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    HorizontalDivider(color = Color(0x2294A3B8), modifier = Modifier.padding(vertical = 2.dp))

                    // Inline media controls
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TrayMediaButton(DesktopIcons.SkipPrevious, "上一首") {
                            onRemoteCommand(RemoteCommand.PREVIOUS)
                        }
                        TrayMediaButton(
                            icon = if (state.playStatus == PlayStatus.PLAYING) DesktopIcons.Pause else DesktopIcons.Play,
                            description = "播放/暂停",
                            tint = Color(0xFF38BDF8)
                        ) {
                            onRemoteCommand(RemoteCommand.TOGGLE_PLAY_PAUSE)
                        }
                        TrayMediaButton(DesktopIcons.SkipNext, "下一首") {
                            onRemoteCommand(RemoteCommand.NEXT)
                        }
                        TrayMediaButton(DesktopIcons.VolumeDown, "音量-") {
                            onRemoteCommand(RemoteCommand.VOLUME_DOWN)
                        }
                        TrayMediaButton(DesktopIcons.VolumeUp, "音量+") {
                            onRemoteCommand(RemoteCommand.VOLUME_UP)
                        }
                    }

                    HorizontalDivider(color = Color(0x2294A3B8), modifier = Modifier.padding(vertical = 2.dp))

                    TrayMenuRow(
                        icon = DesktopIcons.Settings,
                        label = "打开管理面板",
                        onClick = onOpenPanel
                    )
                    TrayMenuRow(
                        icon = DesktopIcons.VisibilityOff,
                        label = if (state.settings.overlayVisible) "隐藏悬浮歌词" else "显示悬浮歌词",
                        shortcut = "Ctrl+Alt+L",
                        onClick = onToggleVisibility
                    )
                    TrayMenuRow(
                        icon = if (state.settings.overlayLocked) DesktopIcons.LockOpen else DesktopIcons.Lock,
                        label = if (state.settings.overlayLocked) "解锁悬浮窗" else "锁定鼠标穿透",
                        shortcut = "Ctrl+Alt+K",
                        onClick = onToggleLock
                    )

                    HorizontalDivider(color = Color(0x2294A3B8), modifier = Modifier.padding(vertical = 2.dp))

                    TrayMenuRow(
                        icon = null,
                        label = "退出 SyncLyric",
                        labelColor = Color(0xFFFCA5A5),
                        onClick = onExit
                    )
                }
            }
        }
    }
}

@Composable
private fun TrayMediaButton(
    icon: ImageVector,
    description: String,
    tint: Color = Color(0xFFE2E8F0),
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, modifier = Modifier.size(34.dp)) {
        Icon(imageVector = icon, contentDescription = description, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun TrayMenuRow(
    icon: ImageVector?,
    label: String,
    shortcut: String? = null,
    labelColor: Color = Color(0xFFE2E8F0),
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (hovered) Color(0x2438BDF8) else Color.Transparent)
            .hoverable(interactionSource)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color(0xFF94A3B8),
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(10.dp))
        } else {
            Spacer(Modifier.width(26.dp))
        }
        Text(
            text = label,
            fontSize = 13.sp,
            color = labelColor,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!shortcut.isNullOrBlank()) {
            Text(
                text = shortcut,
                fontSize = 11.sp,
                color = Color(0xFF64748B)
            )
        }
    }
}

/**
 * Draws the tray icon using pure vector geometry so it stays crisp at all Windows DPI
 * scales and never suffers from missing font glyphs.
 */
private fun createTrayIconImage(): BufferedImage {
    val size = 64
    val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
    val g = image.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)

    g.color = AwtColor(0x0F, 0x17, 0x2A)
    g.fillRoundRect(4, 4, size - 8, size - 8, 16, 16)

    // Cyan eighth note drawn geometrically
    g.color = AwtColor(0x38, 0xBD, 0xF8)
    g.fillOval(16, 36, 16, 13)
    g.fillRect(28, 16, 5, 25)
    val xs = intArrayOf(28, 46, 46, 28)
    val ys = intArrayOf(16, 20, 27, 23)
    g.fillPolygon(xs, ys, 4)
    g.dispose()
    return image
}
