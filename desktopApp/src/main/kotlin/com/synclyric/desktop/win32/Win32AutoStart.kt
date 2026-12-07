package com.synclyric.desktop.win32

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.nio.file.Files
import java.nio.file.Path

internal object Win32AutoStart {
    private const val RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val VALUE_NAME = "SyncLyric"

    private val launchCommand: String? = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
        ProcessHandle.current().info().command().orElse(null)?.let { Path.of(it) }?.takeIf {
            it.fileName.toString().equals("SyncLyric.exe", ignoreCase = true) && Files.isRegularFile(it)
        }?.let { "\"$it\" --background" }
    } else {
        null
    }

    val available: Boolean get() = launchCommand != null

    fun isEnabled(): Boolean = available && runCatching {
        Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, RUN_KEY, VALUE_NAME) &&
            Advapi32Util.registryGetStringValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, VALUE_NAME) == launchCommand
    }.getOrDefault(false)

    fun setEnabled(enabled: Boolean): Result<Unit> = runCatching {
        val command = checkNotNull(launchCommand)
        if (enabled) {
            Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, RUN_KEY)
            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, VALUE_NAME, command)
        } else if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, RUN_KEY, VALUE_NAME)) {
            Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, VALUE_NAME)
        }
    }
}
