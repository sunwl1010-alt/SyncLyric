package com.synclyric.lyrics

import kotlin.math.abs

data class LyricWord(
    val startMs: Long,
    val durationMs: Long,
    val startIndex: Int,
    val endIndex: Int
) {
    fun progressAt(positionMs: Long): Float = when {
        positionMs < startMs -> 0f
        durationMs == 0L -> 1f
        else -> ((positionMs.toDouble() - startMs) / durationMs).coerceIn(0.0, 1.0).toFloat()
    }
}

data class LyricLine(
    val startMs: Long,
    val original: String,
    val translated: String? = null,
    val words: List<LyricWord> = emptyList()
)

data class ParsedLyrics(
    val lines: List<LyricLine>,
    val rawLrc: String,
    val rawTranslatedLrc: String? = null,
    val provider: String = ""
) {
    val isEmpty: Boolean get() = lines.isEmpty()
}

/**
 * Parses line-timed LRC and plain-text YRC/QRC (including [offset:...] tags)
 * and merges optional translated LRC tracks within a ±50ms alignment tolerance.
 */
object LrcParser {
    private val timestampRegex = Regex("""\[(\d{1,3}):(\d{1,2})(?:[:.](\d{1,3}))?\]""")
    private val offsetTagRegex = Regex("""\[offset:\s*([+-]?\d+)\s*\]""", RegexOption.IGNORE_CASE)

    fun parse(
        rawLrc: String,
        rawTranslatedLrc: String? = null,
        provider: String = ""
    ): ParsedLyrics {
        val primary = parseSingleTrack(rawLrc)
        if (primary.isEmpty()) {
            return ParsedLyrics(emptyList(), rawLrc, rawTranslatedLrc, provider)
        }
        val translated = if (!rawTranslatedLrc.isNullOrBlank()) {
            parseSingleTrack(rawTranslatedLrc)
        } else {
            emptyList()
        }
        val merged = mergeBilingual(primary, translated)
        return ParsedLyrics(
            lines = merged,
            rawLrc = rawLrc,
            rawTranslatedLrc = rawTranslatedLrc,
            provider = provider
        )
    }

    private fun parseSingleTrack(raw: String): List<LyricLine> {
        val timedOffset = offsetTagRegex.findAll(raw).lastOrNull()?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        return TimedLyricParser.parse(raw, timedOffset).ifEmpty { parseLrcTrack(raw) }
    }

    private fun parseLrcTrack(raw: String): List<LyricLine> {
        if (raw.isBlank()) return emptyList()
        var globalOffsetMs = 0L
        val entries = mutableListOf<LyricLine>()

        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach

            offsetTagRegex.find(trimmed)?.let { match ->
                globalOffsetMs = match.groupValues[1].toLongOrNull() ?: 0L
                return@forEach
            }

            val matches = timestampRegex.findAll(trimmed).toList()
            if (matches.isEmpty()) return@forEach

            val text = trimmed.replace(timestampRegex, "").trim()
            matches.forEach { m ->
                val min = m.groupValues[1].toLongOrNull() ?: 0L
                val sec = m.groupValues[2].toLongOrNull() ?: 0L
                val fracRaw = m.groupValues[3]
                val ms = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                val ts = (min * 60_000L + sec * 1_000L + ms - globalOffsetMs).coerceAtLeast(0L)
                entries.add(LyricLine(startMs = ts, original = text))
            }
        }

        // Keep chronological order; drop blank spacer lines only if all lines are blank,
        // otherwise keep empty lines as instrumental breaks when useful.
        return entries.sortedBy { it.startMs }
    }

    private fun mergeBilingual(
        primary: List<LyricLine>,
        translated: List<LyricLine>,
        toleranceMs: Long = 50L
    ): List<LyricLine> {
        if (translated.isEmpty()) {
            return primary
        }

        val usedTranslated = BooleanArray(translated.size)
        return primary.map { line ->
            var bestIdx = -1
            var bestDiff = Long.MAX_VALUE
            for (i in translated.indices) {
                if (usedTranslated[i]) continue
                val diff = abs(translated[i].startMs - line.startMs)
                if (diff <= toleranceMs && diff < bestDiff) {
                    bestDiff = diff
                    bestIdx = i
                }
                if (translated[i].startMs - line.startMs > toleranceMs) break
            }
            val transText = if (bestIdx >= 0) {
                usedTranslated[bestIdx] = true
                translated[bestIdx].original.takeIf { it.isNotBlank() && it != line.original }
            } else {
                null
            }
            line.copy(translated = transText)
        }
    }

    /** Binary-searches the active lyric index for [positionMs], or -1 before the first line. */
    fun findActiveLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty() || positionMs < lines.first().startMs) return -1
        var low = 0
        var high = lines.lastIndex
        var answer = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].startMs <= positionMs) {
                answer = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return answer
    }
}
