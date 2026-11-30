package com.synclyric.lyrics.providers

import com.synclyric.lyrics.CircuitBreaker
import com.synclyric.lyrics.InterceptPageException
import com.synclyric.platform.decodeBase64ToUtf8
import com.synclyric.platform.urlEncode
import com.synclyric.protocol.WireJson
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

class QQMusicLyricProvider(
    private val httpClient: HttpClient
) : LyricProvider {
    override val id: String = PROVIDER_ID
    override val displayName: String = "QQ音乐"

    override suspend fun search(
        queryTitle: String,
        queryArtist: String,
        limit: Int
    ): Result<List<LyricCandidate>> = runCatching {
        val keyword = listOf(queryTitle, queryArtist).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (keyword.isBlank()) return@runCatching emptyList()

        val url = "$SEARCH_URL?p=1&n=$limit&w=${urlEncode(keyword)}&format=json"
        val response = httpClient.get(url) {
            header(HttpHeaders.Referrer, REFERER)
            header(HttpHeaders.UserAgent, USER_AGENT)
        }

        val rawBody = response.bodyAsText()
        val contentType = response.headers[HttpHeaders.ContentType]
        val jsonBody = unwrapJsonpIfApplicable(contentType, rawBody)
            ?: throw InterceptPageException("QQMusic search returned non-JSON response (status=${response.status.value})")
        if (!response.status.isSuccess()) {
            throw IllegalStateException("QQMusic search HTTP ${response.status.value}")
        }

        val root = WireJson.parseToJsonElement(jsonBody).jsonObject
        val list = root["data"]?.jsonObject?.get("song")?.jsonObject?.get("list")?.jsonArray
            ?: return@runCatching emptyList()

        list.mapNotNull { elem ->
            val obj = elem.jsonObject
            val mid = obj["songmid"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@mapNotNull null
            val name = obj["songname"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val singers = obj["singer"]?.jsonArray?.mapNotNull {
                it.jsonObject["name"]?.jsonPrimitive?.contentOrNull?.trim()
            }?.joinToString(" / ").orEmpty()
            val album = obj["albumname"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val intervalSec = obj["interval"]?.jsonPrimitive?.longOrNull ?: 0L
            LyricCandidate(
                providerId = PROVIDER_ID,
                songId = mid,
                title = name,
                artist = singers,
                album = album,
                durationMs = intervalSec * 1_000L
            )
        }
    }

    override suspend fun fetchLyrics(candidate: LyricCandidate): Result<LyricFetchResult?> = runCatching {
        val url = "$LYRIC_URL?songmid=${urlEncode(candidate.songId)}&format=json&nobase64=1"
        val response = httpClient.get(url) {
            header(HttpHeaders.Referrer, REFERER)
            header(HttpHeaders.UserAgent, USER_AGENT)
        }

        val rawBody = response.bodyAsText()
        val contentType = response.headers[HttpHeaders.ContentType]
        val jsonBody = unwrapJsonpIfApplicable(contentType, rawBody)
            ?: throw InterceptPageException("QQMusic lyric returned non-JSON response (status=${response.status.value})")
        if (!response.status.isSuccess()) {
            throw IllegalStateException("QQMusic lyric HTTP ${response.status.value}")
        }

        val root = WireJson.parseToJsonElement(jsonBody).jsonObject
        val rawLyricField = root["lyric"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val decodedLrc = decodeLyricField(rawLyricField)
        if (decodedLrc.isBlank()) return@runCatching null

        val rawTransField = root["trans"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val decodedTrans = decodeLyricField(rawTransField).takeIf { it.isNotBlank() }

        LyricFetchResult(
            rawLrc = decodedLrc,
            translatedLrc = decodedTrans,
            providerId = PROVIDER_ID,
            candidate = candidate
        )
    }

    private fun unwrapJsonpIfApplicable(contentType: String?, rawBody: String): String? {
        if (CircuitBreaker.isLikelyJsonResponse(contentType, rawBody)) return rawBody
        val trimmed = rawBody.trim()
        val ct = contentType?.lowercase().orEmpty()
        if (trimmed.startsWith("<") || ct.contains("text/html")) return null
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start >= 0 && end > start && trimmed.substring(0, start).contains('(')) {
            return trimmed.substring(start, end + 1)
        }
        return null
    }

    private fun decodeLyricField(raw: String): String {
        if (raw.isBlank()) return ""
        val text = if (!raw.contains("[")) {
            decodeBase64ToUtf8(raw) ?: raw
        } else {
            raw
        }
        return text
            .replace("&apos;", "'")
            .replace("&quot;", "\"")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .trim()
    }

    companion object {
        const val PROVIDER_ID = "qqmusic"
        private const val SEARCH_URL = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp"
        private const val LYRIC_URL = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg"
        private const val REFERER = "https://y.qq.com/"
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
