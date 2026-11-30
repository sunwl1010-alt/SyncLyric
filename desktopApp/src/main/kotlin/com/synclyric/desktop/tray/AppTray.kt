package com.synclyric.desktop.tray

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Tray
import com.synclyric.desktop.state.DesktopAppController
import com.synclyric.desktop.state.DesktopUiState
import com.synclyric.protocol.RemoteCommand
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage

@Composable
fun ApplicationScope.AppTray(
    state: DesktopUiState,
    controller: DesktopAppController
) {
    val iconPainter = remember { createTrayIconPainter() }
    val statusLine = state.currentTrack?.let { "${it.title} - ${it.artist}" } ?: "SyncLyric"

    Tray(
        icon = iconPainter,
        tooltip = statusLine,
        onAction = { controller.openControlPanel() },
        menu = {
            Item("打开管理面板", onClick = { controller.openControlPanel() })
            Separator()
            Item(
                if (state.settings.overlayVisible) "隐藏悬浮歌词 (Ctrl+Alt+L)" else "显示悬浮歌词 (Ctrl+Alt+L)",
                onClick = { controller.toggleOverlayVisibility() }
            )
            Item(
                if (state.settings.overlayLocked) "解锁悬浮窗" else "锁定鼠标穿透 (Ctrl+Alt+K)",
                onClick = { controller.toggleOverlayLock() }
            )
            Separator()
            Item("播放 / 暂停 (Ctrl+Alt+Space)", onClick = { controller.sendRemoteCommand(RemoteCommand.TOGGLE_PLAY_PAUSE) })
            Item("上一首 (Ctrl+Alt+Left)", onClick = { controller.sendRemoteCommand(RemoteCommand.PREVIOUS) })
            Item("下一首 (Ctrl+Alt+Right)", onClick = { controller.sendRemoteCommand(RemoteCommand.NEXT) })
            Separator()
            Item("退出 SyncLyric", onClick = {
                controller.shutdown()
                exitApplication()
            })
        }
    )
}

private fun createTrayIconPainter(): BitmapPainter {
    val size = 32
    val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
    val g = image.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.color = Color(0x0F, 0x17, 0x2A)
    g.fillRoundRect(2, 2, size - 4, size - 4, 8, 8)
    g.color = Color(0x38, 0xBD, 0xF8)
    g.font = Font("SansSerif", Font.BOLD, 18)
    g.drawString("♪", 9, 22)
    g.dispose()
    return BitmapPainter(image.toComposeImageBitmap())
}
