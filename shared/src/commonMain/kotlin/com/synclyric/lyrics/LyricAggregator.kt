package com.synclyric.lyrics

import com.synclyric.lyrics.providers.LyricCandidate
import com.synclyric.lyrics.providers.LyricFetchResult
import com.synclyric.lyrics.providers.LyricProvider
import com.synclyric.platform.currentEpochTimeMs
import com.synclyric.protocol.LyricFetchMode
import com.synclyric.protocol.LyricFetchRequest
import com.synclyric.protocol.LyricPayload
import com.synclyric.protocol.TrackMetadata
import com.synclyric.storage.CachedLyricEntry
import com.synclyric.storage.LyricCacheStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

fun interface LocalLrcReader {
    suspend fun findLocalLyrics(track: TrackMetadata): ParsedLyrics?
}

fun interface MobileLyricFetcher {
    suspend fun fetch(request: LyricFetchRequest): LyricPayload?
}

data class ScoredCandidate(
    val candidate: LyricCandidate,
    val score: Double
)

data class LyricResolutionResult(
    val lyrics: ParsedLyrics?,
    val offsetMs: Long = 0L,
    val sourceTier: String = "none",
    val isManualBinding: Boolean = false
)

/**
 * Resolves lyrics following the 4-tier restricted-network strategy:
 * L0 (SQLite cache + local .lrc directory) ->
 * L1 (Desktop direct NetEase/QQ with circuit breaker) ->
 * L2 (LRCLIB fallback) ->
 * L3 (Android Mobile-Assisted Fetch).
 */
