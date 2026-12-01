package com.synclyric.lyrics

/**
 * Cleans noisy tags from song titles and artist names before search and key hashing.
 */
object MetadataNormalizer {
    private val bracketNoiseRegex = Regex(
        """[\(\[【（]\s*(?:live|mv|official\s*(?:music\s*)?video|official\s*audio|lyric\s*video|explicit|remaster(?:ed)?(?:\s*\d{4})?|feat\.?[^\]\)）】]*|ft\.?[^\]\)）】]*|伴奏|纯音乐|高清|现场版?)\s*[\)\]】）]""",
        RegexOption.IGNORE_CASE
    )
    private val ostBracketRegex = Regex(
        """[\(\[【（][^\]\)）】]*(?:电视剧|网络剧|网剧|影视剧|电影|动画|动漫|综艺|主题曲|片头曲|片尾曲|插曲|推广曲|宣传曲|概念曲|OST)[^\]\)）】]*[\)\]】）]""",
        RegexOption.IGNORE_CASE
    )
    private val trailingFeatRegex = Regex(
        """\s+(?:feat\.?|ft\.?)\s+.+$""",
        RegexOption.IGNORE_CASE
    )
    private val trailingSourceRegex = Regex(
        """\s*[-–—]\s*(?:网易云音乐|QQ音乐|酷狗音乐|Apple Music|Spotify)$""",
        RegexOption.IGNORE_CASE
    )
    private val multiSpaceRegex = Regex("""\s+""")

    fun cleanTitle(raw: String): String {
        val stripped = raw
            .replace(trailingSourceRegex, "")
            .replace(bracketNoiseRegex, " ")
            .replace(ostBracketRegex, " ")
            .replace(trailingFeatRegex, "")
            .replace(multiSpaceRegex, " ")
            .trim()
        return stripped.ifEmpty { raw.trim() }
    }

    fun cleanArtist(raw: String): String {
        val cleaned = raw
            .replace(bracketNoiseRegex, " ")
            .replace(multiSpaceRegex, " ")
            .trim()
        return cleaned.ifEmpty { raw.trim() }
    }

    /** Produces a lowercase, whitespace-compact string for cache keys and exact comparisons. */
    fun normalizeForKey(raw: String): String {
        return cleanTitle(raw)
            .lowercase()
            .replace("　", " ")
            .replace(multiSpaceRegex, " ")
            .trim()
    }
}
