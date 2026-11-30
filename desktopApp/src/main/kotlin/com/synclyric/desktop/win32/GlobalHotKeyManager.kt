package com.synclyric.desktop.win32

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.platform.win32.WinUser
import com.synclyric.protocol.RemoteCommand
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class HotKeyActions(
    val onToggleVisibility: () -> Unit,
    val onToggleLock: () -> Unit,
    val onRemoteCommand: (RemoteCommand) -> Unit
)

/**
 * Registers system-wide Win32 hotkeys on a dedicated message-loop thread:
 * - Ctrl+Alt+L: Boss key (show/hide overlay)
 * - Ctrl+Alt+K: Toggle click-through lock
 * - Ctrl+Alt+Space: Play/Pause
 * - Ctrl+Alt+Left / Right: Previous / Next track
 * - Ctrl+Alt+Up / Down: Volume Up / Down
 */
class GlobalHotKeyManager(
    private val actions: HotKeyActions
) {
    private val running = AtomicBoolean(false)
    private val nativeThreadId = AtomicInteger(0)
    private var workerThread: Thread? = null

    fun start(): List<String> {
        if (!System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
            return emptyList()
        }
        if (!running.compareAndSet(false, true)) return emptyList()

        val registrationFailures = mutableListOf<String>()
        val readyLatch = java.util.concurrent.CountDownLatch(1)

        workerThread = Thread({
            val user32 = User32.INSTANCE
            val tid = Kernel32.INSTANCE.GetCurrentThreadId()
            nativeThreadId.set(tid)

            val mod = MOD_CONTROL or MOD_ALT or MOD_NOREPEAT
            val bindings = listOf(
                ID_BOSS_KEY to (VK_L to "Ctrl+Alt+L"),
                ID_LOCK_TOGGLE to (VK_K to "Ctrl+Alt+K"),
                ID_PLAY_PAUSE to (VK_SPACE to "Ctrl+Alt+Space"),
                ID_PREV to (VK_LEFT to "Ctrl+Alt+Left"),
                ID_NEXT to (VK_RIGHT to "Ctrl+Alt+Right"),
                ID_VOL_UP to (VK_UP to "Ctrl+Alt+Up"),
                ID_VOL_DOWN to (VK_DOWN to "Ctrl+Alt+Down")
            )

            val registeredIds = mutableListOf<Int>()
            for ((id, keyPair) in bindings) {
                val (vk, label) = keyPair
                val ok = runCatching { user32.RegisterHotKey(null, id, mod, vk) }.getOrDefault(false)
                if (ok) {
                    registeredIds.add(id)
                } else {
                    registrationFailures.add(label)
                }
            }
            readyLatch.countDown()

            val msg = WinUser.MSG()
            while (running.get()) {
                val res = user32.GetMessage(msg, null, 0, 0)
                if (res <= 0) break
                if (msg.message == WM_HOTKEY) {
                    when (msg.wParam.toInt()) {
                        ID_BOSS_KEY -> actions.onToggleVisibility()
                        ID_LOCK_TOGGLE -> actions.onToggleLock()
                        ID_PLAY_PAUSE -> actions.onRemoteCommand(RemoteCommand.TOGGLE_PLAY_PAUSE)
                        ID_PREV -> actions.onRemoteCommand(RemoteCommand.PREVIOUS)
                        ID_NEXT -> actions.onRemoteCommand(RemoteCommand.NEXT)
                        ID_VOL_UP -> actions.onRemoteCommand(RemoteCommand.VOLUME_UP)
                        ID_VOL_DOWN -> actions.onRemoteCommand(RemoteCommand.VOLUME_DOWN)
                    }
                }
            }

            registeredIds.forEach { id ->
                runCatching { user32.UnregisterHotKey(null, id) }
            }
            nativeThreadId.set(0)
        }, "SyncLyric-HotKeyLoop").apply {
            isDaemon = true
            start()
        }

        runCatching { readyLatch.await(2, java.util.concurrent.TimeUnit.SECONDS) }
        return registrationFailures
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        val tid = nativeThreadId.get()
        if (tid != 0) {
            runCatching {
                User32.INSTANCE.PostThreadMessage(tid, WinUser.WM_QUIT, WPARAM(0), LPARAM(0))
            }
        }
        workerThread?.join(1000)
        workerThread = null
    }

    companion object {
        private const val MOD_ALT = 0x0001
        private const val MOD_CONTROL = 0x0002
        private const val MOD_NOREPEAT = 0x4000
        private const val WM_HOTKEY = 0x0312

        private const val VK_SPACE = 0x20
        private const val VK_LEFT = 0x25
        private const val VK_UP = 0x26
        private const val VK_RIGHT = 0x27
        private const val VK_DOWN = 0x28
        private const val VK_K = 0x4B
        private const val VK_L = 0x4C

        private const val ID_BOSS_KEY = 1001
        private const val ID_LOCK_TOGGLE = 1002
        private const val ID_PLAY_PAUSE = 1003
        private const val ID_PREV = 1004
        private const val ID_NEXT = 1005
        private const val ID_VOL_UP = 1006
        private const val ID_VOL_DOWN = 1007
    }
}
