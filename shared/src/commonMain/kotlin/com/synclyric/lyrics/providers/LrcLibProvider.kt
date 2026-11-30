package com.synclyric.lyrics.providers

import com.synclyric.lyrics.CircuitBreaker
import com.synclyric.lyrics.InterceptPageException
import com.synclyric.platform.urlEncode
import com.synclyric.protocol.WireJson
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

class LrcLibProvider(
    private val httpClient: HttpClient
) : LyricProvider {
    override val id: String = PROVIDER_ID
    override val displayName: String = "LRCLIB"

    override suspend fun search(
        queryTitle: String,
        queryArtist: String,
        limit: Int
    ): Result<List<LyricCandidate>> = runCatching {
        val keyword = listOf(queryTitle, queryArtist).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (keyword.isBlank()) return@runCatching emptyList()

        val url = "$SEARCH_URL?q=${urlEncode(keyword)}"
        val response = httpClient.get(url) {
            header(HttpHeaders.UserAgent, USER_AGENT)
        }

        val body = response.bodyAsText()
        val contentType = response.headers[HttpHeaders.ContentType]
        if (!CircuitBreaker.isLikelyJsonResponse(contentType, body)) {
            throw InterceptPageException("LRCLIB search returned non-JSON response (status=${response.status.value})")
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("LRCLIB search HTTP ${response.status.value}")
        }

        val array = WireJson.parseToJsonElement(body).jsonArray
        array.take(limit).mapNotNull { elem ->
            val obj = elem.jsonObject
            val id = obj["id"]?.jsonPrimitive?.longOrNull?.toString() ?: return@mapNotNull null
            val trackName = obj["trackName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val artistName = obj["artistName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val albumName = obj["albumName"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val durationSec = obj["duration"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val synced = obj["syncedLyrics"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (synced.isBlank()) return@mapNotNull null

            LyricCandidate(
                providerId = PROVIDER_ID,
                songId = id,
                title = trackName,
                artist = artistName,
                album = albumName,
                durationMs = (durationSec * 1_000.0).toLong(),
                extra = mapOf(EXTRA_SYNCED_LYRICS to synced)
            )
        }
    }

    override suspend fun fetchLyrics(candidate: LyricCandidate): Result<LyricFetchResult?> = runCatching {
        val embedded = candidate.extra[EXTRA_SYNCED_LYRICS]
        if (!embedded.isNullOrBlank()) {
            return@runCatching LyricFetchResult(
                rawLrc = embedded,
                translatedLrc = null,
                providerId = PROVIDER_ID,
                candidate = candidate
            )
        }

        val url = "$GET_URL/${urlEncode(candidate.songId)}"
        val response = httpClient.get(url) {
            header(HttpHeaders.UserAgent, USER_AGENT)
        }
        val body = response.bodyAsText()
        val contentType = response.headers[HttpHeaders.ContentType]
        if (!CircuitBreaker.isLikelyJsonResponse(contentType, body)) {
            throw InterceptPageException("LRCLIB get returned non-JSON response (status=${response.status.value})")
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("LRCLIB get HTTP ${response.status.value}")
        }

        val obj = WireJson.parseToJsonElement(body).jsonObject
        val synced = obj["syncedLyrics"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (synced.isBlank()) return@runCatching null

        LyricFetchResult(
            rawLrc = synced,
            translatedLrc = null,
            providerId = PROVIDER_ID,
            candidate = candidate
        )
    }

    companion object {
        const val PROVIDER_ID = "lrclib"
        private const val EXTRA_SYNCED_LYRICS = "syncedLyrics"
        private const val SEARCH_URL = "https://lrclib.net/api/search"
        private const val GET_URL = "https://lrclib.net/api/get"
        private const val USER_AGENT = "SyncLyric/1.0 (https://github.com/sunwl1010-alt/SyncLyric)"
    }
}
