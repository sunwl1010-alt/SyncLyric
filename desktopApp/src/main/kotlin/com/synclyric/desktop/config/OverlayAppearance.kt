package com.synclyric.desktop.config

import kotlinx.serialization.Serializable

@Serializable
enum class OverlayPreset(val label: String, val textArgb: Long, val accentArgb: Long, val secondaryArgb: Long) {
    MINT("薄荷", 0xFFEFF3F1, 0xFFA4E6CE, 0xFFADBAB8),
    AMBER("暖金", 0xFFFFF3DF, 0xFFFFCD77, 0xFFE2CAAB),
    ICE("冰蓝", 0xFFEDF5FF, 0xFF9FD0FF, 0xFFACBDDA),
    HIGH_CONTRAST("高对比", 0xFFFFFFFF, 0xFFFFDD5D, 0xFFF0F0F0),
    STEALTH("隐蔽摸鱼", 0xFFE2E8EE, 0xFFB8D4C9, 0xFF94A3B8)
}

@Serializable
enum class OverlayLayout(val label: String, val heightDp: Int) {
    SINGLE_LINE("单行", 104),
    DOUBLE_LINE("双行", 138),
    ALBUM_CARD("封面小窗", 124),
    STEALTH_STRIP("极简摸鱼条", 76);

    fun widthDp(lyricWidth: Int): Int = when (this) {
        ALBUM_CARD -> 340
        STEALTH_STRIP -> 460
        else -> lyricWidth
    }
}

@Serializable
data class OverlayAppearance(
    val preset: OverlayPreset = OverlayPreset.MINT,
    val layout: OverlayLayout = OverlayLayout.DOUBLE_LINE,
    val fontName: String = "",
    val outlineDp: Float = 0f,
    val wordHighlight: Boolean = true
)
