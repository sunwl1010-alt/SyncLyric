package com.synclyric.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BleProtocolTest {

    @Test
    fun `playback state binary codec preserves all statuses, seq wraparound, large position, and rate`() {
        val original = PlaybackState(
            status = PlayStatus.PLAYING,
            positionMs = 3_612_345L,
            playbackRate = 1.25f,
            capturedAtMonoMs = 999L
        )
        val encoded = BlePlaybackStateCodec.encode(original, seq = 65539)
        assertEquals(BlePlaybackStateCodec.FRAME_SIZE, encoded.size)

        val decoded = BlePlaybackStateCodec.decode(encoded, capturedAtMonoMs = 1_234L)
        assertNotNull(decoded)
        assertEquals(PlayStatus.PLAYING, decoded!!.state.status)
        assertEquals(3_612_345L, decoded.state.positionMs)
        assertEquals(1.25f, decoded.state.playbackRate, 0.0001f)
        assertEquals(1_234L, decoded.state.capturedAtMonoMs)
        assertEquals(3, decoded.seq)

        val paused = BlePlaybackStateCodec.decode(
            BlePlaybackStateCodec.encode(PlaybackState(PlayStatus.PAUSED, 0L, 0f), seq = 1),
            capturedAtMonoMs = 50L
        )
        assertEquals(PlayStatus.PAUSED, paused?.state?.status)

        val stopped = BlePlaybackStateCodec.decode(
            BlePlaybackStateCodec.encode(PlaybackState(PlayStatus.STOPPED, 100L, 1f), seq = 2),
            capturedAtMonoMs = 50L
        )
        assertEquals(PlayStatus.STOPPED, stopped?.state?.status)

        assertNull(BlePlaybackStateCodec.decode(ByteArray(15), 0L))
    }

    @Test
    fun `remote command codec maps all 7 commands cleanly and rejects unknown opcode`() {
        for (cmd in RemoteCommand.entries) {
            val code = BleRemoteCommandCodec.encode(cmd)
            assertEquals(cmd, BleRemoteCommandCodec.decode(code))
        }
        assertNull(BleRemoteCommandCodec.decode(0x7F))
    }

    @Test
    fun `chunk codec and reassembler handle out-of-order MTU 23 packets and stale transfer reset`() {
        val track = TrackMetadata(
            title = "晴天（Live at 台北小巨蛋特别加长版测试超长标题截断分包场景）",
            artist = "周杰伦 / Jay Chou",
            album = "叶惠美",
            durationMs = 269_000L,
            sourcePackage = "com.netease.cloudmusic"
        )
        val chunks = BleChunkCodec.encodeTrackChunks(track, transferId = 7, mtu = 23)
        assertTrue(chunks.size > 3)
        assertTrue(chunks.all { it.size <= 20 })

        val reassembler = BleChunkReassembler()
        // Start an incomplete transfer first (transferId = 6) that gets abandoned
        val staleChunks = BleChunkCodec.encodeTrackChunks(track.copy(title = "旧曲目"), transferId = 6, mtu = 23)
        assertNull(reassembler.accept(staleChunks.first()))

        // Deliver transfer 7 out of order (reverse)
        var completedBytes: ByteArray? = null
        for (pkt in chunks.reversed()) {
            val res = reassembler.accept(pkt)
            if (pkt === chunks.first()) {
                completedBytes = res
            } else {
                assertNull(res)
            }
        }
        assertNotNull(completedBytes)
        val decoded = BleChunkCodec.decodeTrack(completedBytes!!)
        assertEquals(track, decoded)
    }

    @Test
    fun `gzip lyric payload chunks shrink UTF-8 bilingual LRC and reassemble intact at MTU 23 and 247`() {
        val repeatedLrc = buildString {
            for (i in 0 until 25) {
                val sec = i * 4
                append("[%02d:%02d.00]故事的小黄花 从出生那年就飘着 童年的荡秋千\n".format(sec / 60, sec % 60))
            }
        }
        val payload = LyricPayload(
            requestId = "req-ble-42",
            trackKey = "晴天|周杰伦|269",
            provider = "netease",
            lrcContent = repeatedLrc,
            translatedLrcContent = "[00:00.00]The little yellow flower in the story"
        )

        val chunksMtu23 = BleChunkCodec.encodeLyricPayloadChunks(payload, transferId = 12, mtu = 23)
        val chunksMtu247 = BleChunkCodec.encodeLyricPayloadChunks(payload, transferId = 13, mtu = 247)
        assertTrue(chunksMtu23.size > chunksMtu247.size)
        val rawUtf8Size = repeatedLrc.encodeToByteArray().size
        val gzipWireSize = chunksMtu247.sumOf { it.size }
        assertTrue("Expected GZIP wire size ($gzipWireSize) < raw LRC size ($rawUtf8Size)", gzipWireSize < rawUtf8Size)

        val reassembler = BleChunkReassembler()
        var outBytes: ByteArray? = null
        for (pkt in chunksMtu23) {
            outBytes = reassembler.accept(pkt)
        }
        assertNotNull(outBytes)
        assertEquals(payload, BleChunkCodec.decodeLyricPayload(outBytes!!))
    }

    @Test
    fun `lyric request packets prefix OP_LYRIC_REQ and reassemble cleanly`() {
        val req = LyricFetchRequest(
            requestId = "req-mobile-99",
            trackKey = "于是|郑润泽|232",
            title = "于是",
            artist = "郑润泽",
            durationMs = 232_000L
        )
        val packets = BleChunkCodec.encodeLyricRequestPackets(req, transferId = 3, mtu = 23)
        assertTrue(packets.size > 1)
        assertTrue(packets.all { it[0] == BleRemoteCommandCodec.OP_LYRIC_REQ })

        val reassembler = BleChunkReassembler()
        var result: ByteArray? = null
        for (pkt in packets) {
            result = reassembler.accept(pkt.copyOfRange(1, pkt.size))
        }
        assertNotNull(result)
        assertEquals(req, BleChunkCodec.decodeLyricRequest(result!!))
    }

    @Test
    fun `ams protocol parser handles playing, paused empty elapsed, fast-forward, and invalid strings`() {
        val playing = AmsProtocolParser.parsePlaybackInfo("1,1.0,45.678")
        assertNotNull(playing)
        assertEquals(PlayStatus.PLAYING, playing!!.status)
        assertEquals(1.0f, playing.playbackRate, 0.001f)
        assertEquals(45_678L, playing.positionMs)

        val pausedEmptyElapsed = AmsProtocolParser.parsePlaybackInfo("0,0.0,")
        assertNotNull(pausedEmptyElapsed)
        assertEquals(PlayStatus.PAUSED, pausedEmptyElapsed!!.status)
        assertEquals(0.0f, pausedEmptyElapsed.playbackRate, 0.001f)
        assertEquals(0L, pausedEmptyElapsed.positionMs)

        val fastForward = AmsProtocolParser.parsePlaybackInfo("3,2.0,12.5")
        assertEquals(PlayStatus.PLAYING, fastForward?.status)
        assertEquals(2.0f, fastForward?.playbackRate ?: 0f, 0.001f)
        assertEquals(12_500L, fastForward?.positionMs)

        assertNull(AmsProtocolParser.parsePlaybackInfo(""))
        assertNull(AmsProtocolParser.parsePlaybackInfo("invalid,1.0,10"))
        assertEquals(269_500L, AmsProtocolParser.parseDurationMs("269.5"))
        assertEquals(0L, AmsProtocolParser.parseDurationMs("-5"))
        assertEquals(0L, AmsProtocolParser.parseDurationMs(""))
    }
}
