package com.synclyric.desktop.config

import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.channels.FileChannel
import java.nio.channels.FileLock

/**
 * Prevents running multiple desktop SyncLyric instances simultaneously via an OS kernel FileLock.
 */
class SingleInstanceGuard(
    private val lockFile: File = File(DesktopSettingsStore.resolveDefaultAppDataDir(), "synclyric.lock")
) {
    private var channel: FileChannel? = null
    private var lock: FileLock? = null

    fun tryAcquire(): Boolean {
        if (lock != null) return true
        return runCatching {
            lockFile.parentFile?.mkdirs()
            val raf = RandomAccessFile(lockFile, "rw")
            val ch = raf.channel
            val acquired = ch.tryLock()
            if (acquired != null) {
                channel = ch
                lock = acquired
                true
            } else {
                runCatching { ch.close() }
                false
            }
        }.getOrDefault(false)
    }

    fun release() {
        runCatching { lock?.release() }
        runCatching { channel?.close() }
        lock = null
        channel = null
    }

    companion object {
        fun notifyRunningInstance(port: Int): Boolean = runCatching {
            val url = URL("http://127.0.0.1:$port/activate")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 500
                readTimeout = 500
            }
            val code = conn.responseCode
            conn.disconnect()
            code in 200..299
        }.getOrDefault(false)
    }
}
