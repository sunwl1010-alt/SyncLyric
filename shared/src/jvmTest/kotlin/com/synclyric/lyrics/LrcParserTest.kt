package com.synclyric.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LrcParserTest {

    @Test
    fun `parses absolute YRC timing and preserves translation and text ranges`() {
        val parsed = LrcParser.parse(
            "[1200,850](1200,300,0)早上 (1500,550,0)好\n[offset:200]",
            "[00:01.000]Good morning"
        )
        val line = parsed.lines.single()
        assertEquals(1000L, line.startMs)
        assertEquals("早上 好", line.original)
        assertEquals("Good morning", line.translated)
        assertEquals(listOf(LyricWord(1000, 300, 0, 3), LyricWord(1300, 550, 3, 4)), line.words)
        assertEquals(0.5f, line.words.first().progressAt(1150), 0.001f)
    }

    @Test
    fun `parses QRC without stripping literal parentheses`() {
        val line = LrcParser.parse("[800,500]Hey (softly)(820,180) there(1000,300)").lines.single()
        assertEquals("Hey (softly) there", line.original)
        assertEquals(listOf(LyricWord(820, 180, 0, 12), LyricWord(1000, 300, 12, 18)), line.words)
        assertEquals(0f, line.words.last().progressAt(999), 0.001f)
        assertEquals(1f, line.words.last().progressAt(1300), 0.001f)
    }

    @Test
    fun `invalid word timing preserves ordinary LRC fallback`() {
        val line = LrcParser.parse("[800,500]missing word cues\n[00:01.00]Still here").lines.single()
        assertEquals("Still here", line.original)
        assertEquals(emptyList<LyricWord>(), line.words)
    }

    @Test
    fun `reads plaintext QRC XML with literal and escaped characters`() {
        val lines = LrcParser.parse(
            """<QrcInfos><LyricInfo LyricContent="[800,500]A &amp; B(800,500)&#10;[1300,500]下一句(1300,500)"/></QrcInfos>"""
        ).lines
        assertEquals(listOf("A & B", "下一句"), lines.map { it.original })
        assertEquals(listOf(800L, 1300L), lines.map { it.words.single().startMs })
    }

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
