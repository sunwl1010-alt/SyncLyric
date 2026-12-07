package com.synclyric.desktop.ui.panel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import com.synclyric.desktop.config.HotKeyAction
import com.synclyric.desktop.config.HotKeyChord
import com.synclyric.desktop.config.HotKeySettings
import com.synclyric.desktop.state.DesktopAppController
import com.synclyric.desktop.state.DesktopUiState
import com.synclyric.desktop.ui.DesktopPalette
import com.synclyric.desktop.ui.PanelCard

@Composable
internal fun HotKeySettingsCard(state: DesktopUiState, controller: DesktopAppController) {
    val settings = state.settings.hotKeys
    var editing by remember { mutableStateOf<HotKeyAction?>(null) }
    var sectionError by remember { mutableStateOf<String?>(null) }
    var failedAction by remember { mutableStateOf<HotKeyAction?>(null) }

    fun update(next: HotKeySettings, action: HotKeyAction? = null) {
        sectionError = controller.updateHotKeys(next)
        failedAction = if (sectionError != null) action else null
    }

    PanelCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text("全局热键", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (settings.enabled) "客户端在后台时也可使用，修改后立即生效。"
                        else "全部热键已暂停，重新开启后恢复各项设置。",
                        color = DesktopPalette.muted,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Switch(
                    checked = settings.enabled,
                    onCheckedChange = { update(settings.copy(enabled = it)) },
                    modifier = Modifier.semantics { contentDescription = "启用全局热键" }
                )
            }
            val status = if (failedAction == null) sectionError ?: state.hotkeyStatusMessage else state.hotkeyStatusMessage
            if (!status.isNullOrBlank()) {
                Text(status, color = DesktopPalette.error, modifier = Modifier.padding(vertical = 8.dp))
            }

            HotKeyAction.entries.forEach { action ->
                val binding = settings.binding(action)
                HorizontalDivider(color = DesktopPalette.line)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(action.title, style = MaterialTheme.typography.bodyMedium)
                        when {
                            failedAction == action -> Text(
                                sectionError.orEmpty(), color = DesktopPalette.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                            action in state.unavailableHotKeys -> Text(
                                "此组合未注册，可能已被占用", color = DesktopPalette.warning,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    Surface(
                        color = DesktopPalette.inset,
                        shape = MaterialTheme.shapes.extraSmall
                    ) {
                        Text(
                            binding.chord.label,
                            color = if (settings.enabled && binding.enabled) DesktopPalette.text else DesktopPalette.muted,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    TextButton(
                        onClick = { editing = action },
                        modifier = Modifier.semantics { contentDescription = "修改${action.title}热键" }
                    ) {
                        Text("修改")
                    }
                    Switch(
                        checked = binding.enabled,
                        onCheckedChange = { update(settings.withBinding(action, binding.copy(enabled = it)), action) },
                        modifier = Modifier.semantics { contentDescription = "启用${action.title}热键" }
                    )
                }
            }
            HorizontalDivider(color = DesktopPalette.line)
            TextButton(
                onClick = { update(HotKeySettings(enabled = settings.enabled)) },
                modifier = Modifier.align(Alignment.End).padding(top = 4.dp)
            ) {
                Text("恢复默认")
            }
        }
    }

    editing?.let { action ->
        val binding = settings.binding(action)
        HotKeyEditor(
            action = action,
            initial = binding.chord,
            onDismiss = { editing = null },
            onSave = { chord ->
                controller.updateHotKeys(settings.withBinding(action, binding.copy(chord = chord))).also { error ->
                    if (error == null) {
                        sectionError = null
                        failedAction = null
                        editing = null
                    }
                }
            }
        )
    }
}

@Composable
private fun HotKeyEditor(
    action: HotKeyAction,
    initial: HotKeyChord,
    onDismiss: () -> Unit,
    onSave: (HotKeyChord) -> String?
) {
    var chord by remember(action, initial) { mutableStateOf(initial) }
    var keysOpen by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun edit(next: HotKeyChord) {
        chord = next
        error = null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(action.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("选择 Ctrl 或 Alt，可加 Shift，然后选择主键。", color = DesktopPalette.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = chord.ctrl, onClick = { edit(chord.copy(ctrl = !chord.ctrl)) }, label = { Text("Ctrl") })
                    FilterChip(selected = chord.alt, onClick = { edit(chord.copy(alt = !chord.alt)) }, label = { Text("Alt") })
                    FilterChip(selected = chord.shift, onClick = { edit(chord.copy(shift = !chord.shift)) }, label = { Text("Shift") })
                }
                Box {
                    OutlinedButton(onClick = { keysOpen = true }) {
                        Text("主键  ${HotKeyChord.keyLabels[chord.keyCode] ?: "请选择"}")
                    }
                    DropdownMenu(
                        expanded = keysOpen,
                        onDismissRequest = { keysOpen = false },
                        modifier = Modifier.heightIn(max = 280.dp)
                    ) {
                        HotKeyChord.keyLabels.forEach { (code, name) ->
                            DropdownMenuItem(
                                text = { Text(name) },
                                onClick = {
                                    edit(chord.copy(keyCode = code))
                                    keysOpen = false
                                }
                            )
                        }
                    }
                }
                Text(chord.label, color = DesktopPalette.accent, fontWeight = FontWeight.SemiBold)
                error?.let { Text(it, color = DesktopPalette.error) }
            }
        },
        confirmButton = {
            Button(onClick = { error = onSave(chord) }, enabled = chord.isValid) { Text("保存热键") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
