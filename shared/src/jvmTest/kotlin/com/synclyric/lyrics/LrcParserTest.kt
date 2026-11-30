package com.synclyric.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LrcParserTest {

    @Test
    fun `parses timestamps, multi-tag lines, and offset tag`() {
        val raw = """
            [ti:晴天]
            [offset:500]
            [00:02.00][00:10.500]故事的小黄花
            [00:05.50]从出生那年就飘着
        """.trimIndent()

        val parsed = LrcParser.parse(raw, provider = "test")
        assertEquals(3, parsed.lines.size)
        // 2000 - 500 = 1500ms; 5500 - 500 = 5000ms; 10500 - 500 = 10000ms
        assertEquals(1500L, parsed.lines[0].startMs)
        assertEquals("故事的小黄花", parsed.lines[0].original)
        assertEquals(5000L, parsed.lines[1].startMs)
        assertEquals("从出生那年就飘着", parsed.lines[1].original)
        assertEquals(10000L, parsed.lines[2].startMs)
        assertEquals("故事的小黄花", parsed.lines[2].original)
    }

    @Test
    fun `merges bilingual lines within 50ms tolerance`() {
        val orig = """
            [00:10.00]Hello world
            [00:15.00]Second line
            [00:20.00]Third line
        """.trimIndent()
        val trans = """
            [00:10.04]你好世界
            [00:15.20]偏差过大的翻译
            [00:20.00]Third line
        """.trimIndent()

        val parsed = LrcParser.parse(orig, trans, provider = "netease")
        assertEquals(3, parsed.lines.size)
        assertEquals("你好世界", parsed.lines[0].translated)
        // 200ms > 50ms tolerance -> not attached
        assertNull(parsed.lines[1].translated)
        // Identical translation text -> suppressed
        assertNull(parsed.lines[2].translated)
    }

    @Test
    fun `binary search finds active lyric index accurately`() {
        val lines = listOf(
            LyricLine(1_000L, "Line 1"),
            LyricLine(5_000L, "Line 2"),
            LyricLine(12_000L, "Line 3")
        )
        assertEquals(-1, LrcParser.findActiveLineIndex(lines, 500L))
        assertEquals(0, LrcParser.findActiveLineIndex(lines, 1_000L))
        assertEquals(0, LrcParser.findActiveLineIndex(lines, 4_999L))
        assertEquals(1, LrcParser.findActiveLineIndex(lines, 5_000L))
        assertEquals(2, LrcParser.findActiveLineIndex(lines, 99_000L))
    }
}
