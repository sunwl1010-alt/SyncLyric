package com.synclyric.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.window.application
import com.synclyric.desktop.config.DesktopSettingsStore
import com.synclyric.desktop.config.SingleInstanceGuard
import com.synclyric.desktop.state.DesktopAppController
import com.synclyric.desktop.tray.AppTray
import com.synclyric.desktop.ui.overlay.OverlayLyricWindow
import com.synclyric.desktop.ui.panel.ControlPanelWindow
import java.io.File
import javax.swing.JOptionPane

fun main(args: Array<String>) {
    val launchInBackground = "--background" in args
    val settingsStore = DesktopSettingsStore()
    val instanceGuard = SingleInstanceGuard(File(settingsStore.appDataDir, "synclyric.lock"))
    if (!instanceGuard.tryAcquire()) {
        if (launchInBackground) return
        val existingPort = settingsStore.load().serverPort
        val activated = SingleInstanceGuard.notifyRunningInstance(existingPort)
        if (!activated) {
            runCatching {
                JOptionPane.showMessageDialog(
                    null,
                    "SyncLyric 已在后台运行，请点击右下角系统托盘图标打开管理面板。",
                    "SyncLyric",
                    JOptionPane.INFORMATION_MESSAGE
                )
            }
        }
        return
    }

    try {
        application {
            val controller = remember { DesktopAppController(settingsStore) }
            val state by controller.uiState.collectAsState()

            LaunchedEffect(controller) {
                controller.start()
                if (!launchInBackground) controller.openControlPanel()
            }

            DisposableEffect(controller) {
                onDispose {
                    controller.shutdown()
                    instanceGuard.release()
                }
            }

            AppTray(state = state, controller = controller)

            OverlayLyricWindow(
                state = state,
                onToggleLock = { controller.toggleOverlayLock() },
                onToggleVisibility = { controller.toggleOverlayVisibility() },
                onOpenPanel = { controller.openControlPanel() },
                onRemoteCommand = { controller.sendRemoteCommand(it) },
                onPositionChanged = { x, y -> controller.updateOverlayPosition(x, y) }
            )

            ControlPanelWindow(
                state = state,
                controller = controller
            )
        }
    } finally {
        instanceGuard.release()
    }
}
