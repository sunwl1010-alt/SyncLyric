package com.synclyric.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import com.synclyric.lyrics.LyricLine

internal fun timedLyricText(
    text: String,
    line: LyricLine?,
    positionMs: Long,
    textColor: Color,
    accent: Color
): AnnotatedString = buildAnnotatedString {
    append(text)
    for (word in line?.words.orEmpty()) {
        val progress = word.progressAt(positionMs)
        if (progress > 0f) {
            addStyle(SpanStyle(color = lerp(textColor, accent, progress)), word.startIndex, word.endIndex)
        }
    }
}
