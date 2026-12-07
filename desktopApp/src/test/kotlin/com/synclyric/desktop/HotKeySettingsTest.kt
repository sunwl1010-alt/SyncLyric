package com.synclyric.desktop

import com.synclyric.desktop.config.DesktopSettings
import com.synclyric.desktop.config.HotKeyAction
import com.synclyric.desktop.config.HotKeyBinding
import com.synclyric.desktop.config.HotKeyChord
import com.synclyric.protocol.WireJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString

class HotKeySettingsTest {
    @Test
    fun settingsWrittenBeforeHotKeysKeepAllDefaultBindings() {
        val settings = WireJson.decodeFromString<DesktopSettings>("""{"serverPort":18500,"overlayVisible":false}""")

        assertEquals(18500, settings.serverPort)
        assertFalse(settings.overlayVisible)
        assertEquals(7, settings.hotKeys.activeBindings().size)
        assertEquals(HotKeyChord('L'.code), settings.hotKeys.activeBindings()[HotKeyAction.TOGGLE_VISIBILITY])
    }

    @Test
    fun customAndDisabledBindingsSurviveSavingWithTheMasterSwitchOff() {
        val action = HotKeyAction.TOGGLE_VISIBILITY
        val chord = HotKeyChord('M'.code, alt = false, shift = true)
        val settings = DesktopSettings()
        val hotKeys = settings.hotKeys.withBinding(action, HotKeyBinding(chord, enabled = false)).copy(enabled = false)
        val reloaded = WireJson.decodeFromString<DesktopSettings>(WireJson.encodeToString(settings.copy(hotKeys = hotKeys)))

        assertTrue(reloaded.hotKeys.activeBindings().isEmpty())
        val reenabled = reloaded.hotKeys.copy(enabled = true)
        assertEquals(HotKeyBinding(chord, enabled = false), reenabled.binding(action))
        assertEquals(6, reenabled.activeBindings().size)
        assertFalse(action in reenabled.activeBindings())
    }
}
