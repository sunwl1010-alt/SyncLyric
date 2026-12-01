package com.synclyric.platform

import android.os.SystemClock
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

actual fun currentMonoTimeMs(): Long = SystemClock.elapsedRealtime()

actual fun currentEpochTimeMs(): Long = System.currentTimeMillis()

actual fun createDefaultHttpClient(): HttpClient = HttpClient(OkHttp) {
    engine {
        config {
            connectTimeout(2500, TimeUnit.MILLISECONDS)
            readTimeout(2500, TimeUnit.MILLISECONDS)
            writeTimeout(2500, TimeUnit.MILLISECONDS)
        }
    }
    install(WebSockets)
}

actual fun urlEncode(value: String): String =
    URLEncoder.encode(value, StandardCharsets.UTF_8.name())

actual fun decodeBase64ToUtf8(base64: String): String? = runCatching {
    val clean = base64.replace("\n", "").replace("\r", "").trim()
    String(Base64.getDecoder().decode(clean), StandardCharsets.UTF_8)
}.getOrNull()

actual fun gzipCompress(data: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    GZIPOutputStream(out).use { gzip ->
        gzip.write(data)
    }
    return out.toByteArray()
}

actual fun gzipDecompress(data: ByteArray, maxOutputBytes: Int): ByteArray? = runCatching {
    if (maxOutputBytes <= 0) return null
    GZIPInputStream(ByteArrayInputStream(data)).use { gzip ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (true) {
            val read = gzip.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxOutputBytes) return null
            out.write(buf, 0, read)
        }
        out.toByteArray()
    }
}.getOrNull()
