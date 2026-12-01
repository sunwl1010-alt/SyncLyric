package com.synclyric.protocol

import com.synclyric.platform.gzipCompress
import com.synclyric.platform.gzipDecompress
import kotlinx.serialization.encodeToString
import kotlin.math.roundToLong

object BleUuids {
    // Apple Media Service (iOS)
    const val AMS_SERVICE = "89D3502B-0F36-433A-8EF4-C502AD55F8DC"
    const val AMS_REMOTE_COMMAND = "9B3C81D8-57B1-4A8A-B8DF-0E56F7CA51C2"
    const val AMS_ENTITY_UPDATE = "2F7CABCE-808D-411F-9A0C-BB92BA96C102"
    const val AMS_ENTITY_ATTRIBUTE = "C6B2F38C-23AB-46D8-A6AB-A3A870BBD5D7"

    // SyncLyric Custom BLE GATT Service (Android Companion)
    const val SYNCLYRIC_SERVICE = "7A1B0001-594E-434C-5952-494353594E43"
    const val CHAR_TRACK_INFO = "7A1B0002-594E-434C-5952-494353594E43"
    const val CHAR_PLAYBACK_STATE = "7A1B0003-594E-434C-5952-494353594E43"
    const val CHAR_REMOTE_COMMAND = "7A1B0004-594E-434C-5952-494353594E43"
    const val CHAR_LYRIC_TRANSFER = "7A1B0005-594E-434C-5952-494353594E43"

    // Standard Bluetooth CCCD
    const val CCCD = "00002902-0000-1000-8000-00805F9B34FB"
}

object BleRemoteCommandCodec {
    const val OP_LYRIC_REQ: Byte = 0x10

    fun encode(command: RemoteCommand): Byte = when (command) {
        RemoteCommand.PLAY -> 0
        RemoteCommand.PAUSE -> 1
        RemoteCommand.TOGGLE_PLAY_PAUSE -> 2
        RemoteCommand.NEXT -> 3
        RemoteCommand.PREVIOUS -> 4
        RemoteCommand.VOLUME_UP -> 5
        RemoteCommand.VOLUME_DOWN -> 6
    }

    fun decode(opcode: Byte): RemoteCommand? = when (opcode.toInt() and 0xFF) {
        0 -> RemoteCommand.PLAY
        1 -> RemoteCommand.PAUSE
        2 -> RemoteCommand.TOGGLE_PLAY_PAUSE
        3 -> RemoteCommand.NEXT
        4 -> RemoteCommand.PREVIOUS
        5 -> RemoteCommand.VOLUME_UP
        6 -> RemoteCommand.VOLUME_DOWN
        else -> null
    }
}

data class DecodedBlePlaybackState(
    val state: PlaybackState,
    val seq: Int
)

/**
 * 16-byte compact binary representation for PlaybackState over BLE:
 * [0] status (0=STOPPED, 1=PLAYING, 2=PAUSED)
 * [1] reserved (0)
 * [2..3] seq (uint16 LE)
 * [4..11] positionMs (int64 LE)
 * [12..15] playbackRate IEEE-754 float32 bits (int32 LE)
 */
object BlePlaybackStateCodec {
    const val FRAME_SIZE = 16

    fun encode(state: PlaybackState, seq: Int): ByteArray {
        val out = ByteArray(FRAME_SIZE)
        out[0] = when (state.status) {
            PlayStatus.STOPPED -> 0
            PlayStatus.PLAYING -> 1
            PlayStatus.PAUSED -> 2
        }
        out[1] = 0
        writeUInt16LE(out, 2, seq and 0xFFFF)
        writeInt64LE(out, 4, state.positionMs)
        writeInt32LE(out, 12, state.playbackRate.toRawBits())
        return out
    }

    fun decode(bytes: ByteArray, capturedAtMonoMs: Long): DecodedBlePlaybackState? {
        if (bytes.size < FRAME_SIZE) return null
        val status = when (bytes[0].toInt() and 0xFF) {
            0 -> PlayStatus.STOPPED
            1 -> PlayStatus.PLAYING
            2 -> PlayStatus.PAUSED
            else -> return null
        }
        val seq = readUInt16LE(bytes, 2)
        val positionMs = readInt64LE(bytes, 4)
        val rate = Float.fromBits(readInt32LE(bytes, 12))
            .let { if (it.isFinite() && it >= 0f) it else 1.0f }

        return DecodedBlePlaybackState(
            state = PlaybackState(
                status = status,
                positionMs = positionMs.coerceAtLeast(0L),
                playbackRate = rate,
                capturedAtMonoMs = capturedAtMonoMs
            ),
            seq = seq
        )
    }
}

