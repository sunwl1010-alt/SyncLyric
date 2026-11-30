package com.synclyric.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.window.application
import com.synclyric.desktop.state.DesktopAppController
import com.synclyric.desktop.tray.AppTray
import com.synclyric.desktop.ui.overlay.OverlayLyricWindow
import com.synclyric.desktop.ui.panel.ControlPanelWindow

fun main() = application {
    val controller = remember { DesktopAppController() }
    val state by controller.uiState.collectAsState()

    LaunchedEffect(controller) {
        controller.start()
        // Open control panel on first launch when no phone is connected yet
        controller.openControlPanel()
    }

    DisposableEffect(controller) {
        onDispose {
            controller.shutdown()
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
