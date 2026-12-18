package com.example.mangatranslator.engine.ocr

import android.graphics.Bitmap
import java.nio.FloatBuffer

/**
 * Converts an input [Bitmap] directly into the normalized [1, 3, 224, 224] RGB NCHW tensor
 * required by the ViT encoder of Manga OCR without copying the full-resolution source bitmap.
 */
object MangaOcrPreprocessor {
    const val INPUT_SIZE = 224
    const val CHANNELS = 3

    fun toNormalizedFloatBuffer(source: Bitmap): FloatBuffer {
        return OcrBitmapUtils.toNormalizedRgbOrBgrBuffer(
            source = source,
            targetWidth = INPUT_SIZE,
            targetHeight = INPUT_SIZE,
            paddedWidth = INPUT_SIZE,
            bgrOrder = false
        )
    }
}
