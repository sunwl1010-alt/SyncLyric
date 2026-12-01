package com.synclyric.lyrics.providers

import com.synclyric.lyrics.CircuitBreaker
import com.synclyric.lyrics.InterceptPageException
import com.synclyric.protocol.WireJson
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

class NeteaseLyricProvider(
    private val httpClient: HttpClient
) : LyricProvider {
    override val id: String = PROVIDER_ID
    override val displayName: String = "网易云音乐"

    override suspend fun search(
        queryTitle: String,
        queryArtist: String,
        limit: Int
    ): Result<List<LyricCandidate>> = runCatching {
        val keyword = listOf(queryTitle, queryArtist).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (keyword.isBlank()) return@runCatching emptyList()

        val response = httpClient.submitForm(
            url = SEARCH_URL,
            formParameters = parameters {
                append("s", keyword)
                append("type", "1")
                append("offset", "0")
                append("limit", limit.toString())
            }
        ) {
            header(HttpHeaders.Referrer, REFERER)
            header(HttpHeaders.UserAgent, USER_AGENT)
        }

        val body = response.bodyAsText()
        val contentType = response.headers[HttpHeaders.ContentType]
        if (!CircuitBreaker.isLikelyJsonResponse(contentType, body)) {
            throw InterceptPageException("NetEase search returned non-JSON response (status=${response.status.value})")
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("NetEase search HTTP ${response.status.value}")
        }

        val root = WireJson.parseToJsonElement(body).jsonObject
        val resultObj = root["result"] as? JsonObject
            ?: throw InterceptPageException("NetEase search returned unexpected result format")
        val songs = resultObj["songs"]?.jsonArray ?: return@runCatching emptyList()

        songs.mapNotNull { elem ->
            val obj = elem.jsonObject
            val id = obj["id"]?.jsonPrimitive?.longOrNull?.toString() ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val artistArr = (obj["artists"] ?: obj["ar"])?.jsonArray
            val artist = artistArr?.mapNotNull {
                it.jsonObject["name"]?.jsonPrimitive?.contentOrNull?.trim()
            }?.joinToString(" / ").orEmpty()
            val albumObj = (obj["album"] ?: obj["al"]) as? JsonObject
            val album = albumObj?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
            val durationMs = obj["duration"]?.jsonPrimitive?.longOrNull
                ?: obj["dt"]?.jsonPrimitive?.longOrNull
                ?: 0L
            LyricCandidate(
                providerId = idProvider(),
                songId = id,
                title = name,
                artist = artist,
                album = album,
                durationMs = durationMs
            )
        }
    }

    override suspend fun fetchLyrics(candidate: LyricCandidate): Result<LyricFetchResult?> = runCatching {
        val url = "$LYRIC_URL?id=${candidate.songId}&lv=1&tv=1"
        val response = httpClient.get(url) {
            header(HttpHeaders.Referrer, REFERER)
            header(HttpHeaders.UserAgent, USER_AGENT)
        }

        val body = response.bodyAsText()
        val contentType = response.headers[HttpHeaders.ContentType]
        if (!CircuitBreaker.isLikelyJsonResponse(contentType, body)) {
            throw InterceptPageException("NetEase lyric returned non-JSON response (status=${response.status.value})")
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("NetEase lyric HTTP ${response.status.value}")
        }

        val root = WireJson.parseToJsonElement(body).jsonObject
        val lrc = root["lrc"]?.jsonObject?.get("lyric")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (lrc.isBlank()) return@runCatching null
        val tlyric = root["tlyric"]?.jsonObject?.get("lyric")?.jsonPrimitive?.contentOrNull
            ?.trim()?.takeIf { it.isNotBlank() }

        LyricFetchResult(
            rawLrc = lrc,
            translatedLrc = tlyric,
            providerId = PROVIDER_ID,
            candidate = candidate
        )
    }

    private fun idProvider(): String = PROVIDER_ID

    companion object {
        const val PROVIDER_ID = "netease"
        private const val SEARCH_URL = "https://music.163.com/api/cloudsearch/pc"
        private const val LYRIC_URL = "https://music.163.com/api/song/lyric"
        private const val REFERER = "https://music.163.com/"
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
