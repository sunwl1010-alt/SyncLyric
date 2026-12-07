package com.synclyric.desktop.ui.panel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.synclyric.desktop.config.OverlayLayout
import com.synclyric.desktop.config.OverlayPreset
import com.synclyric.desktop.state.DesktopAppController
import com.synclyric.desktop.state.DesktopUiState
import com.synclyric.desktop.ui.PanelCard
import com.synclyric.desktop.ui.DesktopPalette
import java.awt.GraphicsEnvironment
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OverlayAppearanceCard(state: DesktopUiState, controller: DesktopAppController) {
    val appearance = state.settings.overlayAppearance
    var fontMenuOpen by remember { mutableStateOf(false) }
    var startupError by remember { mutableStateOf<String?>(null) }
    val fonts = remember {
        GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.sorted()
    }

    PanelCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("悬浮歌词", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("配色")
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OverlayPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = appearance.preset == preset,
                            onClick = { controller.updateOverlayAppearance(appearance.copy(preset = preset)) },
                            label = { Text(preset.label) }
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("悬浮布局")
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OverlayLayout.entries.forEach { layout ->
                        FilterChip(
                            selected = appearance.layout == layout,
                            onClick = { controller.updateOverlayAppearance(appearance.copy(layout = layout)) },
                            label = { Text(layout.label) }
                        )
                    }
                }
            }
            if (appearance.layout == OverlayLayout.STEALTH_STRIP || appearance.preset == OverlayPreset.STEALTH) {
                Text(
                    "隐蔽摸鱼模式：低饱和雾面半透微胶囊，深色编辑器不抢眼、浅色网页/文档也能清晰辨认。",
                    style = MaterialTheme.typography.bodySmall,
                    color = DesktopPalette.muted
                )
            }
            if (appearance.layout == OverlayLayout.ALBUM_CARD) {
                Text(
                    "将以专辑名或「歌手 - 歌名」命名的 JPG、PNG 放在本地歌词文件夹，可显示封面。",
                    style = MaterialTheme.typography.bodySmall,
                    color = DesktopPalette.muted
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("字体", Modifier.weight(1f))
                Box {
                    OutlinedButton(onClick = { fontMenuOpen = true }) {
                        Text(appearance.fontName.ifBlank { "系统默认" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    DropdownMenu(
                        expanded = fontMenuOpen,
                        onDismissRequest = { fontMenuOpen = false },
                        modifier = Modifier.heightIn(max = 320.dp)
                    ) {
                        (listOf("") + fonts).forEach { font ->
                            DropdownMenuItem(
                                text = { Text(font.ifBlank { "系统默认" }) },
                                onClick = {
                                    controller.updateOverlayAppearance(appearance.copy(fontName = font))
                                    fontMenuOpen = false
                                }
                            )
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("字号  ${state.settings.fontSizeSp.roundToInt()} sp")
                Slider(
                    value = state.settings.fontSizeSp,
                    onValueChange = controller::updateFontSize,
                    valueRange = 16f..40f,
                    modifier = Modifier.weight(1f).semantics { contentDescription = "悬浮歌词字号" }
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(if (appearance.outlineDp == 0f) "描边  关闭" else "描边  ${appearance.outlineDp} dp")
                Slider(
                    value = appearance.outlineDp,
                    onValueChange = { controller.updateOverlayAppearance(appearance.copy(outlineDp = it)) },
                    valueRange = 0f..4f,
                    steps = 7,
                    modifier = Modifier.weight(1f).semantics { contentDescription = "歌词描边宽度" }
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("逐字高亮（有逐字时间轴时）", Modifier.weight(1f))
                Switch(
                    checked = appearance.wordHighlight,
                    onCheckedChange = { controller.updateOverlayAppearance(appearance.copy(wordHighlight = it)) }
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("锁定悬浮窗并允许鼠标穿透", Modifier.weight(1f))
                Switch(checked = state.settings.overlayLocked, onCheckedChange = { controller.toggleOverlayLock() })
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("开机自启")
                    if (!state.autoStartAvailable) {
                        Text("请在 Windows 安装版中设置。", style = MaterialTheme.typography.bodySmall, color = DesktopPalette.muted)
                    }
                    startupError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = DesktopPalette.error) }
                }
                Switch(
                    checked = state.autoStartEnabled,
                    enabled = state.autoStartAvailable,
                    onCheckedChange = { startupError = controller.updateAutoStart(it) },
                    modifier = Modifier.semantics { contentDescription = "开机自启" }
                )
            }
        }
    }
}
