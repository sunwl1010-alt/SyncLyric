package com.synclyric.desktop.config

import kotlinx.serialization.Serializable

@Serializable
enum class HotKeyAction(val title: String, val defaultKey: Int) {
    TOGGLE_VISIBILITY("显示 / 隐藏悬浮歌词", 'L'.code),
    TOGGLE_LOCK("切换鼠标穿透", 'K'.code),
    PLAY_PAUSE("播放 / 暂停", 0x20),
    PREVIOUS("上一首", 0x25),
    NEXT("下一首", 0x27),
    VOLUME_UP("提高音量", 0x26),
    VOLUME_DOWN("降低音量", 0x28)
}

@Serializable
data class HotKeyChord(
    val keyCode: Int,
    val ctrl: Boolean = true,
    val alt: Boolean = true,
    val shift: Boolean = false
) {
    val label: String
        get() = buildList {
            if (ctrl) add("Ctrl")
            if (alt) add("Alt")
            if (shift) add("Shift")
            add(keyLabels[keyCode] ?: "未知按键")
        }.joinToString(" + ")

    val isValid: Boolean
        get() = (ctrl || alt) && keyCode in keyLabels

    companion object {
        val keyLabels: Map<Int, String> = buildMap {
            ('A'..'Z').forEach { put(it.code, it.toString()) }
            ('0'..'9').forEach { put(it.code, it.toString()) }
            (1..11).forEach { put(0x6F + it, "F$it") }
            put(0x20, "空格")
            put(0x25, "左方向键")
            put(0x26, "上方向键")
            put(0x27, "右方向键")
            put(0x28, "下方向键")
        }
    }
}

@Serializable
data class HotKeyBinding(val chord: HotKeyChord, val enabled: Boolean = true)

@Serializable
data class HotKeySettings(
    val enabled: Boolean = true,
    val bindings: Map<HotKeyAction, HotKeyBinding> = emptyMap()
) {
    fun binding(action: HotKeyAction): HotKeyBinding =
        bindings[action] ?: HotKeyBinding(HotKeyChord(action.defaultKey))

    fun withBinding(action: HotKeyAction, binding: HotKeyBinding): HotKeySettings =
        copy(bindings = bindings + (action to binding))

    fun activeBindings(): Map<HotKeyAction, HotKeyChord> = if (enabled) {
        HotKeyAction.entries.mapNotNull { action ->
            binding(action).takeIf { it.enabled }?.let { action to it.chord }
        }.toMap()
    } else {
        emptyMap()
    }
}
