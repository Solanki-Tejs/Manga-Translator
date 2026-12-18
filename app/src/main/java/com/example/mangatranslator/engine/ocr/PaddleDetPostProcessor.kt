package com.example.mangatranslator.engine.ocr

import com.example.mangatranslator.domain.model.OcrBoundingBox
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class DetectedTextBox(
    val boundingBox: OcrBoundingBox,
    val score: Float
)

/**
 * Pure-Kotlin DBNet preprocessing resize calculation and postprocessing for PP-OCRv4 detection.
 */
object PaddleDetPostProcessor {

    fun computeResizeDimensions(
        srcWidth: Int,
        srcHeight: Int,
        limitSideLen: Int = 960,
        maxSideLen: Int = 1920
    ): Pair<Int, Int> {
        require(srcWidth > 0 && srcHeight > 0) { "Image dimensions must be positive." }

        val minSide = min(srcWidth, srcHeight)
        val maxSide = max(srcWidth, srcHeight)
        var ratio = if (minSide < limitSideLen) {
            limitSideLen.toFloat() / minSide.toFloat()
        } else {
            1.0f
        }

        if (maxSide * ratio > maxSideLen) {
            ratio = maxSideLen.toFloat() / maxSide.toFloat()
        }

        val resizeW = ((srcWidth * ratio) / 32f).roundToInt().coerceAtLeast(1) * 32
        val resizeH = ((srcHeight * ratio) / 32f).roundToInt().coerceAtLeast(1) * 32
        return resizeW to resizeH
    }

    fun extractBoxes(
        probMap: FloatArray,
        mapWidth: Int,
        mapHeight: Int,
        srcWidth: Int,
        srcHeight: Int,
        thresh: Float = 0.25f,
        boxThresh: Float = 0.45f,
        unclipRatio: Float = 1.6f,
        useDilation: Boolean = false,
        maxCandidates: Int = 1000
    ): List<DetectedTextBox> {
        if (mapWidth <= 0 || mapHeight <= 0 || probMap.size < mapWidth * mapHeight) {
            return emptyList()
        }

        val totalPixels = mapWidth * mapHeight
        val mask = BooleanArray(totalPixels)
        for (y in 0 until mapHeight) {
            val rowOffset = y * mapWidth
            for (x in 0 until mapWidth) {
                val idx = rowOffset + x
                if (probMap[idx] > thresh) {
                    mask[idx] = true
                    if (useDilation) {
                        if (x + 1 < mapWidth) mask[idx + 1] = true
                        if (y + 1 < mapHeight) mask[idx + mapWidth] = true
                        if (x + 1 < mapWidth && y + 1 < mapHeight) mask[idx + mapWidth + 1] = true
                    }
                }
            }
        }

        val visited = BooleanArray(totalPixels)
        val queue = IntArray(totalPixels)
        val results = mutableListOf<DetectedTextBox>()

        val scaleX = srcWidth.toFloat() / mapWidth.toFloat()
        val scaleY = srcHeight.toFloat() / mapHeight.toFloat()

        // Use 4-connectivity so adjacent vertical manga columns do not fuse diagonally.
        val dirX = intArrayOf(-1, 1, 0, 0)
        val dirY = intArrayOf(0, 0, -1, 1)

        for (startIdx in 0 until totalPixels) {
            if (!mask[startIdx] || visited[startIdx]) continue
            if (results.size >= maxCandidates) break

            var head = 0
            var tail = 0
            queue[tail++] = startIdx
            visited[startIdx] = true

            var minX = mapWidth
            var maxX = 0
            var minY = mapHeight
            var maxY = 0
            var probSum = 0.0
            var probCount = 0

            while (head < tail) {
                val current = queue[head++]
                val cx = current % mapWidth
                val cy = current / mapWidth
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy

                probSum += probMap[current]
                probCount++

                for (d in 0 until 4) {
                    val nx = cx + dirX[d]
                    val ny = cy + dirY[d]
                    if (nx !in 0 until mapWidth || ny !in 0 until mapHeight) continue
                    val nextIdx = ny * mapWidth + nx
                    if (mask[nextIdx] && !visited[nextIdx]) {
                        visited[nextIdx] = true
                        queue[tail++] = nextIdx
                    }
                }
            }

            val compW = (maxX - minX + 1).toFloat()
            val compH = (maxY - minY + 1).toFloat()
            if (min(compW, compH) < 3f) continue

            // Score using the component's actual pixels rather than empty bounding-box corners.
            val score = if (probCount > 0) (probSum / probCount).toFloat() else 0f
            if (score < boxThresh) continue

            // DBNet polygon unclip approximation: distance = area * unclipRatio / perimeter
            val area = compW * compH
            val perimeter = 2f * (compW + compH)
            val expand = if (perimeter > 0f) (area * unclipRatio) / perimeter else 0f

            val unclippedMinX = (minX - expand).coerceIn(0f, mapWidth.toFloat())
            val unclippedMinY = (minY - expand).coerceIn(0f, mapHeight.toFloat())
            val unclippedMaxX = (maxX + 1 + expand).coerceIn(0f, mapWidth.toFloat())
            val unclippedMaxY = (maxY + 1 + expand).coerceIn(0f, mapHeight.toFloat())

            if (min(unclippedMaxX - unclippedMinX, unclippedMaxY - unclippedMinY) < 5f) {
                continue
            }

            val left = (unclippedMinX * scaleX).coerceIn(0f, srcWidth.toFloat())
            val top = (unclippedMinY * scaleY).coerceIn(0f, srcHeight.toFloat())
            val right = (unclippedMaxX * scaleX).coerceIn(0f, srcWidth.toFloat())
            val bottom = (unclippedMaxY * scaleY).coerceIn(0f, srcHeight.toFloat())

            if (right - left <= 3f || bottom - top <= 3f) continue

            results += DetectedTextBox(
                boundingBox = OcrBoundingBox(left = left, top = top, right = right, bottom = bottom),
                score = score.coerceIn(0f, 1f)
            )
        }

        return results
    }
}
