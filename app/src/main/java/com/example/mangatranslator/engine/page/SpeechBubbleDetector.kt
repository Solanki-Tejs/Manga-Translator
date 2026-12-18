package com.example.mangatranslator.engine.page

import com.example.mangatranslator.domain.model.AssociationStatus
import com.example.mangatranslator.domain.model.BubbleGeometryMetrics
import com.example.mangatranslator.domain.model.BubbleType
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.SpeechBubbleCandidate
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin speech and narration bubble detector operating on [PageAnalysisGrid].
 *
 * Uses boundary-enclosure verification on hole-filled candidate regions so unenclosed white
 * panel backgrounds are rejected, adjacent bubbles separated by drawn borders remain distinct,
 * and dark bubbles containing bright text strokes are detected in a dedicated pass.
 *
 * Sets [SpeechBubbleCandidate.detectionConfidence] to null and exposes exact measurable metrics
 * in [SpeechBubbleCandidate.geometryMetrics].
 */
class SpeechBubbleDetector {

    suspend fun detect(grid: PageAnalysisGrid): List<SpeechBubbleCandidate> {
        val lightCandidates = detectLightEnclosedBubbles(grid)
        currentCoroutineContext().ensureActive()
        val darkCandidates = detectDarkBubbles(grid)
        val combined = deduplicateCandidates(lightCandidates + darkCandidates)
        return combined.mapIndexed { idx, candidate ->
            candidate.copy(bubbleId = "bbl_${idx + 1}")
        }
    }

