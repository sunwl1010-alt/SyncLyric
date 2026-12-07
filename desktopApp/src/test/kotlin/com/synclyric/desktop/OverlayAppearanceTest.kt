package com.synclyric.desktop

import com.synclyric.desktop.config.DesktopSettings
import com.synclyric.desktop.config.OverlayAppearance
import com.synclyric.desktop.config.OverlayLayout
import com.synclyric.desktop.config.OverlayPreset
import com.synclyric.protocol.WireJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.serialization.encodeToString

class OverlayAppearanceTest {
    @Test
    fun stealthPresetAndStripLayoutRoundTripWithCompactDimensions() {
        val appearance = OverlayAppearance(
            preset = OverlayPreset.STEALTH,
            layout = OverlayLayout.STEALTH_STRIP
        )
        assertEquals(76, appearance.layout.heightDp)
        assertEquals(460, appearance.layout.widthDp(780))

        val encoded = WireJson.encodeToString(DesktopSettings(overlayAppearance = appearance))
        val decoded = WireJson.decodeFromString<DesktopSettings>(encoded)
        assertEquals(OverlayPreset.STEALTH, decoded.overlayAppearance.preset)
        assertEquals(OverlayLayout.STEALTH_STRIP, decoded.overlayAppearance.layout)
    }

    @Test
    fun customVectorAppIconsExistOnClasspath() {
        val cl = Thread.currentThread().contextClassLoader
        assertNotNull(cl.getResourceAsStream("app-icon.png"))
        assertNotNull(cl.getResourceAsStream("app-icon.ico"))
    }
}
