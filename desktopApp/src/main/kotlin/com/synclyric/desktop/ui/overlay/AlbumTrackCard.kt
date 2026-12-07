package com.synclyric.desktop.ui.overlay

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.synclyric.desktop.ui.DesktopIcons
import com.synclyric.protocol.TrackMetadata
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun AlbumTrackCard(
    track: TrackMetadata,
    lyricDirectory: String,
    primary: Color,
    secondary: Color,
    accent: Color,
    fontFamily: FontFamily
) {
    val cover by produceState<ImageBitmap?>(null, lyricDirectory, track.title, track.artist, track.album) {
        value = null
        value = withContext(Dispatchers.IO) { findLocalCover(lyricDirectory, track) }
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(62.dp).clip(RoundedCornerShape(10.dp)).background(accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            val art = cover
            if (art != null) {
                Image(art, contentDescription = "专辑封面", modifier = Modifier.size(62.dp), contentScale = ContentScale.Crop)
            } else {
                Icon(DesktopIcons.Play, contentDescription = null, tint = accent, modifier = Modifier.size(26.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(track.title, color = primary, fontFamily = fontFamily, fontWeight = FontWeight.SemiBold, fontSize = 20.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val detail = listOf(track.artist, track.album).filter(String::isNotBlank).distinct().joinToString(" · ")
            if (detail.isNotBlank()) {
                Text(detail, color = secondary, fontFamily = fontFamily, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun findLocalCover(directory: String, track: TrackMetadata): ImageBitmap? {
    if (directory.isBlank()) return null
    val invalidCharacters = Regex("""[\\/:*?"<>|]""")
    val names = buildList {
        if (track.artist.isNotBlank() && track.album.isNotBlank()) add("${track.artist} - ${track.album}")
        if (track.album.isNotBlank()) add(track.album)
        if (track.artist.isNotBlank()) add("${track.artist} - ${track.title}")
        add(track.title)
    }.filter(String::isNotBlank).map { it.replace(invalidCharacters, "_") }.distinct()
    val parent = File(directory)
    return names.asSequence()
        .flatMap { name -> sequenceOf("jpg", "jpeg", "png").map { File(parent, "$name.$it") } }
        .filter { it.isFile && it.length() in 1..4_194_304 }
        .firstNotNullOfOrNull(::readCover)
}

private fun readCover(file: File): ImageBitmap? = runCatching {
    ImageIO.createImageInputStream(file)?.use { input ->
        val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return@use null
        try {
            reader.setInput(input, true, true)
            val width = reader.getWidth(0)
            val height = reader.getHeight(0)
            if (width !in 1..8000 || height !in 1..8000) return@use null
            val scale = ((maxOf(width, height) + 255) / 256).coerceAtLeast(1)
            val parameters = reader.defaultReadParam
            parameters.setSourceSubsampling(scale, scale, 0, 0)
            reader.read(0, parameters).toComposeImageBitmap()
        } finally {
            reader.dispose()
        }
    }
}.getOrNull()
