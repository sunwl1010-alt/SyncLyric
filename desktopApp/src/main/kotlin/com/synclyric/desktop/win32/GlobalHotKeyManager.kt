package com.synclyric.desktop.win32

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.platform.win32.WinUser
import com.synclyric.desktop.config.HotKeyAction
import com.synclyric.desktop.config.HotKeyChord
import com.synclyric.desktop.config.HotKeySettings
import java.awt.EventQueue
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

data class HotKeyUpdateResult(
    val error: String? = null,
    val unavailable: Set<HotKeyAction> = emptySet()
)

class GlobalHotKeyManager(private val onHotKey: (HotKeyAction) -> Unit) {
    private data class Registration(val id: Int, val action: HotKeyAction)

    private val requests = ConcurrentLinkedQueue<FutureTask<HotKeyUpdateResult>>()
    private val registrations = mutableMapOf<HotKeyChord, Registration>()
    private var configured = HotKeySettings(enabled = false)
    private var workerThread: Thread? = null

    @Volatile
    private var nativeThreadId = 0

    @Synchronized
    fun start(settings: HotKeySettings): HotKeyUpdateResult {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) {
            return HotKeyUpdateResult(error = "当前系统不支持 Windows 全局热键")
        }
        if (workerThread == null) {
            val ready = CountDownLatch(1)
            workerThread = Thread({ runLoop(ready) }, "SyncLyric-HotKeyLoop").apply {
                isDaemon = true
                start()
            }
            ready.await(2, TimeUnit.SECONDS)
        }
        return requestUpdate(settings, allowUnavailable = true)
    }

    @Synchronized
    fun update(settings: HotKeySettings): HotKeyUpdateResult =
        requestUpdate(settings, allowUnavailable = false)

    @Synchronized
    fun stop() {
        val id = nativeThreadId
        if (id == 0) return
        User32.INSTANCE.PostThreadMessage(id, WinUser.WM_QUIT, WPARAM(0), LPARAM(0))
        workerThread?.join(1000)
    }

    private fun requestUpdate(settings: HotKeySettings, allowUnavailable: Boolean): HotKeyUpdateResult {
        val id = nativeThreadId
        if (id == 0) return HotKeyUpdateResult(error = "全局热键服务尚未就绪")

        val task = FutureTask { applySettings(settings, allowUnavailable) }
        requests.add(task)
        if (User32.INSTANCE.PostThreadMessage(id, WM_UPDATE_HOTKEYS, WPARAM(0), LPARAM(0)) == 0) {
            requests.remove(task)
            return HotKeyUpdateResult(error = "无法更新全局热键")
        }
        return runCatching { task.get() }
            .getOrElse { HotKeyUpdateResult(error = "无法更新全局热键") }
    }

    private fun runLoop(ready: CountDownLatch) {
        val user32 = User32.INSTANCE
        val message = WinUser.MSG()
        // PeekMessage creates the queue before another thread posts an update.
        user32.PeekMessage(message, null, 0, 0, 0)
        nativeThreadId = Kernel32.INSTANCE.GetCurrentThreadId()
        ready.countDown()

        try {
            while (user32.GetMessage(message, null, 0, 0) > 0) {
                when (message.message) {
                    WM_UPDATE_HOTKEYS -> {
                        while (true) {
                            val request = requests.poll() ?: break
                            request.run()
                        }
                    }
                    WM_HOTKEY -> {
                        val action = registrations.values.firstOrNull { it.id == message.wParam.toInt() }?.action
                        if (action != null) EventQueue.invokeLater { onHotKey(action) }
                    }
                }
            }
        } finally {
            nativeThreadId = 0
            registrations.values.forEach { user32.UnregisterHotKey(null, it.id) }
            registrations.clear()
            while (true) {
                val request = requests.poll() ?: break
                request.cancel(false)
            }
        }
    }

    private fun applySettings(settings: HotKeySettings, allowUnavailable: Boolean): HotKeyUpdateResult {
        val desired = settings.activeBindings()
        val duplicate = desired.entries.groupBy { it.value }.values.firstOrNull { it.size > 1 }
        if (duplicate != null) {
            return HotKeyUpdateResult(
                error = "${duplicate.first().value.label} 已用于${duplicate.joinToString("、") { it.key.title }}"
            )
        }

        val previous = configured.activeBindings()
        val added = mutableMapOf<HotKeyChord, Registration>()
        val unavailable = mutableSetOf<HotKeyAction>()
        val occupiedIds = registrations.values.mapTo(mutableSetOf()) { it.id }
        val user32 = User32.INSTANCE

        // Stage new registrations first so a rejected change leaves the old shortcuts active.
        for ((action, chord) in desired) {
            if (chord in registrations) continue
            val id = (1001 until 1001 + HotKeyAction.entries.size * 2).first { it !in occupiedIds }
            var modifiers = MOD_NOREPEAT
            if (chord.alt) modifiers = modifiers or MOD_ALT
            if (chord.ctrl) modifiers = modifiers or MOD_CONTROL
            if (chord.shift) modifiers = modifiers or MOD_SHIFT

            if (chord.isValid && user32.RegisterHotKey(null, id, modifiers, chord.keyCode)) {
                occupiedIds.add(id)
                added[chord] = Registration(id, action)
            } else if (!allowUnavailable && previous[action] != chord) {
                added.values.forEach { user32.UnregisterHotKey(null, it.id) }
                return HotKeyUpdateResult(error = "无法注册 ${chord.label}，可能已被 Windows 或其他应用占用")
            } else {
                unavailable.add(action)
            }
        }

        registrations.putAll(added)
        val targetByChord = desired.entries.associate { it.value to it.key }
        val entries = registrations.iterator()
        while (entries.hasNext()) {
            val entry = entries.next()
            val action = targetByChord[entry.key]
            if (action == null) {
                user32.UnregisterHotKey(null, entry.value.id)
                entries.remove()
            } else {
                entry.setValue(entry.value.copy(action = action))
            }
        }
        configured = settings
        return HotKeyUpdateResult(unavailable = unavailable)
    }

    companion object {
        private const val MOD_ALT = 0x0001
        private const val MOD_CONTROL = 0x0002
        private const val MOD_SHIFT = 0x0004
        private const val MOD_NOREPEAT = 0x4000
        private const val WM_HOTKEY = 0x0312
        private const val WM_UPDATE_HOTKEYS = 0x8001
    }
}
