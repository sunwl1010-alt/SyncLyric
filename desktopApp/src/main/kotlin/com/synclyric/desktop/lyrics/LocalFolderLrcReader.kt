package com.synclyric.desktop.lyrics

import com.synclyric.lyrics.LocalLrcReader
import com.synclyric.lyrics.LrcParser
import com.synclyric.lyrics.MetadataNormalizer
import com.synclyric.lyrics.ParsedLyrics
import com.synclyric.protocol.TrackMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Finds offline lyrics by artist and title, preferring word timing over line timing.
 */
class LocalFolderLrcReader(
    private val dirProvider: () -> String
) : LocalLrcReader {
    private val lyricExtensions = listOf("yrc", "qrc", "lrc")

    override suspend fun findLocalLyrics(track: TrackMetadata): ParsedLyrics? = withContext(Dispatchers.IO) {
        val dirPath = dirProvider().trim()
        if (dirPath.isBlank()) return@withContext null
        val dir = File(dirPath)
        if (!dir.exists() || !dir.isDirectory) return@withContext null

        val cleanTitle = MetadataNormalizer.cleanTitle(track.title)
        val cleanArtist = MetadataNormalizer.cleanArtist(track.artist)
        val candidates = buildList {
            if (cleanArtist.isNotBlank()) {
                add("$cleanArtist - $cleanTitle")
                add("$cleanTitle - $cleanArtist")
            }
            if (track.artist.isNotBlank()) {
                add("${track.artist} - ${track.title}")
                add("${track.title} - ${track.artist}")
            }
            add(cleanTitle)
            add(track.title)
        }.distinct()

        for (extension in lyricExtensions) {
            for (name in candidates) {
                val direct = File(dir, "${sanitizeFileName(name)}.$extension")
                if (direct.isFile) {
                    parseFile(direct)?.let { return@withContext it }
                }
            }
        }

        // Case-insensitive fallback scan in the top-level directory
        val targetNormTitle = MetadataNormalizer.normalizeForKey(track.title)
        val targetNormArtist = MetadataNormalizer.normalizeForKey(track.artist)
        if (targetNormTitle.isBlank()) return@withContext null
        val lyricFiles = dir.listFiles { f -> f.isFile && f.extension.lowercase() in lyricExtensions }
            ?: return@withContext null

        lyricFiles.asSequence()
            .filter { file ->
                val base = MetadataNormalizer.normalizeForKey(file.nameWithoutExtension)
                base == targetNormTitle ||
                    (targetNormArtist.isNotBlank() && base.contains(targetNormTitle) && base.contains(targetNormArtist))
            }
            .sortedWith(compareBy({ lyricExtensions.indexOf(it.extension.lowercase()) }, { it.name }))
            .firstNotNullOfOrNull(::parseFile)
    }

    private fun parseFile(file: File): ParsedLyrics? = runCatching {
        val content = file.readText(Charsets.UTF_8)
        val parsed = LrcParser.parse(content, provider = "local_lrc")
        if (parsed.isEmpty) null else parsed
    }.getOrNull()

    private fun sanitizeFileName(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|]"""), "_")
}
