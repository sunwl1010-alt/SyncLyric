package com.synclyric.desktop.ui.overlay

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.synclyric.desktop.state.DesktopUiState
import com.synclyric.desktop.win32.Win32WindowHelper
import com.synclyric.protocol.LyricDisplayMode
import com.synclyric.protocol.PlayStatus
import com.synclyric.protocol.RemoteCommand
import kotlin.math.roundToInt

@Composable
fun OverlayLyricWindow(
    state: DesktopUiState,
    onToggleLock: () -> Unit,
    onToggleVisibility: () -> Unit,
    onOpenPanel: () -> Unit,
    onRemoteCommand: (RemoteCommand) -> Unit,
    onPositionChanged: (Int, Int) -> Unit
) {
    val settings = state.settings
    val windowState = rememberWindowState(
        size = DpSize(settings.overlayWidth.dp, 138.dp),
        position = WindowPosition(settings.overlayX.dp, settings.overlayY.dp)
    )

    Window(
        onCloseRequest = {},
        visible = settings.overlayVisible,
        title = "SyncLyric Overlay",
        transparent = true,
        undecorated = true,
        alwaysOnTop = true,
        resizable = false,
        focusable = false,
        state = windowState
    ) {
        LaunchedEffect(window, settings.overlayLocked, settings.overlayVisible) {
            Win32WindowHelper.applyOverlayStyles(window, clickThrough = settings.overlayLocked)
        }

        val lines = state.parsedLyrics?.lines.orEmpty()
        val activeLine = lines.getOrNull(state.activeLineIndex)
        val nextLine = lines.getOrNull(state.activeLineIndex + 1)

        val primaryText: String
        val secondaryText: String?

        when {
            state.currentTrack == null -> {
                if (settings.overlayLocked) {
                    primaryText = ""
                    secondaryText = null
                } else {
                    primaryText = "SyncLyric 等待手机播放音乐..."
                    secondaryText = "点击右侧设置可打开配对二维码或试听模拟歌词（锁定后鼠标可穿透）"
                }
            }
            state.isSearchingLyrics -> {
                primaryText = "${state.currentTrack.title} - ${state.currentTrack.artist}"
                secondaryText = "正在匹配歌词..."
            }
            lines.isEmpty() -> {
                primaryText = "${state.currentTrack.title} - ${state.currentTrack.artist}"
                secondaryText = "暂无同步歌词（可在管理面板手动换词）"
            }
            activeLine == null -> {
                primaryText = "${state.currentTrack.title} - ${state.currentTrack.artist}"
                secondaryText = lines.firstOrNull()?.original
            }
            else -> {
                when (settings.displayMode) {
                    LyricDisplayMode.BILINGUAL -> {
                        primaryText = activeLine.original.ifBlank { "♪" }
                        secondaryText = activeLine.translated ?: nextLine?.original
                    }
                    LyricDisplayMode.ORIGINAL_ONLY -> {
                        primaryText = activeLine.original.ifBlank { "♪" }
                        secondaryText = nextLine?.original
                    }
                    LyricDisplayMode.TRANSLATED_ONLY -> {
                        primaryText = activeLine.translated ?: activeLine.original.ifBlank { "♪" }
                        secondaryText = nextLine?.translated ?: nextLine?.original
                    }
                }
            }
        }

        val density = LocalDensity.current.density
        val bgColor = if (settings.overlayLocked) Color.Transparent else Color(0xCC121620)
        val dragModifier = if (!settings.overlayLocked) {
            Modifier.pointerInput(density) {
                detectDragGestures(
                    onDragEnd = {
                        onPositionChanged(
                            windowState.position.x.value.roundToInt(),
                            windowState.position.y.value.roundToInt()
                        )
                    }
                ) { change, dragAmount ->
                    change.consume()
                    val newX = windowState.position.x + (dragAmount.x / density).dp
                    val newY = windowState.position.y + (dragAmount.y / density).dp
                    windowState.position = WindowPosition(newX, newY)
                }
            }
        } else {
            Modifier
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(dragModifier)
                .background(bgColor, RoundedCornerShape(14.dp))
                .padding(horizontal = 16.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (!settings.overlayLocked) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(28.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MiniControlIcon(
                            icon = Icons.Default.SkipPrevious,
                            description = "上一首",
                            onClick = { onRemoteCommand(RemoteCommand.PREVIOUS) }
                        )
                        MiniControlIcon(
                            icon = if (state.playStatus == PlayStatus.PLAYING) Icons.Default.Pause else Icons.Default.PlayArrow,
                            description = "播放/暂停",
                            onClick = { onRemoteCommand(RemoteCommand.TOGGLE_PLAY_PAUSE) }
                        )
                        MiniControlIcon(
                            icon = Icons.Default.SkipNext,
                            description = "下一首",
                            onClick = { onRemoteCommand(RemoteCommand.NEXT) }
                        )
                        MiniControlIcon(
                            icon = if (settings.overlayLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                            description = "锁定鼠标穿透 (Ctrl+Alt+K)",
                            tint = Color(0xFF7DD3FC),
                            onClick = onToggleLock
                        )
                        MiniControlIcon(
                            icon = Icons.Default.Settings,
                            description = "打开控制面板",
                            onClick = onOpenPanel
                        )
                        MiniControlIcon(
                            icon = Icons.Default.VisibilityOff,
                            description = "隐藏 (Ctrl+Alt+L)",
                            onClick = onToggleVisibility
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                }

                if (primaryText.isNotEmpty()) {
                    AnimatedContent(
                        targetState = primaryText to secondaryText,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "lyricTransition"
                    ) { (mainLine, subLine) ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = mainLine,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                style = TextStyle(
                                    color = Color(0xFFF8FAFC),
                                    fontSize = settings.fontSizeSp.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    shadow = Shadow(
                                        color = Color.Black.copy(alpha = 0.9f),
                                        offset = Offset(1.5f, 1.5f),
                                        blurRadius = 6f
                                    )
                                )
                            )
                            if (!subLine.isNullOrBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = subLine,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    style = TextStyle(
                                        color = Color(0xFFCBD5E1),
                                        fontSize = (settings.fontSizeSp * 0.68f).coerceAtLeast(13f).sp,
                                        fontWeight = FontWeight.Medium,
                                        shadow = Shadow(
                                            color = Color.Black.copy(alpha = 0.85f),
                                            offset = Offset(1f, 1f),
                                            blurRadius = 5f
                                        )
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniControlIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    tint: Color = Color(0xFFE2E8F0),
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(28.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(16.dp)
        )
    }
}
