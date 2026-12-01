package com.synclyric.lyrics

import com.synclyric.lyrics.providers.LyricCandidate
import com.synclyric.lyrics.providers.LyricFetchResult
import com.synclyric.lyrics.providers.LyricProvider
import com.synclyric.protocol.LyricFetchMode
import com.synclyric.protocol.LyricPayload
import com.synclyric.protocol.TrackMetadata
import com.synclyric.storage.InMemoryLyricCacheStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CircuitBreakerAndScorerTest {

    @Test
    fun `rejects corporate HTTP 200 HTML block page and trips 10-minute circuit breaker`() {
        assertFalse(CircuitBreaker.isLikelyJsonResponse("text/html; charset=utf-8", "<html>Blocked</html>"))
        assertFalse(CircuitBreaker.isLikelyJsonResponse("application/json", "  <!DOCTYPE html><html>..."))
        assertTrue(CircuitBreaker.isLikelyJsonResponse("application/json", """{"result":{"songs":[]}}"""))

        var now = 1_000L
        val cb = CircuitBreaker(monoTimeMs = { now }, cooldownMs = 600_000L)
        assertTrue(cb.canAttempt("netease"))

        cb.recordFailure("netease", ProviderFailureReason.BLOCK_PAGE)
        assertFalse(cb.canAttempt("netease"))

        now += 599_000L
        assertFalse(cb.canAttempt("netease"))

        now += 1_500L
        assertTrue(cb.canAttempt("netease"))
    }

    @Test
    fun `metadata normalizer and scorer prefer matching duration and artist`() {
        val target = TrackMetadata("晴天 (Live)", "周杰伦", durationMs = 269_000L)
        val good = LyricCandidate("netease", "1", "晴天", "周杰伦", durationMs = 269_500L)
        val wrongDuration = LyricCandidate("qqmusic", "2", "晴天", "周杰伦", durationMs = 180_000L)
        val wrongArtist = LyricCandidate("netease", "3", "晴天", "翻唱歌手", durationMs = 269_000L)

        assertTrue(TrackScorer.score(target, good) > TrackScorer.score(target, wrongDuration))
        assertTrue(TrackScorer.score(target, good) > TrackScorer.score(target, wrongArtist))
        assertEquals("带我走", MetadataNormalizer.cleanTitle("带我走 (电视剧《不良笑花》片尾曲)"))
        assertEquals("无情画", MetadataNormalizer.cleanTitle("无情画 (网络剧《双世宠妃》第二季片头曲)"))
    }

    @Test
    fun `aggregator falls back to mobile fetch when desktop providers hit block page`() = runTest {
        val blockedProvider = object : LyricProvider {
            override val id = "netease"
            override val displayName = "网易云"
            override suspend fun search(queryTitle: String, queryArtist: String, limit: Int): Result<List<LyricCandidate>> =
                Result.failure(InterceptPageException("Blocked by corporate firewall"))
            override suspend fun fetchLyrics(candidate: LyricCandidate): Result<LyricFetchResult?> =
                Result.success(null)
        }
        val emptyFallback = object : LyricProvider {
            override val id = "lrclib"
            override val displayName = "LRCLIB"
            override suspend fun search(queryTitle: String, queryArtist: String, limit: Int): Result<List<LyricCandidate>> =
                Result.success(emptyList())
            override suspend fun fetchLyrics(candidate: LyricCandidate): Result<LyricFetchResult?> =
                Result.success(null)
        }

        val cache = InMemoryLyricCacheStore()
        var mobileCalls = 0
        val aggregator = LyricAggregator(
            primaryProviders = listOf(blockedProvider),
            fallbackProviders = listOf(emptyFallback),
            cacheStore = cache,
            mobileFetcher = MobileLyricFetcher { req ->
                mobileCalls++
                LyricPayload(
                    requestId = req.requestId,
                    trackKey = req.trackKey,
                    provider = "netease",
                    lrcContent = "[00:05.00]手机代查回传的歌词"
                )
            }
        )

        val track = TrackMetadata("晴天", "周杰伦", durationMs = 269_000L)
        val res1 = aggregator.resolve(track, LyricFetchMode.AUTO_FALLBACK)
        assertNotNull(res1.lyrics)
        assertEquals("mobile:netease", res1.sourceTier)
        assertEquals("手机代查回传的歌词", res1.lyrics?.lines?.first()?.original)
        assertFalse(aggregator.circuitBreaker.canAttempt("netease"))
        assertEquals(1, mobileCalls)

        // Second resolve hits cache without calling mobile again
        val res2 = aggregator.resolve(track, LyricFetchMode.AUTO_FALLBACK)
        assertEquals("cache:netease", res2.sourceTier)
        assertEquals(1, mobileCalls)
    }
}