class LyricAggregator(
    private val primaryProviders: List<LyricProvider>,
    private val fallbackProviders: List<LyricProvider>,
    private val cacheStore: LyricCacheStore,
    val circuitBreaker: CircuitBreaker = CircuitBreaker(),
    private val localLrcReader: LocalLrcReader? = null,
    private val mobileFetcher: MobileLyricFetcher? = null,
    private val epochTimeMs: () -> Long = ::currentEpochTimeMs
) {
    private val allProviders: Map<String, LyricProvider> =
        (primaryProviders + fallbackProviders).associateBy { it.id }

    suspend fun resolve(
        track: TrackMetadata,
        mode: LyricFetchMode = LyricFetchMode.AUTO_FALLBACK
    ): LyricResolutionResult {
        val key = track.trackKey()

        // L0: Local SQLite cache (respecting manual bindings and stored offsets)
        val cached = cacheStore.get(key)
        val existingOffset = cached?.offsetMs ?: 0L
        if (cached != null && cached.rawLrc.isNotBlank()) {
            val parsed = LrcParser.parse(cached.rawLrc, cached.translatedLrc, cached.provider)
            if (!parsed.isEmpty) {
                return LyricResolutionResult(
                    lyrics = parsed,
                    offsetMs = existingOffset,
                    sourceTier = "cache:${cached.provider}",
                    isManualBinding = cached.isManualBinding
                )
            }
        }

        // L0b: Optional local offline .lrc directory scan
        localLrcReader?.findLocalLyrics(track)?.let { local ->
            if (!local.isEmpty) {
                return LyricResolutionResult(
                    lyrics = local,
                    offsetMs = existingOffset,
                    sourceTier = "local_lrc"
                )
            }
        }

        // Optional ALWAYS_MOBILE bypasses desktop direct providers completely
        if (mode == LyricFetchMode.ALWAYS_MOBILE) {
            fetchViaMobile(track, key, existingOffset)?.let { return it }
            return LyricResolutionResult(null, existingOffset, "none")
        }

        // L1: Desktop direct domestic providers (NetEase / QQ Music)
        fetchFromProviders(primaryProviders, track, respectCircuitBreaker = true)?.let { res ->
            val parsed = LrcParser.parse(res.rawLrc, res.translatedLrc, res.providerId)
            if (!parsed.isEmpty) {
                saveToCache(key, track, res.providerId, res.rawLrc, res.translatedLrc, existingOffset, isManual = false)
                return LyricResolutionResult(
                    lyrics = parsed,
                    offsetMs = existingOffset,
                    sourceTier = "direct:${res.providerId}"
                )
            }
        }

        // L2: Open-source LRCLIB fallback
        fetchFromProviders(fallbackProviders, track, respectCircuitBreaker = true)?.let { res ->
            val parsed = LrcParser.parse(res.rawLrc, res.translatedLrc, res.providerId)
            if (!parsed.isEmpty) {
                saveToCache(key, track, res.providerId, res.rawLrc, res.translatedLrc, existingOffset, isManual = false)
                return LyricResolutionResult(
                    lyrics = parsed,
                    offsetMs = existingOffset,
                    sourceTier = "fallback:${res.providerId}"
                )
            }
        }

        // L3: Mobile-Assisted Fetch via Android companion (if AUTO_FALLBACK)
        if (mode == LyricFetchMode.AUTO_FALLBACK) {
            fetchViaMobile(track, key, existingOffset)?.let { return it }
        }

        return LyricResolutionResult(null, existingOffset, "none")
    }

    /**
     * Used by the Android companion app when fulfilling a desktop `lyric_req`:
     * skips desktop cache/local folders and directly queries primary + fallback providers.
     */
    suspend fun fetchForRemoteRequest(request: LyricFetchRequest): LyricPayload {
        val track = TrackMetadata(
            title = request.title,
            artist = request.artist,
            durationMs = request.durationMs
        )
        val cached = cacheStore.get(request.trackKey)
        if (cached != null && cached.rawLrc.isNotBlank()) {
            return LyricPayload(
                requestId = request.requestId,
                trackKey = request.trackKey,
                provider = cached.provider,
                lrcContent = cached.rawLrc,
                translatedLrcContent = cached.translatedLrc
            )
        }

        val fetched = fetchFromProviders(primaryProviders, track, respectCircuitBreaker = false)
            ?: fetchFromProviders(fallbackProviders, track, respectCircuitBreaker = false)

        if (fetched != null && fetched.rawLrc.isNotBlank()) {
            saveToCache(
                trackKey = request.trackKey,
                track = track,
                providerId = fetched.providerId,
                rawLrc = fetched.rawLrc,
                translatedLrc = fetched.translatedLrc,
                offsetMs = 0L,
                isManual = false
            )
            return LyricPayload(
                requestId = request.requestId,
                trackKey = request.trackKey,
                provider = fetched.providerId,
                lrcContent = fetched.rawLrc,
                translatedLrcContent = fetched.translatedLrc
            )
        }

        return LyricPayload(
            requestId = request.requestId,
            trackKey = request.trackKey,
            provider = "none",
            lrcContent = "",
            translatedLrcContent = null
        )
    }

    suspend fun searchManualCandidates(
        keyword: String,
        referenceTrack: TrackMetadata? = null
    ): List<ScoredCandidate> = coroutineScope {
        val cleanKey = keyword.trim()
        if (cleanKey.isBlank()) return@coroutineScope emptyList()
        val target = referenceTrack ?: TrackMetadata(title = cleanKey, artist = "")

        val tasks = allProviders.values.map { provider ->
            async {
                provider.search(cleanKey, "", limit = 5).getOrElse { emptyList() }
            }
        }
        tasks.awaitAll()
            .flatten()
            .map { cand -> ScoredCandidate(cand, TrackScorer.score(target, cand)) }
            .sortedByDescending { it.score }
    }

    suspend fun bindManualCandidate(
        track: TrackMetadata,
        candidate: LyricCandidate,
        currentOffsetMs: Long = 0L
    ): LyricResolutionResult? {
        val provider = allProviders[candidate.providerId] ?: return null
        val fetched = provider.fetchLyrics(candidate).getOrNull() ?: return null
        val parsed = LrcParser.parse(fetched.rawLrc, fetched.translatedLrc, fetched.providerId)
        if (parsed.isEmpty) return null

        val key = track.trackKey()
        saveToCache(
            trackKey = key,
            track = track,
            providerId = fetched.providerId,
            rawLrc = fetched.rawLrc,
            translatedLrc = fetched.translatedLrc,
            offsetMs = currentOffsetMs,
            isManual = true
        )
        return LyricResolutionResult(
            lyrics = parsed,
            offsetMs = currentOffsetMs,
            sourceTier = "manual:${fetched.providerId}",
            isManualBinding = true
        )
    }

    suspend fun updateOffset(trackKey: String, offsetMs: Long) {
        cacheStore.updateOffset(trackKey, offsetMs)
    }

    suspend fun updateOffset(track: TrackMetadata, offsetMs: Long) {
        val key = track.trackKey()
        val existing = cacheStore.get(key)
        if (existing != null) {
            cacheStore.updateOffset(key, offsetMs)
        } else {
            saveToCache(
                trackKey = key,
                track = track,
                providerId = "offset_only",
                rawLrc = "",
                translatedLrc = null,
                offsetMs = offsetMs,
                isManual = false
            )
        }
    }

    fun circuitSnapshot() = circuitBreaker.statusSnapshot(allProviders.keys.toList())

    private suspend fun fetchViaMobile(
        track: TrackMetadata,
        trackKey: String,
        existingOffset: Long
    ): LyricResolutionResult? {
        val fetcher = mobileFetcher ?: return null
        val req = LyricFetchRequest(
            requestId = "req-${epochTimeMs()}",
            trackKey = trackKey,
            title = MetadataNormalizer.cleanTitle(track.title),
            artist = MetadataNormalizer.cleanArtist(track.artist),
            durationMs = track.durationMs
        )
        val payload = runCatching { fetcher.fetch(req) }.getOrNull() ?: return null
        if (payload.lrcContent.isBlank()) return null

        val parsed = LrcParser.parse(payload.lrcContent, payload.translatedLrcContent, payload.provider)
        if (parsed.isEmpty) return null

        saveToCache(
            trackKey = trackKey,
            track = track,
            providerId = payload.provider,
            rawLrc = payload.lrcContent,
            translatedLrc = payload.translatedLrcContent,
            offsetMs = existingOffset,
            isManual = false
        )
        return LyricResolutionResult(
            lyrics = parsed,
            offsetMs = existingOffset,
            sourceTier = "mobile:${payload.provider}"
        )
    }

    private suspend fun fetchFromProviders(
        providers: List<LyricProvider>,
        track: TrackMetadata,
        respectCircuitBreaker: Boolean
    ): LyricFetchResult? = coroutineScope {
        val cleanTitle = MetadataNormalizer.cleanTitle(track.title)
        val cleanArtist = MetadataNormalizer.cleanArtist(track.artist)

        val candidatesByScore = providers
            .filter { !respectCircuitBreaker || circuitBreaker.canAttempt(it.id) }
            .map { provider ->
                async {
                    val result = provider.search(cleanTitle, cleanArtist, limit = 5)
                    result.onSuccess {
                        circuitBreaker.recordSuccess(provider.id)
                    }.onFailure { err ->
                        if (respectCircuitBreaker) {
                            circuitBreaker.recordFailure(provider.id, CircuitBreaker.classifyThrowable(err))
                        }
                    }
                    result.getOrElse { emptyList() }
                }
            }
            .awaitAll()
            .flatten()
            .map { candidate -> candidate to TrackScorer.score(track, candidate) }
            .filter { (_, score) -> score >= MIN_CANDIDATE_SCORE }
            .sortedByDescending { (_, score) -> score }

        for ((candidate, _) in candidatesByScore.take(4)) {
            val provider = allProviders[candidate.providerId] ?: continue
            if (respectCircuitBreaker && !circuitBreaker.canAttempt(provider.id)) continue
            val lyricRes = provider.fetchLyrics(candidate)
            lyricRes.onSuccess { fetched ->
                circuitBreaker.recordSuccess(provider.id)
                if (fetched != null && fetched.rawLrc.isNotBlank()) {
                    return@coroutineScope fetched
                }
            }.onFailure { err ->
                if (respectCircuitBreaker) {
                    circuitBreaker.recordFailure(provider.id, CircuitBreaker.classifyThrowable(err))
                }
            }
        }
        null
    }

    private suspend fun saveToCache(
        trackKey: String,
        track: TrackMetadata,
        providerId: String,
        rawLrc: String,
        translatedLrc: String?,
        offsetMs: Long,
        isManual: Boolean
    ) {
        cacheStore.save(
            CachedLyricEntry(
                trackKey = trackKey,
                provider = providerId,
                title = track.title,
                artist = track.artist,
                rawLrc = rawLrc,
                translatedLrc = translatedLrc,
                offsetMs = offsetMs,
                isManualBinding = isManual,
                updatedAtEpochMs = epochTimeMs()
            )
        )
    }

    companion object {
        const val MIN_CANDIDATE_SCORE = 30.0
    }
}
