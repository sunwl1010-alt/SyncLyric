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
 * Scans a user-specified directory for offline .lrc files matching common naming patterns:
 * "{artist} - {title}.lrc", "{title} - {artist}.lrc", or "{title}.lrc".
 */
class LocalFolderLrcReader(
    private val dirProvider: () -> String
) : LocalLrcReader {

    override suspend fun findLocalLyrics(track: TrackMetadata): ParsedLyrics? = withContext(Dispatchers.IO) {
        val dirPath = dirProvider().trim()
        if (dirPath.isBlank()) return@withContext null
        val dir = File(dirPath)
        if (!dir.exists() || !dir.isDirectory) return@withContext null

        val cleanTitle = MetadataNormalizer.cleanTitle(track.title)
        val cleanArtist = MetadataNormalizer.cleanArtist(track.artist)
        val candidates = buildList {
            if (cleanArtist.isNotBlank()) {
                add("$cleanArtist - $cleanTitle.lrc")
                add("$cleanTitle - $cleanArtist.lrc")
            }
            if (track.artist.isNotBlank()) {
                add("${track.artist} - ${track.title}.lrc")
                add("${track.title} - ${track.artist}.lrc")
            }
            add("$cleanTitle.lrc")
            add("${track.title}.lrc")
        }.distinct()

        for (name in candidates) {
            val direct = File(dir, sanitizeFileName(name))
            if (direct.exists() && direct.isFile) {
                val parsed = parseFile(direct)
                if (parsed != null) return@withContext parsed
            }
        }

        // Case-insensitive fallback scan in the top-level directory
        val targetNormTitle = MetadataNormalizer.normalizeForKey(track.title)
        val targetNormArtist = MetadataNormalizer.normalizeForKey(track.artist)
        val lrcFiles = dir.listFiles { f -> f.isFile && f.extension.equals("lrc", ignoreCase = true) }
            ?: return@withContext null

        val matched = lrcFiles.firstOrNull { file ->
            val base = MetadataNormalizer.normalizeForKey(file.nameWithoutExtension)
            base == targetNormTitle ||
                (targetNormArtist.isNotBlank() && base.contains(targetNormTitle) && base.contains(targetNormArtist))
        } ?: return@withContext null

        parseFile(matched)
    }

    private fun parseFile(file: File): ParsedLyrics? = runCatching {
        val content = file.readText(Charsets.UTF_8)
        val parsed = LrcParser.parse(content, provider = "local_lrc")
        if (parsed.isEmpty) null else parsed
    }.getOrNull()

    private fun sanitizeFileName(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|]"""), "_")
}
