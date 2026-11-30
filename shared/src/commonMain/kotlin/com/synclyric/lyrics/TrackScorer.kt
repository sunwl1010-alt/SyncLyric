package com.synclyric.lyrics

import com.synclyric.lyrics.providers.LyricCandidate
import com.synclyric.protocol.TrackMetadata
import kotlin.math.abs

/**
 * Scores lyric candidates against the target track using title (40%), artist (30%),
 * and duration proximity (30%).
 */
object TrackScorer {

    fun score(target: TrackMetadata, candidate: LyricCandidate): Double {
        val titleScore = textSimilarity(
            MetadataNormalizer.normalizeForKey(target.title),
            MetadataNormalizer.normalizeForKey(candidate.title)
        ) * 40.0

        val artistScore = artistSimilarity(
            MetadataNormalizer.cleanArtist(target.artist).lowercase(),
            MetadataNormalizer.cleanArtist(candidate.artist).lowercase()
        ) * 30.0

        val durationScore = durationSimilarity(target.durationMs, candidate.durationMs) * 30.0
        return titleScore + artistScore + durationScore
    }

    private fun artistSimilarity(expected: String, actual: String): Double {
        if (expected.isBlank() || actual.isBlank()) return 0.5
        if (expected == actual) return 1.0
        val expectedTokens = splitArtists(expected)
        val actualTokens = splitArtists(actual)
        if (expectedTokens.any { it in actualTokens } || actualTokens.any { it in expectedTokens }) {
            return 0.85
        }
        return textSimilarity(expected, actual)
    }

    private fun splitArtists(value: String): Set<String> =
        value.split("/", ",", "&", "、", ";", "feat.", "ft.")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    private fun durationSimilarity(expectedMs: Long, actualMs: Long): Double {
        if (expectedMs <= 0L || actualMs <= 0L) return 0.5
        val diff = abs(expectedMs - actualMs)
        return when {
            diff <= 3_000L -> 1.0
            diff >= 15_000L -> 0.0
            else -> 1.0 - ((diff - 3_000.0) / 12_000.0)
        }
    }

    internal fun textSimilarity(a: String, b: String): Double {
        if (a.isBlank() && b.isBlank()) return 1.0
        if (a.isBlank() || b.isBlank()) return 0.0
        if (a == b) return 1.0
        if (a.contains(b) || b.contains(a)) {
            val minLen = minOf(a.length, b.length).toDouble()
            val maxLen = maxOf(a.length, b.length).toDouble()
            return 0.7 + 0.25 * (minLen / maxLen)
        }
        val bigramsA = bigrams(a)
        val bigramsB = bigrams(b)
        if (bigramsA.isEmpty() || bigramsB.isEmpty()) return 0.0
        val intersection = bigramsA.intersect(bigramsB).size
        return (2.0 * intersection) / (bigramsA.size + bigramsB.size)
    }

    private fun bigrams(s: String): Set<String> {
        val compact = s.replace(" ", "")
        if (compact.length < 2) return setOf(compact)
        return (0 until compact.length - 1).map { compact.substring(it, it + 2) }.toSet()
    }
}