/**
 * Framed BLE packet chunker for MTU-constrained characteristics:
 * Header (6 bytes): [flags (u8), transferId (u8), chunkIndex (u16 LE), totalChunks (u16 LE)]
 */
object BleChunkCodec {
    const val HEADER_SIZE = 6
    const val FLAG_GZIP: Int = 0x01

    fun encode(
        rawPayload: ByteArray,
        transferId: Int,
        maxChunkSize: Int,
        compressGzip: Boolean
    ): List<ByteArray> {
        val payloadBytes = if (compressGzip) gzipCompress(rawPayload) else rawPayload
        val flags = if (compressGzip) FLAG_GZIP else 0
        val bodyCapacity = (maxChunkSize - HEADER_SIZE).coerceAtLeast(14)
        val totalChunks = if (payloadBytes.isEmpty()) {
            1
        } else {
            (payloadBytes.size + bodyCapacity - 1) / bodyCapacity
        }
        val tidByte = (transferId and 0xFF).toByte()
        val packets = ArrayList<ByteArray>(totalChunks)

        for (index in 0 until totalChunks) {
            val start = index * bodyCapacity
            val end = minOf(start + bodyCapacity, payloadBytes.size)
            val sliceLen = (end - start).coerceAtLeast(0)
            val packet = ByteArray(HEADER_SIZE + sliceLen)
            packet[0] = flags.toByte()
            packet[1] = tidByte
            writeUInt16LE(packet, 2, index)
            writeUInt16LE(packet, 4, totalChunks)
            if (sliceLen > 0) {
                payloadBytes.copyInto(packet, destinationOffset = HEADER_SIZE, startIndex = start, endIndex = end)
            }
            packets.add(packet)
        }
        return packets
    }

    fun encodeTrackChunks(track: TrackMetadata, transferId: Int, mtu: Int = 23): List<ByteArray> {
        val jsonBytes = WireJson.encodeToString(track).encodeToByteArray()
        return encode(
            rawPayload = jsonBytes,
            transferId = transferId,
            maxChunkSize = (mtu - 3).coerceAtLeast(20),
            compressGzip = false
        )
    }

    fun decodeTrack(utf8Bytes: ByteArray): TrackMetadata? = runCatching {
        WireJson.decodeFromString<TrackMetadata>(utf8Bytes.decodeToString())
    }.getOrNull()

    fun encodeLyricPayloadChunks(payload: LyricPayload, transferId: Int, mtu: Int = 23): List<ByteArray> {
        val jsonBytes = WireJson.encodeToString(payload).encodeToByteArray()
        return encode(
            rawPayload = jsonBytes,
            transferId = transferId,
            maxChunkSize = (mtu - 3).coerceAtLeast(20),
            compressGzip = true
        )
    }

    fun decodeLyricPayload(utf8Bytes: ByteArray): LyricPayload? = runCatching {
        WireJson.decodeFromString<LyricPayload>(utf8Bytes.decodeToString())
    }.getOrNull()

    fun encodeLyricRequestPackets(request: LyricFetchRequest, transferId: Int, mtu: Int = 23): List<ByteArray> {
        val jsonBytes = WireJson.encodeToString(request).encodeToByteArray()
        val rawChunks = encode(
            rawPayload = jsonBytes,
            transferId = transferId,
            maxChunkSize = (mtu - 4).coerceAtLeast(19),
            compressGzip = false
        )
        return rawChunks.map { chunk ->
            val out = ByteArray(1 + chunk.size)
            out[0] = BleRemoteCommandCodec.OP_LYRIC_REQ
            chunk.copyInto(out, destinationOffset = 1)
            out
        }
    }

    fun decodeLyricRequest(utf8Bytes: ByteArray): LyricFetchRequest? = runCatching {
        WireJson.decodeFromString<LyricFetchRequest>(utf8Bytes.decodeToString())
    }.getOrNull()
}

