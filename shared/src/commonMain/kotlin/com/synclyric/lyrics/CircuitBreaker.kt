package com.synclyric.lyrics

import com.synclyric.platform.currentMonoTimeMs

enum class ProviderFailureReason {
    BLOCK_PAGE,
    SSL_ERROR,
    TIMEOUT,
    HTTP_ERROR
}

data class ProviderCircuitState(
    val providerId: String,
    val isOpen: Boolean,
    val reason: ProviderFailureReason?,
    val remainingMs: Long
)

class InterceptPageException(message: String) : IllegalStateException(message)

/**
 * Per-provider circuit breaker that trips for 10 minutes on timeouts, SSL errors,
 * or corporate HTTP 200 HTML intercept pages.
 */
class CircuitBreaker(
    private val monoTimeMs: () -> Long = ::currentMonoTimeMs,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS
) {
    private data class Entry(
        val openedAtMonoMs: Long,
        val reason: ProviderFailureReason
    )

    private val states = mutableMapOf<String, Entry>()

    @Synchronized
    fun canAttempt(providerId: String): Boolean {
        val entry = states[providerId] ?: return true
        val elapsed = monoTimeMs() - entry.openedAtMonoMs
        return if (elapsed >= cooldownMs) {
            states.remove(providerId)
            true
        } else {
            false
        }
    }

    @Synchronized
    fun recordSuccess(providerId: String) {
        states.remove(providerId)
    }

    @Synchronized
    fun recordFailure(providerId: String, reason: ProviderFailureReason) {
        states[providerId] = Entry(
            openedAtMonoMs = monoTimeMs(),
            reason = reason
        )
    }

    @Synchronized
    fun statusSnapshot(providerIds: List<String>): List<ProviderCircuitState> {
        val now = monoTimeMs()
        return providerIds.map { id ->
            val entry = states[id]
            if (entry == null) {
                ProviderCircuitState(id, isOpen = false, reason = null, remainingMs = 0L)
            } else {
                val remaining = (cooldownMs - (now - entry.openedAtMonoMs)).coerceAtLeast(0L)
                if (remaining == 0L) {
                    states.remove(id)
                    ProviderCircuitState(id, isOpen = false, reason = null, remainingMs = 0L)
                } else {
                    ProviderCircuitState(id, isOpen = true, reason = entry.reason, remainingMs = remaining)
                }
            }
        }
    }

    @Synchronized
    fun resetAll() {
        states.clear()
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS = 10 * 60 * 1_000L

        /**
         * Rejects corporate network-management HTML block pages that return HTTP 200
         * with text/html content or markup starting with '<'.
         */
        fun isLikelyJsonResponse(contentType: String?, body: String): Boolean {
            val trimmed = body.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
            if (trimmed.isEmpty()) return false
            if (trimmed.startsWith("<")) return false
            val ct = contentType?.lowercase().orEmpty()
            if (ct.contains("text/html") || ct.contains("application/xhtml")) return false
            return trimmed.startsWith("{") || trimmed.startsWith("[")
        }

        fun classifyThrowable(t: Throwable): ProviderFailureReason {
            val chain = generateSequence(t) { it.cause }
            for (err in chain) {
                val name = err::class.simpleName.orEmpty().lowercase()
                val msg = err.message.orEmpty().lowercase()
                if (err is InterceptPageException) return ProviderFailureReason.BLOCK_PAGE
                if (name.contains("ssl") || name.contains("cert") || msg.contains("ssl") ||
                    msg.contains("certificate") || msg.contains("handshake") || msg.contains("trust anchor")
                ) {
                    return ProviderFailureReason.SSL_ERROR
                }
                if (name.contains("timeout") || msg.contains("timeout") || msg.contains("timed out")) {
                    return ProviderFailureReason.TIMEOUT
                }
            }
            return ProviderFailureReason.HTTP_ERROR
        }
    }
}
