package com.synclyric.desktop.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.awt.Color
import java.awt.image.BufferedImage

object QrCodeGenerator {
    fun generate(content: String, sizePx: Int = 220): ImageBitmap? = runCatching {
        val hints = mapOf(EncodeHintType.MARGIN to 1)
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val image = BufferedImage(sizePx, sizePx, BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until sizePx) {
            for (y in 0 until sizePx) {
                val color = if (matrix[x, y]) Color.BLACK.rgb else Color.WHITE.rgb
                image.setRGB(x, y, color)
            }
        }
        image.toComposeImageBitmap()
    }.getOrNull()
}
