package com.example.mangatranslator.engine.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import com.example.mangatranslator.domain.model.OcrBoundingBox
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shared bitmap-to-tensor, conservative crop preparation, and memory utilities for ONNX OCR engines.
 */
internal object OcrBitmapUtils {

    private const val CONSERVATIVE_PAD_RATIO = 0.04f
    private const val CONSERVATIVE_PAD_MIN_PX = 2f
    private const val CONSERVATIVE_PAD_MAX_PX = 6f

    /**
     * Adds small bounded padding around a detected box solely for recognizer crop extraction,
     * preventing adjacent manga text columns from bleeding into tall crops while preserving
     * original DBNet coordinates on [OcrResult.boundingBox].
     */
    fun padCropBox(
        box: OcrBoundingBox,
        imageWidth: Int,
        imageHeight: Int
    ): OcrBoundingBox {
        val padX = (box.width * CONSERVATIVE_PAD_RATIO)
            .coerceIn(CONSERVATIVE_PAD_MIN_PX, CONSERVATIVE_PAD_MAX_PX)
        val padY = (box.height * CONSERVATIVE_PAD_RATIO)
            .coerceIn(CONSERVATIVE_PAD_MIN_PX, CONSERVATIVE_PAD_MAX_PX)
        val maxLeft = max(0f, (imageWidth - 2).toFloat())
        val maxTop = max(0f, (imageHeight - 2).toFloat())
        val left = (box.left - padX).coerceIn(0f, maxLeft)
        val top = (box.top - padY).coerceIn(0f, maxTop)
        val right = (box.right + padX).coerceIn(min(imageWidth.toFloat(), left + 2f), imageWidth.toFloat())
        val bottom = (box.bottom + padY).coerceIn(min(imageHeight.toFloat(), top + 2f), imageHeight.toFloat())
        return OcrBoundingBox(left, top, right, bottom)
    }

    /**
     * Extracts a tightly bounds-clamped crop bitmap from [source] for [box].
     */
    fun createCropBitmap(source: Bitmap, box: OcrBoundingBox): Bitmap {
        val x = box.left.roundToInt().coerceIn(0, max(0, source.width - 1))
        val y = box.top.roundToInt().coerceIn(0, max(0, source.height - 1))
        val w = box.width.roundToInt().coerceIn(1, source.width - x)
        val h = box.height.roundToInt().coerceIn(1, source.height - y)
        return Bitmap.createBitmap(source, x, y, w, h)
    }

    fun currentUsedHeapKb(): Long {
        val rt = Runtime.getRuntime()
        return (rt.totalMemory() - rt.freeMemory()) / 1024L
    }

    fun toNormalizedRgbOrBgrBuffer(
        source: Bitmap,
        targetWidth: Int,
        targetHeight: Int,
        paddedWidth: Int,
        bgrOrder: Boolean
    ): FloatBuffer {
        val scaled = createBitmap(targetWidth, targetHeight)
        val pixels = IntArray(targetWidth * targetHeight)
        try {
            val canvas = Canvas(scaled)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            val readableSource = if (source.config == Bitmap.Config.HARDWARE) {
                source.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                source
            }
            try {
                canvas.drawBitmap(readableSource, null, Rect(0, 0, targetWidth, targetHeight), paint)
            } finally {
                if (readableSource !== source) {
                    readableSource.recycle()
                }
            }
            scaled.getPixels(pixels, 0, targetWidth, 0, 0, targetWidth, targetHeight)
        } finally {
            scaled.recycle()
        }

        val planeSize = targetHeight * paddedWidth
        val buffer = FloatBuffer.allocate(3 * planeSize)
        val plane0Offset = 0
        val plane1Offset = planeSize
        val plane2Offset = planeSize * 2

        for (y in 0 until targetHeight) {
            val srcRow = y * targetWidth
            val dstRow = y * paddedWidth
            for (x in 0 until targetWidth) {
                val argb = pixels[srcRow + x]
                val r = ((argb ushr 16) and 0xFF) / 127.5f - 1.0f
                val g = ((argb ushr 8) and 0xFF) / 127.5f - 1.0f
                val b = (argb and 0xFF) / 127.5f - 1.0f
                val dstIdx = dstRow + x
                if (bgrOrder) {
                    buffer.put(plane0Offset + dstIdx, b)
                    buffer.put(plane1Offset + dstIdx, g)
                    buffer.put(plane2Offset + dstIdx, r)
                } else {
                    buffer.put(plane0Offset + dstIdx, r)
                    buffer.put(plane1Offset + dstIdx, g)
                    buffer.put(plane2Offset + dstIdx, b)
                }
            }
        }
        buffer.rewind()
        return buffer
    }
}
