package com.synclyric.desktop.config

import com.synclyric.protocol.LyricDisplayMode
import com.synclyric.protocol.LyricFetchMode
import com.synclyric.protocol.WireJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import kotlin.random.Random

@Serializable
data class DesktopSettings(
    val overlayX: Int = 260,
    val overlayY: Int = 820,
    val overlayWidth: Int = 780,
    val overlayLocked: Boolean = false,
    val overlayVisible: Boolean = true,
    val fontSizeSp: Float = 24f,
    val displayMode: LyricDisplayMode = LyricDisplayMode.BILINGUAL,
    val fetchMode: LyricFetchMode = LyricFetchMode.AUTO_FALLBACK,
    val offlineLrcDir: String = "",
    val pairingToken: String = generateDefaultPin(),
    val serverPort: Int = 18421,
    val bleEnabled: Boolean = true,
    val bleAutoReconnect: Boolean = true,
    val lastBleDeviceAddress: String = "",
    val lastBleDeviceName: String = "",
    val hotKeys: HotKeySettings = HotKeySettings(),
    val overlayAppearance: OverlayAppearance = OverlayAppearance()
) {
    companion object {
        fun generateDefaultPin(): String = Random.nextInt(100_000, 999_999).toString()
    }
}

class DesktopSettingsStore(
    val appDataDir: File = resolveDefaultAppDataDir()
) {
    private val settingsFile = File(appDataDir, "settings.json")
    val cacheDbFile: File = File(appDataDir, "synclyric_cache.db")

    init {
        appDataDir.mkdirs()
    }

    fun load(): DesktopSettings {
        if (!settingsFile.exists()) {
            val initial = DesktopSettings()
            save(initial)
            return initial
        }
        return runCatching {
            WireJson.decodeFromString<DesktopSettings>(settingsFile.readText(Charsets.UTF_8))
        }.getOrElse {
            val fallback = DesktopSettings()
            save(fallback)
            fallback
        }
    }

    fun save(settings: DesktopSettings) {
        runCatching {
            appDataDir.mkdirs()
            settingsFile.writeText(WireJson.encodeToString(settings), Charsets.UTF_8)
        }
    }

    companion object {
        fun resolveDefaultAppDataDir(): File {
            val appData = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
            return if (appData != null) {
                File(appData, "SyncLyric")
            } else {
                File(System.getProperty("user.home"), ".synclyric")
            }
        }
    }
}
