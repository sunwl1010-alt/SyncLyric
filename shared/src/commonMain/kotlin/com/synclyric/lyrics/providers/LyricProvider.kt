package com.synclyric.lyrics.providers

data class LyricCandidate(
    val providerId: String,
    val songId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val extra: Map<String, String> = emptyMap()
)

data class LyricFetchResult(
    val rawLrc: String,
    val translatedLrc: String? = null,
    val providerId: String,
    val candidate: LyricCandidate
)

interface LyricProvider {
    val id: String
    val displayName: String

    suspend fun search(
        queryTitle: String,
        queryArtist: String,
        limit: Int = 6
    ): Result<List<LyricCandidate>>

    suspend fun fetchLyrics(candidate: LyricCandidate): Result<LyricFetchResult?>
}
