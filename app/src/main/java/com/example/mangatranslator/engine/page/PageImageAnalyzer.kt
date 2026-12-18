package com.example.mangatranslator.engine.page

import android.graphics.Bitmap
import androidx.core.graphics.scale
import com.example.mangatranslator.domain.model.OcrBoundingBox
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure primitive-array image representation produced once per page analysis.
 * Stores exact [scaleX] / [scaleY] factors to convert analysis-grid boxes back to original pixels.
 */
class PageAnalysisGrid(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val gridWidth: Int,
    val gridHeight: Int,
    val luminance: IntArray,
    val inkMask: BooleanArray,
    val lightMask: BooleanArray,
    val darkMask: BooleanArray
) {
    val scaleX: Float = sourceWidth.toFloat() / gridWidth.toFloat().coerceAtLeast(1f)
    val scaleY: Float = sourceHeight.toFloat() / gridHeight.toFloat().coerceAtLeast(1f)

    fun toSourceBoundingBox(
        minGx: Int,
        minGy: Int,
        maxGxInclusive: Int,
        maxGyInclusive: Int
    ): OcrBoundingBox {
        val left = (minGx * scaleX).coerceIn(0f, sourceWidth.toFloat())
        val top = (minGy * scaleY).coerceIn(0f, sourceHeight.toFloat())
        val right = ((maxGxInclusive + 1) * scaleX).coerceIn(left, sourceWidth.toFloat())
        val bottom = ((maxGyInclusive + 1) * scaleY).coerceIn(top, sourceHeight.toFloat())
        return OcrBoundingBox(left = left, top = top, right = right, bottom = bottom)
    }

    fun toGridRect(box: OcrBoundingBox): IntArray {
        val gx1 = (box.left / scaleX).roundToInt().coerceIn(0, max(0, gridWidth - 1))
        val gy1 = (box.top / scaleY).roundToInt().coerceIn(0, max(0, gridHeight - 1))
        val gx2 = ((box.right / scaleX).roundToInt() - 1).coerceIn(gx1, max(0, gridWidth - 1))
        val gy2 = ((box.bottom / scaleY).roundToInt() - 1).coerceIn(gy1, max(0, gridHeight - 1))
        return intArrayOf(gx1, gy1, gx2, gy2)
    }
}

/**
 * Downsamples a [Bitmap] once and builds pure-Kotlin luminance and adaptive ink/interior masks.
 *
 * Ownership rule: the caller retains ownership of [sourceBitmap]; any temporary downsampled
 * bitmap created internally is recycled before returning.
 */
object PageImageAnalyzer {

    const val DEFAULT_MAX_ANALYSIS_SIDE = 960

    fun analyzeBitmap(
        sourceBitmap: Bitmap,
        maxAnalysisSide: Int = DEFAULT_MAX_ANALYSIS_SIDE
    ): PageAnalysisGrid {
        require(sourceBitmap.width > 0 && sourceBitmap.height > 0) {
            "Source bitmap dimensions must be positive."
        }
        val srcW = sourceBitmap.width
        val srcH = sourceBitmap.height
        val maxDim = max(srcW, srcH)
        val scale = if (maxDim > maxAnalysisSide) {
            maxAnalysisSide.toFloat() / maxDim.toFloat()
        } else {
            1f
        }
        val gridW = (srcW * scale).roundToInt().coerceAtLeast(16)
        val gridH = (srcH * scale).roundToInt().coerceAtLeast(16)

        val workBitmap = if (gridW == srcW && gridH == srcH && sourceBitmap.config == Bitmap.Config.ARGB_8888) {
            sourceBitmap
        } else if (gridW == srcW && gridH == srcH) {
            sourceBitmap.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            sourceBitmap.scale(gridW, gridH)
        }

        val pixels = IntArray(gridW * gridH)
        try {
            workBitmap.getPixels(pixels, 0, gridW, 0, 0, gridW, gridH)
        } finally {
            if (workBitmap !== sourceBitmap && !workBitmap.isRecycled) {
                workBitmap.recycle()
            }
        }

        val luma = IntArray(pixels.size)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            luma[i] = (77 * r + 150 * g + 29 * b) ushr 8
        }

        return fromLuminance(
            sourceWidth = srcW,
            sourceHeight = srcH,
            gridWidth = gridW,
            gridHeight = gridH,
            luminance = luma
        )
    }

    /**
     * Pure-Kotlin entrypoint usable directly in JVM unit tests without Android [Bitmap].
     */
    fun fromLuminance(
        sourceWidth: Int,
        sourceHeight: Int,
        gridWidth: Int,
        gridHeight: Int,
        luminance: IntArray
    ): PageAnalysisGrid {
        require(gridWidth > 0 && gridHeight > 0) { "Grid dimensions must be positive." }
        require(luminance.size == gridWidth * gridHeight) { "Luminance size mismatch." }

        val integral = LongArray((gridWidth + 1) * (gridHeight + 1))
        val stride = gridWidth + 1
        for (y in 0 until gridHeight) {
            var rowSum = 0L
            val lumRow = y * gridWidth
            val intRow = (y + 1) * stride
            val prevIntRow = y * stride
            for (x in 0 until gridWidth) {
                rowSum += luminance[lumRow + x]
                integral[intRow + x + 1] = integral[prevIntRow + x + 1] + rowSum
            }
        }

        val total = gridWidth * gridHeight
        val inkMask = BooleanArray(total)
        val lightMask = BooleanArray(total)
        val darkMask = BooleanArray(total)

        val windowRadius = max(7, min(gridWidth, gridHeight) / 48)
        for (y in 0 until gridHeight) {
            val y0 = max(0, y - windowRadius)
            val y1 = min(gridHeight - 1, y + windowRadius)
            val rowOffset = y * gridWidth
            for (x in 0 until gridWidth) {
                val x0 = max(0, x - windowRadius)
                val x1 = min(gridWidth - 1, x + windowRadius)
                val area = (x1 - x0 + 1) * (y1 - y0 + 1)
                val sum = integral[(y1 + 1) * stride + (x1 + 1)] -
                    integral[y0 * stride + (x1 + 1)] -
                    integral[(y1 + 1) * stride + x0] +
                    integral[y0 * stride + x0]
                val localMean = (sum / area).toInt()
                val lum = luminance[rowOffset + x]

                val isInk = lum < 110 || (localMean - lum > 18 && lum < 195)
                val isLight = !isInk && (lum >= 205 || (lum >= 175 && lum >= localMean - 8))
                val isDark = lum <= 48

                val idx = rowOffset + x
                inkMask[idx] = isInk
                lightMask[idx] = isLight
                darkMask[idx] = isDark
            }
        }

        return PageAnalysisGrid(
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            gridWidth = gridWidth,
            gridHeight = gridHeight,
            luminance = luminance,
            inkMask = inkMask,
            lightMask = lightMask,
            darkMask = darkMask
        )
    }
}
