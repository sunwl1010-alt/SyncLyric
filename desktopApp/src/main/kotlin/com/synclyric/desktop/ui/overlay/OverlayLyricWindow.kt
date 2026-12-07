package com.synclyric.desktop.ui.overlay

import com.synclyric.desktop.config.HotKeyAction
import com.synclyric.desktop.config.OverlayLayout
import com.synclyric.desktop.config.OverlayPreset

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import com.synclyric.desktop.ui.DesktopIcons
import com.synclyric.desktop.ui.DesktopPalette
import com.synclyric.desktop.ui.timedLyricText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.SystemFont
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
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent

@Composable
@OptIn(ExperimentalTextApi::class)
fun OverlayLyricWindow(
    state: DesktopUiState,
    onToggleLock: () -> Unit,
    onToggleVisibility: () -> Unit,
    onOpenPanel: () -> Unit,
    onRemoteCommand: (RemoteCommand) -> Unit,
    onPositionChanged: (Int, Int) -> Unit
) {
    val settings = state.settings
    val appearance = settings.overlayAppearance
    val primaryColor = Color(appearance.preset.textArgb)
    val secondaryColor = Color(appearance.preset.secondaryArgb)
    val highlight = Color(appearance.preset.accentArgb)
    val fontFamily = remember(appearance.fontName) {
        if (appearance.fontName.isBlank()) FontFamily.Default else FontFamily(
            SystemFont(appearance.fontName, weight = FontWeight.Medium),
            SystemFont(appearance.fontName, weight = FontWeight.SemiBold)
        )
    }
    val windowState = rememberWindowState(
        size = DpSize(appearance.layout.widthDp(settings.overlayWidth).dp, appearance.layout.heightDp.dp),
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
        LaunchedEffect(appearance.layout) {
            windowState.size = DpSize(appearance.layout.widthDp(settings.overlayWidth).dp, appearance.layout.heightDp.dp)
            windowState.position = WindowPosition(settings.overlayX.dp, settings.overlayY.dp)
        }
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

        val latestLocked by rememberUpdatedState(settings.overlayLocked)
        val latestOnPositionChanged by rememberUpdatedState(onPositionChanged)
        val moveChannel = remember { Channel<Pair<Int, Int>>(Channel.CONFLATED) }

        DisposableEffect(window) {
            val listener = object : ComponentAdapter() {
                override fun componentMoved(e: ComponentEvent?) {
                    if (!latestLocked && window.isDisplayable) {
                        moveChannel.trySend(window.x to window.y)
                    }
                }
            }
            window.addComponentListener(listener)
            onDispose { window.removeComponentListener(listener) }
        }

        LaunchedEffect(moveChannel) {
            for (pos in moveChannel) {
                delay(220)
                var latest = pos
                while (true) {
                    val next = moveChannel.tryReceive().getOrNull() ?: break
                    latest = next
                }
                if (!latestLocked) {
                    latestOnPositionChanged(latest.first, latest.second)
                }
            }
        }

        val bgColor = if (settings.overlayLocked) Color.Transparent else DesktopPalette.canvas.copy(alpha = 0.86f)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(bgColor, RoundedCornerShape(14.dp))
        ) {
            if (!settings.overlayLocked) {
                WindowDraggableArea(modifier = Modifier.fillMaxSize())
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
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
                            icon = DesktopIcons.SkipPrevious,
                            description = "上一首",
                            onClick = { onRemoteCommand(RemoteCommand.PREVIOUS) }
                        )
                        MiniControlIcon(
                            icon = if (state.playStatus == PlayStatus.PLAYING) DesktopIcons.Pause else DesktopIcons.Play,
                            description = "播放/暂停",
                            onClick = { onRemoteCommand(RemoteCommand.TOGGLE_PLAY_PAUSE) }
                        )
                        MiniControlIcon(
                            icon = DesktopIcons.SkipNext,
                            description = "下一首",
                            onClick = { onRemoteCommand(RemoteCommand.NEXT) }
                        )
                        MiniControlIcon(
                            icon = if (settings.overlayLocked) DesktopIcons.Lock else DesktopIcons.LockOpen,
                            description = listOfNotNull("锁定鼠标穿透", state.activeHotKeyLabel(HotKeyAction.TOGGLE_LOCK)).joinToString(" · "),
                            tint = DesktopPalette.accent,
                            onClick = onToggleLock
                        )
                        MiniControlIcon(
                            icon = DesktopIcons.Settings,
                            description = "打开控制面板",
                            onClick = onOpenPanel
                        )
                        MiniControlIcon(
                            icon = DesktopIcons.VisibilityOff,
                            description = listOfNotNull("隐藏", state.activeHotKeyLabel(HotKeyAction.TOGGLE_VISIBILITY)).joinToString(" · "),
                            onClick = onToggleVisibility
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                }

                val track = state.currentTrack
                val isStealthStrip = appearance.layout == OverlayLayout.STEALTH_STRIP
                val isStealthPalette = appearance.preset == OverlayPreset.STEALTH
                val useStealthPill = settings.overlayLocked && (isStealthStrip || isStealthPalette)
                val pillModifier = if (useStealthPill) {
                    Modifier
                        .wrapContentWidth()
                        .widthIn(max = appearance.layout.widthDp(settings.overlayWidth).dp - 32.dp)
                        .background(Color(0xFF101315).copy(alpha = 0.56f), RoundedCornerShape(8.dp))
                        .border(1.dp, Color(0xFFCBD5E1).copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                } else {
                    Modifier.fillMaxWidth()
                }
                val mainFontSize = if (isStealthStrip) {
                    (settings.fontSizeSp * 0.68f).coerceIn(13f, 17f).sp
                } else {
                    settings.fontSizeSp.sp
                }
                val mainWeight = if (isStealthStrip || isStealthPalette) FontWeight.Medium else FontWeight.SemiBold
                val mainShadow = if (isStealthStrip || isStealthPalette) {
                    Shadow(color = Color.Black.copy(alpha = 0.65f), offset = Offset(1f, 1f), blurRadius = 2.5f)
                } else {
                    Shadow(color = Color.Black.copy(alpha = 0.9f), offset = Offset(1.5f, 1.5f), blurRadius = 6f)
                }

                if (appearance.layout == OverlayLayout.ALBUM_CARD && track != null) {
                    AlbumTrackCard(track, settings.offlineLrcDir, primaryColor, secondaryColor, highlight, fontFamily)
                } else if (primaryText.isNotEmpty()) {
                    val timedLine = activeLine?.takeIf {
                        appearance.wordHighlight && it.original == primaryText && it.words.isNotEmpty()
                    }
                    val visibleSecondary = secondaryText.takeIf { appearance.layout == OverlayLayout.DOUBLE_LINE }
                    AnimatedContent(
                        targetState = Triple(primaryText, visibleSecondary, timedLine),
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "lyricTransition"
                    ) { (mainLine, subLine, wordLine) ->
                        Column(
                            modifier = pillModifier,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            OverlayLine(
                                text = timedLyricText(mainLine, wordLine, state.positionMs, primaryColor, highlight),
                                outlineDp = appearance.outlineDp,
                                fillMaxWidth = !useStealthPill,
                                style = TextStyle(
                                    color = primaryColor,
                                    fontFamily = fontFamily,
                                    fontSize = mainFontSize,
                                    fontWeight = mainWeight,
                                    shadow = mainShadow
                                )
                            )
                            if (!subLine.isNullOrBlank()) {
                                Spacer(Modifier.height(2.dp))
                                OverlayLine(
                                    text = AnnotatedString(subLine),
                                    outlineDp = appearance.outlineDp * 0.7f,
                                    fillMaxWidth = !useStealthPill,
                                    style = TextStyle(
                                        color = secondaryColor,
                                        fontFamily = fontFamily,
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
}

@OptIn(ExperimentalTextApi::class)
@Composable
private fun OverlayLine(
    text: AnnotatedString,
    outlineDp: Float,
    fillMaxWidth: Boolean = true,
    style: TextStyle
) {
    val boxModifier = if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier.wrapContentWidth()
    Box(boxModifier, contentAlignment = Alignment.Center) {
        if (outlineDp > 0f) {
            val width = with(LocalDensity.current) { outlineDp.dp.toPx() }
            Text(
                text = text.text,
                modifier = Modifier.clearAndSetSemantics {},
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                style = style.copy(color = Color.Black, shadow = null, drawStyle = Stroke(width = width, join = StrokeJoin.Round))
            )
        }
        Text(text = text, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, style = style)
    }
}

@Composable
private fun MiniControlIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    tint: Color = DesktopPalette.text,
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
