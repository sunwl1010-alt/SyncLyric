package com.synclyric.protocol

data class PairingInfo(
    val host: String,
    val port: Int,
    val token: String
)

/**
 * Parses pairing QR/deep-link payloads of the form:
 * synclyric://<host>:<port>?token=<pin>
 */
object PairingUriParser {
    private const val SCHEME_PREFIX = "synclyric://"
    private const val DEFAULT_PORT = 18421

    fun parse(raw: String): PairingInfo? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith(SCHEME_PREFIX, ignoreCase = true)) return null

        val remainder = trimmed.substring(SCHEME_PREFIX.length)
        val qIdx = remainder.indexOf('?')
        val authorityPart = (if (qIdx >= 0) remainder.substring(0, qIdx) else remainder)
            .substringBefore('/')
            .trim()
        if (authorityPart.isEmpty()) return null

        val queryPart = if (qIdx >= 0) remainder.substring(qIdx + 1) else ""

        val host: String
        val port: Int
        if (authorityPart.startsWith("[")) {
            val closeBracket = authorityPart.indexOf(']')
            if (closeBracket <= 1) return null
            host = authorityPart.substring(1, closeBracket).trim()
            val afterBracket = authorityPart.substring(closeBracket + 1)
            port = if (afterBracket.isEmpty()) {
                DEFAULT_PORT
            } else if (afterBracket.startsWith(":")) {
                afterBracket.substring(1).toIntOrNull() ?: return null
            } else {
                return null
            }
        } else {
            val colonCount = authorityPart.count { it == ':' }
            if (colonCount > 1) return null
            if (colonCount == 1) {
                val colonIdx = authorityPart.indexOf(':')
                host = authorityPart.substring(0, colonIdx).trim()
                val portStr = authorityPart.substring(colonIdx + 1).trim()
                port = portStr.toIntOrNull() ?: return null
            } else {
                host = authorityPart
                port = DEFAULT_PORT
            }
        }

        if (host.isBlank() || host.any { it.isWhitespace() }) return null
        if (port !in 1..65535) return null

        val params = parseQueryParams(queryPart)
        val token = (params["token"] ?: params["pin"]).orEmpty().trim()
        return PairingInfo(host = host, port = port, token = token)
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val result = mutableMapOf<String, String>()
        query.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val eqIdx = pair.indexOf('=')
            if (eqIdx > 0) {
                val k = pair.substring(0, eqIdx).trim().lowercase()
                val v = pair.substring(eqIdx + 1).trim()
                if (k.isNotEmpty()) {
                    result[k] = v
                }
            }
        }
        return result
    }
}
