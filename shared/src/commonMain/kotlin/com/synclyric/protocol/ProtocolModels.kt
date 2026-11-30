package com.synclyric.protocol

import com.synclyric.lyrics.MetadataNormalizer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class PlayStatus {
    PLAYING,
    PAUSED,
    STOPPED
}

@Serializable
data class TrackMetadata(
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val sourcePackage: String = ""
) {
    /** Canonical cache key built from normalized title, artist, and rounded duration seconds. */
    fun trackKey(): String {
        val normTitle = MetadataNormalizer.normalizeForKey(title)
        val normArtist = MetadataNormalizer.normalizeForKey(artist)
        val durationSec = if (durationMs > 0L) durationMs / 1000L else 0L
        return "$normTitle|$normArtist|$durationSec"
    }
}

@Serializable
data class PlaybackState(
    val status: PlayStatus,
    val positionMs: Long,
    val playbackRate: Float = 1.0f,
    val capturedAtMonoMs: Long = 0L
)

@Serializable
enum class RemoteCommand {
    PLAY,
    PAUSE,
    TOGGLE_PLAY_PAUSE,
    NEXT,
    PREVIOUS,
    VOLUME_UP,
    VOLUME_DOWN
}

@Serializable
data class LyricFetchRequest(
    val requestId: String,
    val trackKey: String,
    val title: String,
    val artist: String,
    val durationMs: Long = 0L
)

@Serializable
data class LyricPayload(
    val requestId: String,
    val trackKey: String,
    val provider: String,
    val lrcContent: String = "",
    val translatedLrcContent: String? = null
)

@Serializable
enum class LyricFetchMode {
    AUTO_FALLBACK,
    ALWAYS_MOBILE,
    DESKTOP_ONLY
}

@Serializable
enum class LyricDisplayMode {
    BILINGUAL,
    ORIGINAL_ONLY,
    TRANSLATED_ONLY
}

@Serializable
sealed class WireMessage {
    @Serializable
    @SerialName("hello")
    data class Hello(
        val clientName: String,
        val token: String,
        val protocolVersion: Int = 1
    ) : WireMessage()

    @Serializable
    @SerialName("hello_ack")
    data class HelloAck(
        val accepted: Boolean,
        val serverName: String = "SyncLyric-PC",
        val reason: String? = null
    ) : WireMessage()

    @Serializable
    @SerialName("track")
    data class TrackFrame(
        val seq: Long,
        val title: String,
        val artist: String,
        val album: String = "",
        val durationMs: Long = 0L,
        val sourcePackage: String = ""
    ) : WireMessage() {
        fun toMetadata(): TrackMetadata = TrackMetadata(
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            sourcePackage = sourcePackage
        )
    }

    @Serializable
    @SerialName("state")
    data class StateFrame(
        val seq: Long,
        val status: PlayStatus,
        val positionMs: Long,
        val rate: Float = 1.0f
    ) : WireMessage() {
        fun toPlaybackState(capturedAtMonoMs: Long): PlaybackState = PlaybackState(
            status = status,
            positionMs = positionMs,
            playbackRate = rate,
            capturedAtMonoMs = capturedAtMonoMs
        )
    }

    @Serializable
    @SerialName("cmd")
    data class CommandFrame(
        val command: RemoteCommand
    ) : WireMessage()

    @Serializable
    @SerialName("lyric_req")
    data class LyricReqFrame(
        val requestId: String,
        val trackKey: String,
        val title: String,
        val artist: String,
        val durationMs: Long = 0L
    ) : WireMessage() {
        fun toRequest(): LyricFetchRequest = LyricFetchRequest(
            requestId = requestId,
            trackKey = trackKey,
            title = title,
            artist = artist,
            durationMs = durationMs
        )
    }

    @Serializable
    @SerialName("lyric_res")
    data class LyricResFrame(
        val requestId: String,
        val trackKey: String,
        val provider: String,
        val lrcContent: String = "",
        val translatedLrcContent: String? = null
    ) : WireMessage() {
        fun toPayload(): LyricPayload = LyricPayload(
            requestId = requestId,
            trackKey = trackKey,
            provider = provider,
            lrcContent = lrcContent,
            translatedLrcContent = translatedLrcContent
        )
    }

    @Serializable
    @SerialName("ping")
    data class PingFrame(val ts: Long = 0L) : WireMessage()

    @Serializable
    @SerialName("pong")
    data class PongFrame(val ts: Long = 0L) : WireMessage()
}

val WireJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    classDiscriminator = "type"
}
