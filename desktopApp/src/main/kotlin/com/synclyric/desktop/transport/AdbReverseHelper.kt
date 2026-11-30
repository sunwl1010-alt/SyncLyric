package com.synclyric.desktop.transport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class AdbReverseResult(
    val success: Boolean,
    val message: String
)

object AdbReverseHelper {

    suspend fun setupReverse(port: Int): AdbReverseResult = withContext(Dispatchers.IO) {
        val adbPath = findAdbExecutable()
            ?: return@withContext AdbReverseResult(
                false,
                "未找到 adb.exe（请确认已安装 Android SDK Platform-Tools 或将其加入 PATH）"
            )

        val devicesOut = runCommand(listOf(adbPath, "devices"))
            ?: return@withContext AdbReverseResult(false, "执行 adb devices 失败")

        val serials = devicesOut.lines()
            .drop(1)
            .map { it.trim() }
            .filter { it.isNotBlank() && it.endsWith("\tdevice") }
            .map { it.substringBefore("\t").trim() }

        if (serials.isEmpty()) {
            return@withContext AdbReverseResult(
                false,
                "未检测到已授权的 USB 调试手机（请开启手机 USB 调试并点击“允许 USB 调试”）"
            )
        }

        val failed = mutableListOf<String>()
        for (serial in serials) {
            val res = runCommand(listOf(adbPath, "-s", serial, "reverse", "tcp:$port", "tcp:$port"))
            if (res == null) {
                failed.add(serial)
            }
        }

        if (failed.isEmpty()) {
            AdbReverseResult(
                true,
                "已为 ${serials.size} 台设备映射 USB 通道 (tcp:$port -> tcp:$port)，手机端选择 USB 模式即可直连"
            )
        } else {
            AdbReverseResult(false, "部分设备执行 adb reverse 失败: ${failed.joinToString(", ")}")
        }
    }

    fun findAdbExecutable(): String? {
        val candidates = buildList {
            System.getenv("ANDROID_HOME")?.takeIf { it.isNotBlank() }?.let {
                add(File(it, "platform-tools\\adb.exe"))
            }
            System.getenv("ANDROID_SDK_ROOT")?.takeIf { it.isNotBlank() }?.let {
                add(File(it, "platform-tools\\adb.exe"))
            }
            System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let {
                add(File(it, "Android\\Sdk\\platform-tools\\adb.exe"))
            }
            add(File("D:\\Program Files\\Android\\sdk\\platform-tools\\adb.exe"))
            add(File("D:\\Android\\Sdk\\platform-tools\\adb.exe"))
        }
        candidates.firstOrNull { it.exists() && it.isFile }?.let { return it.absolutePath }

        // Check PATH via where.exe
        val pathHit = runCatching {
            val proc = ProcessBuilder("where.exe", "adb").redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText().lines().firstOrNull { it.isNotBlank() }
            if (proc.waitFor() == 0 && out != null && File(out.trim()).exists()) out.trim() else null
        }.getOrNull()
        return pathHit
    }

    private fun runCommand(args: List<String>): String? = runCatching {
        val proc = ProcessBuilder(args).redirectErrorStream(true).start()
        val output = proc.inputStream.bufferedReader(Charsets.UTF_8).readText()
        val exitCode = proc.waitFor()
        if (exitCode == 0) output else null
    }.getOrNull()
}
