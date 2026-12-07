package com.synclyric.desktop.win32

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Window
import kotlin.math.roundToInt

/**
 * Applies Win32 extended styles for the office-friendly floating lyric overlay:
 * hidden from Taskbar/Alt+Tab (WS_EX_TOOLWINDOW), no focus stealing (WS_EX_NOACTIVATE),
 * and toggleable mouse click-through (WS_EX_LAYERED | WS_EX_TRANSPARENT).
 */
object Win32WindowHelper {
    private const val GWL_EXSTYLE = -20
    private const val WS_EX_TRANSPARENT = 0x00000020
    private const val WS_EX_TOOLWINDOW = 0x00000080
    private const val WS_EX_LAYERED = 0x00080000
    private const val WS_EX_NOACTIVATE = 0x08000000

    private const val SWP_NOSIZE = 0x0001
    private const val SWP_NOMOVE = 0x0002
    private const val SWP_NOACTIVATE = 0x0010
    private const val SWP_FRAMECHANGED = 0x0020
    private val HWND_TOPMOST = HWND(Pointer.createConstant(-1L))

    private fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().lowercase().contains("win")

    private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20

    @Structure.FieldOrder("cxLeftWidth", "cxRightWidth", "cyTopHeight", "cyBottomHeight")
    class DwmMargins : Structure() {
        @JvmField var cxLeftWidth: Int = 1
        @JvmField var cxRightWidth: Int = 1
        @JvmField var cyTopHeight: Int = 1
        @JvmField var cyBottomHeight: Int = 1
    }

    private interface Dwmapi : StdCallLibrary {
        fun DwmSetWindowAttribute(hwnd: HWND, dwAttribute: Int, pvAttribute: IntByReference, cbAttribute: Int): Int
        fun DwmExtendFrameIntoClientArea(hwnd: HWND, pMarInset: DwmMargins): Int

        companion object {
            val INSTANCE: Dwmapi by lazy { Native.load("dwmapi", Dwmapi::class.java) }
        }
    }

    fun applyDarkWindowChrome(awtWindow: Window) {
        if (!isWindows() || !awtWindow.isDisplayable) return
        runCatching {
            val pointer = Native.getComponentPointer(awtWindow) ?: return
            val hwnd = HWND(pointer)
            Dwmapi.INSTANCE.DwmSetWindowAttribute(
                hwnd,
                DWMWA_USE_IMMERSIVE_DARK_MODE,
                IntByReference(1),
                4
            )
            Dwmapi.INSTANCE.DwmExtendFrameIntoClientArea(hwnd, DwmMargins())
        }
    }

    fun applyOverlayStyles(awtWindow: Window, clickThrough: Boolean) {
        if (!isWindows() || !awtWindow.isDisplayable) return
        runCatching {
            val pointer = Native.getComponentPointer(awtWindow) ?: return
            val hwnd = HWND(pointer)
            val user32 = User32.INSTANCE
            var exStyle = user32.GetWindowLong(hwnd, GWL_EXSTYLE)
            exStyle = exStyle or WS_EX_TOOLWINDOW or WS_EX_NOACTIVATE
            exStyle = if (clickThrough) {
                exStyle or WS_EX_LAYERED or WS_EX_TRANSPARENT
            } else {
                exStyle and WS_EX_TRANSPARENT.inv()
            }
            user32.SetWindowLong(hwnd, GWL_EXSTYLE, exStyle)
            user32.SetWindowPos(
                hwnd,
                HWND_TOPMOST,
                0,
                0,
                0,
                0,
                SWP_NOMOVE or SWP_NOSIZE or SWP_NOACTIVATE or SWP_FRAMECHANGED
            )
        }
    }

