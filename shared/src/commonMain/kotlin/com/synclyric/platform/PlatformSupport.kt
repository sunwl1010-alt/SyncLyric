package com.synclyric.platform

import io.ktor.client.HttpClient

/** Returns a monotonic clock reading in milliseconds. */
expect fun currentMonoTimeMs(): Long

/** Returns wall-clock epoch time in milliseconds. */
expect fun currentEpochTimeMs(): Long

/** Creates an HTTP client configured with short timeouts and WebSockets support. */
expect fun createDefaultHttpClient(): HttpClient

/** URL-encodes a UTF-8 query parameter. */
expect fun urlEncode(value: String): String

/** Decodes a Base64-encoded UTF-8 string, returning null on invalid input. */
expect fun decodeBase64ToUtf8(base64: String): String?
