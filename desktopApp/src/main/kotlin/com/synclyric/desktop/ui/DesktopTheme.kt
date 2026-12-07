package com.synclyric.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

internal object DesktopPalette {
    val canvas = Color(0xFF111416)
    val navigation = Color(0xFF15191B)
    val panel = Color(0xFF1B2022)
    val inset = Color(0xFF151A1C)
    val raised = Color(0xFF252D2E)
    val line = Color(0xFF333D3F)
    val outline = Color(0xFF687779)
    val text = Color(0xFFEFF3F1)
    val muted = Color(0xFFADBAB8)
    val accent = Color(0xFFA4E6CE)
    val onAccent = Color(0xFF122D24)
    val selected = Color(0xFF244139)
    val positive = Color(0xFF9DDEC4)
    val warning = Color(0xFFF1CB91)
    val warningSurface = Color(0xFF352C21)
    val error = Color(0xFFFFB8B1)
}

private val DesktopColors = darkColorScheme(
    primary = DesktopPalette.accent,
    onPrimary = DesktopPalette.onAccent,
    primaryContainer = DesktopPalette.selected,
    onPrimaryContainer = DesktopPalette.accent,
    secondary = DesktopPalette.accent,
    onSecondary = DesktopPalette.onAccent,
    secondaryContainer = DesktopPalette.selected,
    onSecondaryContainer = DesktopPalette.text,
    tertiary = DesktopPalette.warning,
    background = DesktopPalette.canvas,
    onBackground = DesktopPalette.text,
    surface = DesktopPalette.panel,
    onSurface = DesktopPalette.text,
    surfaceVariant = DesktopPalette.raised,
    onSurfaceVariant = DesktopPalette.muted,
    surfaceContainer = DesktopPalette.panel,
    surfaceContainerHigh = DesktopPalette.raised,
    surfaceContainerHighest = DesktopPalette.raised,
    outline = DesktopPalette.outline,
    outlineVariant = DesktopPalette.line,
    error = DesktopPalette.error
)

private val DesktopShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

@Composable
internal fun DesktopTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DesktopColors, shapes = DesktopShapes, content = content)
}

@Composable
internal fun PanelCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(
        modifier = modifier,
        colors = CardDefaults.outlinedCardColors(containerColor = DesktopPalette.panel),
        border = BorderStroke(1.dp, DesktopPalette.line),
        content = content
    )
}