    private suspend fun detectLightEnclosedBubbles(grid: PageAnalysisGrid): List<SpeechBubbleCandidate> {
        val w = grid.gridWidth
        val h = grid.gridHeight
        val totalPixels = w * h
        val pageArea = totalPixels.toFloat().coerceAtLeast(1f)
        val visited = BooleanArray(totalPixels)
        val queue = IntArray(totalPixels)
        val componentIndices = IntArray(totalPixels)
        val results = mutableListOf<SpeechBubbleCandidate>()

        val dirX = intArrayOf(-1, 1, 0, 0)
        val dirY = intArrayOf(0, 0, -1, 1)

        // Small 1px seal on ink prevents 1px anti-aliased pinholes in bubble borders from leaking.
        val sealedBarrier = BooleanArray(totalPixels)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (grid.inkMask[row + x] || grid.darkMask[row + x]) {
                    sealedBarrier[row + x] = true
                }
            }
        }

        val minComponentDim = max(14, min(w, h) / 28)
        val minAreaPx = max(160, (pageArea * MIN_BUBBLE_AREA_RATIO).toInt())

        for (start in 0 until totalPixels) {
            if (!grid.lightMask[start] || sealedBarrier[start] || visited[start]) continue
            currentCoroutineContext().ensureActive()

            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true

            var count = 0
            var minX = w
            var maxX = 0
            var minY = h
            var maxY = 0
            var touchesOuterMargin = false

            while (head < tail) {
                val cur = queue[head++]
                componentIndices[count++] = cur
                val cx = cur % w
                val cy = cur / w
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy
                if (cx <= 1 || cx >= w - 2 || cy <= 1 || cy >= h - 2) {
                    touchesOuterMargin = true
                }

                for (d in 0 until 4) {
                    val nx = cx + dirX[d]
                    val ny = cy + dirY[d]
                    if (nx !in 0 until w || ny !in 0 until h) continue
                    val next = ny * w + nx
                    if (!visited[next] && grid.lightMask[next] && !sealedBarrier[next]) {
                        visited[next] = true
                        queue[tail++] = next
                    }
                }
            }

            val boxW = maxX - minX + 1
            val boxH = maxY - minY + 1
            if (boxW < minComponentDim || boxH < minComponentDim) continue
            if (count < minAreaPx) continue

            val boxAreaRatio = (boxW * boxH).toFloat() / pageArea
            // Reject large panel backgrounds or unenclosed margin white spaces early.
            if (boxAreaRatio > MAX_LIGHT_BUBBLE_AREA_RATIO) continue
            if (boxW > w * MAX_SINGLE_AXIS_RATIO && boxH > h * MAX_SINGLE_AXIS_RATIO) continue

            val pad = 1
            val rx0 = max(0, minX - pad)
            val ry0 = max(0, minY - pad)
            val rx1 = min(w - 1, maxX + pad)
            val ry1 = min(h - 1, maxY + pad)
            val rw = rx1 - rx0 + 1
            val rh = ry1 - ry0 + 1

            val localMask = BooleanArray(rw * rh)
            for (i in 0 until count) {
                val gIdx = componentIndices[i]
                val lx = (gIdx % w) - rx0
                val ly = (gIdx / w) - ry0
                localMask[ly * rw + lx] = true
            }

            val outside = BooleanArray(rw * rh)
            val localQueue = IntArray(rw * rh)
            var lHead = 0
            var lTail = 0
            // Seed flood fill around padded bounding-box perimeter to find true exterior vs enclosed interior holes.
            for (lx in 0 until rw) {
                val topIdx = lx
                if (!localMask[topIdx] && !outside[topIdx]) {
                    outside[topIdx] = true
                    localQueue[lTail++] = topIdx
                }
                val botIdx = (rh - 1) * rw + lx
                if (!localMask[botIdx] && !outside[botIdx]) {
                    outside[botIdx] = true
                    localQueue[lTail++] = botIdx
                }
            }
            for (ly in 0 until rh) {
                val leftIdx = ly * rw
                if (!localMask[leftIdx] && !outside[leftIdx]) {
                    outside[leftIdx] = true
                    localQueue[lTail++] = leftIdx
                }
                val rightIdx = ly * rw + (rw - 1)
                if (!localMask[rightIdx] && !outside[rightIdx]) {
                    outside[rightIdx] = true
                    localQueue[lTail++] = rightIdx
                }
            }
            while (lHead < lTail) {
                val cur = localQueue[lHead++]
                val lx = cur % rw
                val ly = cur / rw
                for (d in 0 until 4) {
                    val nx = lx + dirX[d]
                    val ny = ly + dirY[d]
                    if (nx !in 0 until rw || ny !in 0 until rh) continue
                    val next = ny * rw + nx
                    if (!outside[next] && !localMask[next]) {
                        outside[next] = true
                        localQueue[lTail++] = next
                    }
                }
            }

            // Everything not reached from exterior is the hole-filled bubble interior.
            var filledArea = 0
            var outerBoundaryCount = 0
            var enclosedBoundaryCount = 0
            for (ly in 0 until rh) {
                for (lx in 0 until rw) {
                    val idx = ly * rw + lx
                    if (outside[idx]) continue
                    filledArea++
                    var isEdge = false
                    var backedByInk = false
                    for (d in 0 until 4) {
                        val nx = lx + dirX[d]
                        val ny = ly + dirY[d]
                        val isOut = nx !in 0 until rw || ny !in 0 until rh || outside[ny * rw + nx]
                        if (isOut) {
                            isEdge = true
                            // Look up to 2px outward for actual drawn ink/outline border.
                            for (step in 1..2) {
                                val gx = rx0 + lx + dirX[d] * step
                                val gy = ry0 + ly + dirY[d] * step
                                if (gx in 0 until w && gy in 0 until h) {
                                    val gIdx = gy * w + gx
                                    if (grid.inkMask[gIdx] || grid.darkMask[gIdx]) {
                                        backedByInk = true
                                        break
                                    }
                                }
                            }
                        }
                    }
                    if (isEdge) {
                        outerBoundaryCount++
                        if (backedByInk) enclosedBoundaryCount++
                    }
                }
            }

            if (outerBoundaryCount == 0 || filledArea < minAreaPx) continue
            val enclosureRatio = enclosedBoundaryCount.toFloat() / outerBoundaryCount.toFloat()
            val requiredEnclosure = if (touchesOuterMargin) 0.72f else MIN_ENCLOSURE_RATIO
            if (enclosureRatio < requiredEnclosure) continue

            val rectangularity = filledArea.toFloat() / (boxW * boxH).toFloat().coerceAtLeast(1f)
            // Compute solidity against interior pixel fill vs axis-aligned box & aspect ratio.
            val solidity = (filledArea.toFloat() / (boxW * boxH).toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
            val aspectRatio = boxW.toFloat() / boxH.toFloat().coerceAtLeast(1f)
            val areaRatio = filledArea.toFloat() / pageArea
            if (areaRatio > MAX_LIGHT_BUBBLE_AREA_RATIO) continue

            val isoperimetricRatio = (outerBoundaryCount.toFloat() * outerBoundaryCount.toFloat()) /
                (4f * PI.toFloat() * filledArea.toFloat().coerceAtLeast(1f))

            val bubbleType = classifyLightBubbleType(
                rectangularity = rectangularity,
                aspectRatio = aspectRatio,
                isoperimetricRatio = isoperimetricRatio
            )

            results += SpeechBubbleCandidate(
                bubbleId = "bbl_tmp",
                boundingBox = grid.toSourceBoundingBox(minX, minY, maxX, maxY),
                bubbleType = bubbleType,
                detectionConfidence = null,
                geometryMetrics = BubbleGeometryMetrics(
                    enclosureRatio = enclosureRatio,
                    solidity = solidity,
                    rectangularity = rectangularity,
                    aspectRatio = aspectRatio,
                    areaRatio = areaRatio
                ),
                associatedRegionIds = emptyList(),
                associationStatus = AssociationStatus.UNASSIGNED
            )
        }

        return results
    }

    private suspend fun detectDarkBubbles(grid: PageAnalysisGrid): List<SpeechBubbleCandidate> {
        val w = grid.gridWidth
        val h = grid.gridHeight
        val totalPixels = w * h
        val pageArea = totalPixels.toFloat().coerceAtLeast(1f)
        val visited = BooleanArray(totalPixels)
        val queue = IntArray(totalPixels)
        val componentIndices = IntArray(totalPixels)
        val results = mutableListOf<SpeechBubbleCandidate>()

        val dirX = intArrayOf(-1, 1, 0, 0)
        val dirY = intArrayOf(0, 0, -1, 1)
        val minComponentDim = max(18, min(w, h) / 24)
        val minAreaPx = max(240, (pageArea * MIN_DARK_BUBBLE_AREA_RATIO).toInt())

        for (start in 0 until totalPixels) {
            if (!grid.darkMask[start] || visited[start]) continue
            currentCoroutineContext().ensureActive()

            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true

            var count = 0
            var minX = w
            var maxX = 0
            var minY = h
            var maxY = 0

            while (head < tail) {
                val cur = queue[head++]
                componentIndices[count++] = cur
                val cx = cur % w
                val cy = cur / w
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy

                for (d in 0 until 4) {
                    val nx = cx + dirX[d]
                    val ny = cy + dirY[d]
                    if (nx !in 0 until w || ny !in 0 until h) continue
                    val next = ny * w + nx
                    if (!visited[next] && grid.darkMask[next]) {
                        visited[next] = true
                        queue[tail++] = next
                    }
                }
            }

            val boxW = maxX - minX + 1
            val boxH = maxY - minY + 1
            if (boxW < minComponentDim || boxH < minComponentDim) continue
            if (count < minAreaPx) continue

            val boxAreaRatio = (boxW * boxH).toFloat() / pageArea
            if (boxAreaRatio > MAX_DARK_BUBBLE_AREA_RATIO) continue

            val pad = 1
            val rx0 = max(0, minX - pad)
            val ry0 = max(0, minY - pad)
            val rx1 = min(w - 1, maxX + pad)
            val ry1 = min(h - 1, maxY + pad)
            val rw = rx1 - rx0 + 1
            val rh = ry1 - ry0 + 1

            val localMask = BooleanArray(rw * rh)
            for (i in 0 until count) {
                val gIdx = componentIndices[i]
                localMask[((gIdx / w) - ry0) * rw + ((gIdx % w) - rx0)] = true
            }

            val outside = BooleanArray(rw * rh)
            val localQueue = IntArray(rw * rh)
            var lHead = 0
            var lTail = 0
            for (lx in 0 until rw) {
                if (!localMask[lx] && !outside[lx]) {
                    outside[lx] = true
                    localQueue[lTail++] = lx
                }
                val b = (rh - 1) * rw + lx
                if (!localMask[b] && !outside[b]) {
                    outside[b] = true
                    localQueue[lTail++] = b
                }
            }
            for (ly in 0 until rh) {
                val l = ly * rw
                if (!localMask[l] && !outside[l]) {
                    outside[l] = true
                    localQueue[lTail++] = l
                }
                val r = ly * rw + (rw - 1)
                if (!localMask[r] && !outside[r]) {
                    outside[r] = true
                    localQueue[lTail++] = r
                }
            }
            while (lHead < lTail) {
                val cur = localQueue[lHead++]
                val lx = cur % rw
                val ly = cur / rw
                for (d in 0 until 4) {
                    val nx = lx + dirX[d]
                    val ny = ly + dirY[d]
                    if (nx !in 0 until rw || ny !in 0 until rh) continue
                    val next = ny * rw + nx
                    if (!outside[next] && !localMask[next]) {
                        outside[next] = true
                        localQueue[lTail++] = next
                    }
                }
            }

            var filledArea = 0
            var brightTextHolePixels = 0
            var outerBoundaryCount = 0
            var highContrastBoundaryCount = 0

            for (ly in 0 until rh) {
                for (lx in 0 until rw) {
                    val idx = ly * rw + lx
                    if (outside[idx]) continue
                    filledArea++
                    val gx = rx0 + lx
                    val gy = ry0 + ly
                    val gIdx = gy * w + gx
                    if (!localMask[idx] && grid.luminance[gIdx] >= 150) {
                        brightTextHolePixels++
                    }

                    var isEdge = false
                    var contrastEdge = false
                    for (d in 0 until 4) {
                        val nx = lx + dirX[d]
                        val ny = ly + dirY[d]
                        if (nx !in 0 until rw || ny !in 0 until rh || outside[ny * rw + nx]) {
                            isEdge = true
                            val ox = rx0 + nx
                            val oy = ry0 + ny
                            if (ox in 0 until w && oy in 0 until h && grid.luminance[oy * w + ox] >= 110) {
                                contrastEdge = true
                            }
                        }
                    }
                    if (isEdge) {
                        outerBoundaryCount++
                        if (contrastEdge) highContrastBoundaryCount++
                    }
                }
            }

            if (filledArea <= 0 || outerBoundaryCount == 0) continue
            val darkFillRatio = count.toFloat() / filledArea.toFloat()
            val holeRatio = brightTextHolePixels.toFloat() / filledArea.toFloat()
            val enclosureRatio = highContrastBoundaryCount.toFloat() / outerBoundaryCount.toFloat()
            val rectangularity = filledArea.toFloat() / (boxW * boxH).toFloat().coerceAtLeast(1f)
            // Require a genuinely dark-filled interior (excluding thin dark outline rings around light bubbles)
            // with bright text strokes inside and solid overall geometry.
            if (darkFillRatio < 0.52f || holeRatio !in 0.004f..0.48f || rectangularity < 0.45f || enclosureRatio < 0.55f) {
                continue
            }

            results += SpeechBubbleCandidate(
                bubbleId = "bbl_tmp",
                boundingBox = grid.toSourceBoundingBox(minX, minY, maxX, maxY),
                bubbleType = BubbleType.DARK_BUBBLE,
                detectionConfidence = null,
                geometryMetrics = BubbleGeometryMetrics(
                    enclosureRatio = enclosureRatio,
                    solidity = rectangularity,
                    rectangularity = rectangularity,
                    aspectRatio = boxW.toFloat() / boxH.toFloat().coerceAtLeast(1f),
                    areaRatio = filledArea.toFloat() / pageArea
                ),
                associatedRegionIds = emptyList(),
                associationStatus = AssociationStatus.UNASSIGNED
            )
        }

        return results
    }

    private fun classifyLightBubbleType(
        rectangularity: Float,
        aspectRatio: Float,
        isoperimetricRatio: Float
    ): BubbleType {
        return when {
            rectangularity >= 0.85f -> BubbleType.RECTANGULAR_NARRATION
            isoperimetricRatio >= 2.15f -> BubbleType.IRREGULAR
            rectangularity in 0.58f..0.849f && aspectRatio in 0.78f..1.28f -> BubbleType.ROUND
            rectangularity in 0.52f..0.849f -> BubbleType.OVAL
            else -> BubbleType.IRREGULAR
        }
    }

    private fun deduplicateCandidates(list: List<SpeechBubbleCandidate>): List<SpeechBubbleCandidate> {
        val kept = mutableListOf<SpeechBubbleCandidate>()
        for (item in list.sortedByDescending { it.boundingBox.width * it.boundingBox.height }) {
            val itemArea = (item.boundingBox.width * item.boundingBox.height).coerceAtLeast(1f)
            val dupOrNested = kept.any { existing ->
                val iou = PageTextDetector.computeIoU(existing.boundingBox, item.boundingBox)
                if (iou >= 0.72f) return@any true
                val interW = (min(existing.boundingBox.right, item.boundingBox.right) -
                    max(existing.boundingBox.left, item.boundingBox.left)).coerceAtLeast(0f)
                val interH = (min(existing.boundingBox.bottom, item.boundingBox.bottom) -
                    max(existing.boundingBox.top, item.boundingBox.top)).coerceAtLeast(0f)
                val containedRatio = (interW * interH) / itemArea
                val outerArea = (existing.boundingBox.width * existing.boundingBox.height).coerceAtLeast(1f)
                containedRatio >= 0.90f && itemArea < outerArea * 0.25f
            }
            if (!dupOrNested) {
                kept += item
            }
        }
        return kept
    }

    companion object {
        private const val MIN_BUBBLE_AREA_RATIO = 0.0022f
        private const val MAX_LIGHT_BUBBLE_AREA_RATIO = 0.24f
        private const val MIN_DARK_BUBBLE_AREA_RATIO = 0.0015f
        private const val MAX_DARK_BUBBLE_AREA_RATIO = 0.20f
        private const val MAX_SINGLE_AXIS_RATIO = 0.72f
        private const val MIN_ENCLOSURE_RATIO = 0.58f
    }
}