    fun applyToolWindowStyle(awtWindow: Window) {
        if (!isWindows() || !awtWindow.isDisplayable) return
        runCatching {
            val pointer = Native.getComponentPointer(awtWindow) ?: return
            val hwnd = HWND(pointer)
            val user32 = User32.INSTANCE
            var exStyle = user32.GetWindowLong(hwnd, GWL_EXSTYLE)
            exStyle = (exStyle or WS_EX_TOOLWINDOW) and WS_EX_NOACTIVATE.inv() and WS_EX_TRANSPARENT.inv()
            user32.SetWindowLong(hwnd, GWL_EXSTYLE, exStyle)
            user32.SetWindowPos(
                hwnd,
                HWND_TOPMOST,
                0,
                0,
                0,
                0,
                SWP_NOMOVE or SWP_NOSIZE or SWP_FRAMECHANGED
            )
        }
    }

    /**
     * Positions a tray flyout menu near the cursor while keeping it completely inside
     * the usable work area (avoiding clipping behind the Windows taskbar or screen edges).
     */
    fun positionPopupNearCursor(
        cursorX: Int,
        cursorY: Int,
        widthDp: Int,
        heightDp: Int
    ): Pair<Int, Int> {
        val usable = findUsableBoundsAt(cursorX, cursorY)
            ?: return (cursorX - widthDp).coerceAtLeast(0) to (cursorY - heightDp - 8).coerceAtLeast(0)

        val preferredX = (cursorX - widthDp / 2).coerceIn(
            usable.x + 8,
            (usable.x + usable.width - widthDp - 8).coerceAtLeast(usable.x + 8)
        )
        val fitsAbove = cursorY - heightDp - 8 >= usable.y
        val preferredY = if (fitsAbove) {
            cursorY - heightDp - 8
        } else {
            (cursorY + 8).coerceAtMost((usable.y + usable.height - heightDp - 8).coerceAtLeast(usable.y))
        }
        return preferredX to preferredY
    }

    private fun findUsableBoundsAt(x: Int, y: Int): Rectangle? {
        val ge = runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment() }.getOrNull() ?: return null
        val screens = ge.screenDevices.mapNotNull { device ->
            runCatching {
                val gc = device.defaultConfiguration
                val bounds = gc.bounds
                val insets = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(gc)
                bounds to Rectangle(
                    bounds.x + insets.left,
                    bounds.y + insets.top,
                    (bounds.width - insets.left - insets.right).coerceAtLeast(320),
                    (bounds.height - insets.top - insets.bottom).coerceAtLeast(240)
                )
            }.getOrNull()
        }
        if (screens.isEmpty()) return null
        return screens.firstOrNull { (full, _) -> full.contains(x, y) }?.second ?: screens.first().second
    }

    /**
     * Ensures saved overlay coordinates fall inside at least one connected monitor's
     * usable screen bounds (recovering cleanly after disconnecting an external display).
     */
    fun clampToVisibleMonitor(x: Int, y: Int, width: Int, height: Int): Pair<Int, Int> {
        val ge = runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment() }.getOrNull()
            ?: return x to y
        val screens = ge.screenDevices.mapNotNull { device ->
            runCatching {
                val gc = device.defaultConfiguration
                val bounds = gc.bounds
                val insets = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(gc)
                Rectangle(
                    bounds.x + insets.left,
                    bounds.y + insets.top,
                    (bounds.width - insets.left - insets.right).coerceAtLeast(320),
                    (bounds.height - insets.top - insets.bottom).coerceAtLeast(240)
                )
            }.getOrNull()
        }
        if (screens.isEmpty()) return x to y

        val targetRect = Rectangle(x, y, width, height)
        val intersectsAny = screens.any { screen ->
            val inter = screen.intersection(targetRect)
            !inter.isEmpty && inter.width >= 100 && inter.height >= 40
        }
        if (intersectsAny) return x to y

        val primary = screens.first()
        val fallbackX = primary.x + ((primary.width - width) / 2.0).roundToInt().coerceAtLeast(0)
        val fallbackY = (primary.y + primary.height - height - 48).coerceAtLeast(primary.y)
        return fallbackX to fallbackY
    }
}
