package com.synclyric.lyrics

/** Reads the plaintext forms of YRC and QRC. Their word starts are absolute song times. */
internal object TimedLyricParser {
    private val lineTag = Regex("""^\[(\d{1,12}),\d{1,12}]""")
    private val yrcWordTag = Regex("""\((\d{1,12}),(\d{1,12}),[+-]?\d+\)""")
    private val qrcWordTag = Regex("""\((\d{1,12}),(\d{1,12})\)""")
    private val qrcXmlAttribute = Regex("\\bLyricContent\\s*=\\s*\"([^\"]*)\"")
    private val xmlEscape = Regex("""&(amp|quot|apos|lt|gt|#\d+|#x[0-9a-fA-F]+);""")

    fun parse(raw: String, offsetMs: Long): List<LyricLine> = unwrapQrcXml(raw).lineSequence()
        .mapNotNull { parseLine(it.trim().trimStart('\uFEFF'), offsetMs) }
        .sortedBy { it.startMs }
        .toList()

    private fun unwrapQrcXml(raw: String): String {
        if (!raw.trimStart('\uFEFF', ' ', '\r', '\n', '\t').startsWith('<')) return raw
        val content = qrcXmlAttribute.find(raw)?.groupValues?.get(1) ?: return raw
        return xmlEscape.replace(content) { match ->
            when (val code = match.groupValues[1]) {
                "amp" -> "&"
                "quot" -> "\""
                "apos" -> "'"
                "lt" -> "<"
                "gt" -> ">"
                else -> {
                    val point = (if (code.startsWith("#x")) code.drop(2).toIntOrNull(16) else code.drop(1).toIntOrNull())
                        ?: return@replace match.value
                    when (point) {
                        in 1..0xD7FF, in 0xE000..0xFFFF -> point.toChar().toString()
                        in 0x10000..0x10FFFF -> {
                            val suffix = point - 0x10000
                            "${(0xD800 + (suffix shr 10)).toChar()}${(0xDC00 + (suffix and 0x3FF)).toChar()}"
                        }
                        else -> match.value
                    }
                }
            }
        }
    }

    private fun parseLine(line: String, offsetMs: Long): LyricLine? {
        val header = lineTag.find(line) ?: return null
        val startMs = header.groupValues[1].toLong()
        val body = line.substring(header.range.last + 1)
        val yrcMatches = yrcWordTag.findAll(body).toList()
        val qrc = yrcMatches.isEmpty()
        val tags = if (qrc) qrcWordTag.findAll(body).toList() else yrcMatches
        if (tags.isEmpty()) return null

        val text = StringBuilder()
        val words = mutableListOf<LyricWord>()
        if (!qrc) text.append(body.substring(0, tags.first().range.first))
        var previousEnd = 0
        for ((index, tag) in tags.withIndex()) {
            val word = if (qrc) {
                body.substring(previousEnd, tag.range.first)
            } else {
                body.substring(tag.range.last + 1, tags.getOrNull(index + 1)?.range?.first ?: body.length)
            }
            previousEnd = tag.range.last + 1
            if (word.isEmpty()) continue
            val wordStart = tag.groupValues[1].toLong()
            val duration = tag.groupValues[2].toLong()
            val startIndex = text.length
            text.append(word)
            val displayStart = shifted(wordStart, offsetMs)
            val displayEnd = shifted(wordStart + duration, offsetMs)
            words.add(LyricWord(displayStart, displayEnd - displayStart, startIndex, text.length))
        }
        if (qrc) text.append(body.substring(previousEnd))
        if (text.isBlank() || words.isEmpty()) return null
        return LyricLine(startMs = shifted(startMs, offsetMs), original = text.toString(), words = words)
    }

    private fun shifted(ms: Long, offsetMs: Long): Long = when {
        offsetMs >= ms -> 0L
        offsetMs < ms - Long.MAX_VALUE -> Long.MAX_VALUE
        else -> ms - offsetMs
    }
}