class BleChunkReassembler(
    private val maxDecompressedBytes: Int = 512 * 1024
) {
    private var activeTransferId: Int? = null
    private var expectedTotalChunks: Int = 0
    private var activeFlags: Int = 0
    private var chunks: Array<ByteArray?>? = null
    private var receivedCount: Int = 0

    @Synchronized
    fun reset() {
        activeTransferId = null
        expectedTotalChunks = 0
        activeFlags = 0
        chunks = null
        receivedCount = 0
    }

    @Synchronized
    fun accept(packet: ByteArray): ByteArray? {
        if (packet.size < BleChunkCodec.HEADER_SIZE) return null

        val flags = packet[0].toInt() and 0xFF
        val transferId = packet[1].toInt() and 0xFF
        val chunkIndex = readUInt16LE(packet, 2)
        val totalChunks = readUInt16LE(packet, 4)

        if (totalChunks !in 1..MAX_TOTAL_CHUNKS || chunkIndex >= totalChunks) {
            return null
        }

        if (activeTransferId != transferId || expectedTotalChunks != totalChunks || chunks == null) {
            activeTransferId = transferId
            expectedTotalChunks = totalChunks
            activeFlags = flags
            chunks = arrayOfNulls(totalChunks)
            receivedCount = 0
        }

        val currentChunks = chunks ?: return null
        val body = packet.copyOfRange(BleChunkCodec.HEADER_SIZE, packet.size)
        if (currentChunks[chunkIndex] == null) {
            receivedCount++
        }
        currentChunks[chunkIndex] = body

        if (receivedCount < expectedTotalChunks) {
            return null
        }

        val totalLen = currentChunks.sumOf { it?.size ?: 0 }
        val combined = ByteArray(totalLen)
        var offset = 0
        for (part in currentChunks) {
            if (part == null) return null
            part.copyInto(combined, destinationOffset = offset)
            offset += part.size
        }

        val isGzip = (activeFlags and BleChunkCodec.FLAG_GZIP) != 0
        reset()

        return if (isGzip) {
            gzipDecompress(combined, maxDecompressedBytes)
        } else {
            combined
        }
    }

    companion object {
        const val MAX_TOTAL_CHUNKS = 2048
    }
}

data class AmsPlaybackInfo(
    val status: PlayStatus,
    val playbackRate: Float,
    val positionMs: Long
)

object AmsProtocolParser {
    /**
     * Parses Apple Media Service PlaybackInfo string: "<PlaybackState>,<PlaybackRate>,<ElapsedTimeSec>".
     * State codes: 0=Paused, 1=Playing, 2=Rewinding, 3=FastForwarding.
     */
    fun parsePlaybackInfo(raw: String): AmsPlaybackInfo? {
        val parts = raw.trim().split(',')
        if (parts.isEmpty() || parts[0].isBlank()) return null

        val stateCode = parts[0].trim().toIntOrNull() ?: return null
        val status = when (stateCode) {
            0 -> PlayStatus.PAUSED
            1, 2, 3 -> PlayStatus.PLAYING
            else -> PlayStatus.STOPPED
        }
        val rate = parts.getOrNull(1)?.trim()?.toFloatOrNull()
            ?.takeIf { it.isFinite() && it >= 0f }
            ?: if (status == PlayStatus.PLAYING) 1.0f else 0.0f
        val elapsedSec = parts.getOrNull(2)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0.0 }
            ?: 0.0

        return AmsPlaybackInfo(
            status = status,
            playbackRate = rate,
            positionMs = (elapsedSec * 1000.0).roundToLong().coerceAtLeast(0L)
        )
    }

    fun parseDurationMs(raw: String): Long {
        val seconds = raw.trim().toDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0.0 }
            ?: return 0L
        return (seconds * 1000.0).roundToLong().coerceAtLeast(0L)
    }
}

private fun writeUInt16LE(dst: ByteArray, offset: Int, value: Int) {
    dst[offset] = (value and 0xFF).toByte()
    dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
}

private fun readUInt16LE(src: ByteArray, offset: Int): Int {
    return (src[offset].toInt() and 0xFF) or
        ((src[offset + 1].toInt() and 0xFF) shl 8)
}

private fun writeInt32LE(dst: ByteArray, offset: Int, value: Int) {
    for (i in 0 until 4) {
        dst[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }
}

private fun readInt32LE(src: ByteArray, offset: Int): Int {
    var acc = 0
    for (i in 0 until 4) {
        acc = acc or ((src[offset + i].toInt() and 0xFF) shl (8 * i))
    }
    return acc
}

private fun writeInt64LE(dst: ByteArray, offset: Int, value: Long) {
    for (i in 0 until 8) {
        dst[offset + i] = ((value ushr (8 * i)) and 0xFFL).toByte()
    }
}

private fun readInt64LE(src: ByteArray, offset: Int): Long {
    var acc = 0L
    for (i in 0 until 8) {
        acc = acc or ((src[offset + i].toLong() and 0xFFL) shl (8 * i))
    }
    return acc
}
