package com.example.mangatranslator.engine.ocr

import com.example.mangatranslator.domain.model.DetectedOcrRegion
import com.example.mangatranslator.domain.model.DuplicateRemovalReason
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.OcrDeduplicationDiagnostics
import com.example.mangatranslator.domain.model.OcrResult
import com.example.mangatranslator.domain.model.OcrTextOrientation
import com.example.mangatranslator.domain.model.RemovedDuplicateRecord
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Result of geometric (pre-recognition) duplicate filtering.
 */
data class PreRecognitionFilterResult(
    val originalBoxes: List<DetectedTextBox>,
    val keptBoxes: List<DetectedTextBox>,
    val keptOriginalIndices: List<Int>,
    val removedRecords: List<RemovedDuplicateRecord>
)

/**
 * Result of recognition-aware (post-recognition) duplicate filtering.
 */
data class PostRecognitionFilterResult(
    val originalResults: List<OcrResult>,
    val keptResults: List<OcrResult>,
    val removedRecords: List<RemovedDuplicateRecord>,
    val preservedOverlappingPairs: Int
)

/**
 * Two-stage duplicate and nested OCR region filter tailored for Japanese manga text:
 * 1. Pre-recognition geometric filtering removes exact/shifted duplicates and redundant
 *    sub-fragments strictly along the same single-column/single-line spine, while keeping
 *    separate vertical columns and broad multi-column containers for recognition verification.
 * 2. Post-recognition filtering uses recognized Japanese character sequences alongside
 *    spatial geometry to drop subset fragments, furigana ruby noise, or oversized spanning
 *    containers whose individual columns were already recognized cleanly—without discarding
 *    legitimate separate columns, small punctuation, sound effects, or repeated distant words.
 */
object OcrDuplicateFilter {

    private const val EXACT_IOU_THRESHOLD = 0.58f
    private const val SHIFTED_IOS_THRESHOLD = 0.80f
    private const val SHIFTED_DIM_RATIO_THRESHOLD = 0.72f
    private const val SHIFTED_CENTER_DIST_THRESHOLD = 0.28f

    private const val SINGLE_SPINE_MAX_MINOR_PX = 60f
    private const val SINGLE_SPINE_MIN_IOS = 0.86f
    private const val SINGLE_SPINE_CROSS_COVERAGE = 0.72f
    private const val SINGLE_SPINE_INNER_CROSS_COVERAGE = 0.75f

    private const val SPANNING_CHILD_IOS = 0.65f
    private const val SPANNING_CHILD_MAX_AREA_RATIO = 0.58f
    private const val SPANNING_CHILD_MIN_MAJOR_PX = 32f
    private const val SPANNING_COVERAGE_THRESHOLD = 0.72f

    private const val POST_EXACT_IOU_THRESHOLD = 0.62f
    private const val SUBSET_IOS_THRESHOLD = 0.48f
    private const val ALIGNED_SUBSET_IOS_THRESHOLD = 0.32f
    private const val PARTIAL_SUBSET_IOS_THRESHOLD = 0.56f
    private const val FURIGANA_MIN_IOS = 0.45f
    private const val FURIGANA_MAX_MINOR_PX = 26f
    private const val FURIGANA_MAX_MAJOR_PX = 38f
    private const val FURIGANA_MAX_AREA_RATIO = 0.13f
    private const val INNER_NOISE_MAX_MINOR_PX = 18f

    data class BoxOverlapMetrics(
        val intersectionArea: Float,
        val iou: Float,
        val ios: Float,
        val areaRatio: Float,
        val widthRatio: Float,
        val heightRatio: Float,
        val interWidthOverMin: Float,
        val interHeightOverMin: Float,
        val normalizedCenterDistance: Float
    )

    fun computeOverlapMetrics(a: OcrBoundingBox, b: OcrBoundingBox): BoxOverlapMetrics? {
        val interLeft = max(a.left, b.left)
        val interTop = max(a.top, b.top)
        val interRight = min(a.right, b.right)
        val interBottom = min(a.bottom, b.bottom)
        val interW = interRight - interLeft
        val interH = interBottom - interTop
        if (interW <= 0f || interH <= 0f) return null

        val areaA = a.width * a.height
        val areaB = b.width * b.height
        if (areaA <= 0f || areaB <= 0f) return null

        val interArea = interW * interH
        val unionArea = areaA + areaB - interArea
        val minArea = min(areaA, areaB)
        val maxArea = max(areaA, areaB)

        val minW = min(a.width, b.width).coerceAtLeast(1f)
        val maxW = max(a.width, b.width).coerceAtLeast(1f)
        val minH = min(a.height, b.height).coerceAtLeast(1f)
        val maxH = max(a.height, b.height).coerceAtLeast(1f)

        val cxA = (a.left + a.right) * 0.5f
        val cyA = (a.top + a.bottom) * 0.5f
        val cxB = (b.left + b.right) * 0.5f
        val cyB = (b.top + b.bottom) * 0.5f
        val centerDist = hypot(cxA - cxB, cyA - cyB)
        val diagMax = hypot(maxW, maxH).coerceAtLeast(1f)

        return BoxOverlapMetrics(
            intersectionArea = interArea,
            iou = if (unionArea > 0f) interArea / unionArea else 0f,
            ios = interArea / minArea,
            areaRatio = minArea / maxArea,
            widthRatio = minW / maxW,
            heightRatio = minH / maxH,
            interWidthOverMin = interW / minW,
            interHeightOverMin = interH / minH,
            normalizedCenterDistance = centerDist / diagMax
        )
    }

    /**
     * Sweep-and-prune index helper over axis-aligned boxes: iterates only over intersecting pairs
     * with original index order preservation.
     */
    private inline fun forEachIntersectingPair(
        boxes: List<OcrBoundingBox?>,
        onPair: (idxA: Int, idxB: Int, metrics: BoxOverlapMetrics) -> Unit
    ) {
        val indexed = boxes.mapIndexedNotNull { index, box ->
            if (box == null) null else index to box
        }.sortedBy { it.second.left }

        for (i in indexed.indices) {
            val (idxA, boxA) = indexed[i]
            for (j in i + 1 until indexed.size) {
                val (idxB, boxB) = indexed[j]
                if (boxB.left >= boxA.right) break
                val metrics = computeOverlapMetrics(boxA, boxB) ?: continue
                onPair(idxA, idxB, metrics)
            }
        }
    }

    fun deduplicateRawBoxes(boxes: List<OcrBoundingBox>): List<OcrBoundingBox> {
        val wrapped = boxes.map { DetectedTextBox(boundingBox = it, score = 1.0f) }
        return filterPreRecognition(wrapped).keptBoxes.map { it.boundingBox }
    }

    fun filterPreRecognition(rawBoxes: List<DetectedTextBox>): PreRecognitionFilterResult {
        if (rawBoxes.size <= 1) {
            return PreRecognitionFilterResult(
                originalBoxes = rawBoxes,
                keptBoxes = rawBoxes,
                keptOriginalIndices = rawBoxes.indices.toList(),
                removedRecords = emptyList()
            )
        }

        val removedReasons = arrayOfNulls<DuplicateRemovalReason>(rawBoxes.size)
        val retainedPartner = IntArray(rawBoxes.size) { -1 }

        forEachIntersectingPair(rawBoxes.map { it.boundingBox }) { idxA, idxB, metrics ->
            if (removedReasons[idxA] != null || removedReasons[idxB] != null) return@forEachIntersectingPair

            val detA = rawBoxes[idxA]
            val detB = rawBoxes[idxB]
            val boxA = detA.boundingBox
            val boxB = detB.boundingBox
            val areaA = boxA.width * boxA.height
            val areaB = boxB.width * boxB.height

            val sameOrientation = orientationCompatible(boxA, boxB)
            val isExactOrShifted = sameOrientation && (
                metrics.iou >= EXACT_IOU_THRESHOLD ||
                    (
                        metrics.ios >= SHIFTED_IOS_THRESHOLD &&
                            metrics.widthRatio >= SHIFTED_DIM_RATIO_THRESHOLD &&
                            metrics.heightRatio >= SHIFTED_DIM_RATIO_THRESHOLD &&
                            metrics.normalizedCenterDistance <= SHIFTED_CENTER_DIST_THRESHOLD
                        )
                )

            if (isExactOrShifted) {
                val keepA = preferDetectedBox(detA, detB, idxA, idxB)
                val dropIdx = if (keepA) idxB else idxA
                val keepIdx = if (keepA) idxA else idxB
                removedReasons[dropIdx] = DuplicateRemovalReason.EXACT_OR_SHIFTED_DUPLICATE
                retainedPartner[dropIdx] = keepIdx
                return@forEachIntersectingPair
            }

            // Narrow single-spine containment only: broad multi-column containers are deferred to Stage 2
            // so individual column crops are not suppressed before recognition.
            val (largeIdx, smallIdx, largeBox, smallBox) = if (areaA >= areaB) {
                Quad(idxA, idxB, boxA, boxB)
            } else {
                Quad(idxB, idxA, boxB, boxA)
            }

            if (isTightSingleSpineContainment(largeBox, smallBox, metrics)) {
                removedReasons[smallIdx] = DuplicateRemovalReason.NESTED_REDUNDANT_FRAGMENT
                retainedPartner[smallIdx] = largeIdx
            }
        }

        val kept = mutableListOf<DetectedTextBox>()
        val keptIndices = mutableListOf<Int>()
        val removed = mutableListOf<RemovedDuplicateRecord>()

        for (i in rawBoxes.indices) {
            val reason = removedReasons[i]
            if (reason == null) {
                kept += rawBoxes[i]
                keptIndices += i
            } else {
                val partner = retainedPartner[i].coerceIn(0, rawBoxes.lastIndex)
                removed += RemovedDuplicateRecord(
                    originalIndex = i,
                    boundingBox = rawBoxes[i].boundingBox,
                    recognizedText = null,
                    reason = reason,
                    retainedIndex = partner,
                    retainedBoundingBox = rawBoxes[partner].boundingBox,
                    retainedText = null
                )
            }
        }

        return PreRecognitionFilterResult(
            originalBoxes = rawBoxes,
            keptBoxes = kept,
            keptOriginalIndices = keptIndices,
            removedRecords = removed
        )
    }

    fun filterPostRecognition(
        results: List<OcrResult>,
        originalIndices: List<Int> = results.indices.toList()
    ): PostRecognitionFilterResult {
        if (results.size <= 1) {
            return PostRecognitionFilterResult(
                originalResults = results,
                keptResults = results,
                removedRecords = emptyList(),
                preservedOverlappingPairs = 0
            )
        }

        val removedReasons = arrayOfNulls<DuplicateRemovalReason>(results.size)
        val retainedPartner = IntArray(results.size) { -1 }

        val normalizedTexts = results.map { normalizeText(it.text) }

        // Pass 1: Resolve oversized multi-column spanning containers vs their enclosed separate columns.
        resolveMultiColumnContainers(
            results = results,
            normalizedTexts = normalizedTexts,
            removedReasons = removedReasons,
            retainedPartner = retainedPartner
        )

        // Pass 2: Pairwise recognition-aware deduplication over remaining intersecting results.
        val activeBoxes = results.mapIndexed { idx, res ->
            if (removedReasons[idx] == null) res.boundingBox else null
        }

        var preservedOverlaps = 0
        forEachIntersectingPair(activeBoxes) { idxA, idxB, metrics ->
            if (removedReasons[idxA] != null || removedReasons[idxB] != null) return@forEachIntersectingPair

            val resA = results[idxA]
            val resB = results[idxB]
            val boxA = resA.boundingBox ?: return@forEachIntersectingPair
            val boxB = resB.boundingBox ?: return@forEachIntersectingPair

            val normA = normalizedTexts[idxA]
            val normB = normalizedTexts[idxB]
            val charSim = maxCharacterOverlapRatio(normA, normB)

            // Geometric near-identical duplicate after padding normalization
            if (metrics.iou >= POST_EXACT_IOU_THRESHOLD && (normA == normB || charSim >= 0.30f || metrics.iou >= 0.78f)) {
                val keepA = preferRecognizedResult(resA, resB, normA, normB, idxA, idxB)
                val dropIdx = if (keepA) idxB else idxA
                val keepIdx = if (keepA) idxA else idxB
                removedReasons[dropIdx] = DuplicateRemovalReason.EXACT_OR_SHIFTED_DUPLICATE
                retainedPartner[dropIdx] = keepIdx
                return@forEachIntersectingPair
            }

            if (metrics.ios < ALIGNED_SUBSET_IOS_THRESHOLD && metrics.iou < 0.35f) {
                if (metrics.ios >= 0.05f) preservedOverlaps++
                return@forEachIntersectingPair
            }

            val areaA = boxA.width * boxA.height
            val areaB = boxB.width * boxB.height

            // Choose candidate larger-content parent vs smaller/fragment candidate without relying on confidence alone
            val (parentIdx, childIdx) = selectParentAndChild(
                idxA = idxA,
                idxB = idxB,
                resA = resA,
                resB = resB,
                normA = normA,
                normB = normB,
                areaA = areaA,
                areaB = areaB
            )
            val parentRes = results[parentIdx]
            val childRes = results[childIdx]
            val parentBox = parentRes.boundingBox ?: return@forEachIntersectingPair
            val childBox = childRes.boundingBox ?: return@forEachIntersectingPair
            val normParent = normalizedTexts[parentIdx]
            val normChild = normalizedTexts[childIdx]
            val areaChild = childBox.width * childBox.height
            val areaParent = parentBox.width * parentBox.height

            val dropReason = classifyPostRecognitionDuplicate(
                parentBox = parentBox,
                childBox = childBox,
                normParent = normParent,
                normChild = normChild,
                parentTextRaw = parentRes.text,
                childTextRaw = childRes.text,
                metrics = metrics,
                childOverParentArea = areaChild / areaParent.coerceAtLeast(1f)
            )

            if (dropReason != null) {
                removedReasons[childIdx] = dropReason
                retainedPartner[childIdx] = parentIdx
            } else if (metrics.ios >= 0.05f) {
                preservedOverlaps++
            }
        }

        val kept = mutableListOf<OcrResult>()
        val removed = mutableListOf<RemovedDuplicateRecord>()
        for (i in results.indices) {
            val reason = removedReasons[i]
            if (reason == null) {
                kept += results[i]
            } else {
                val p = retainedPartner[i].coerceIn(0, results.lastIndex)
                val boxI = results[i].boundingBox
                val boxP = results[p].boundingBox
                if (boxI != null && boxP != null) {
                    removed += RemovedDuplicateRecord(
                        originalIndex = originalIndices.getOrElse(i) { i },
                        boundingBox = boxI,
                        recognizedText = results[i].text,
                        reason = reason,
                        retainedIndex = originalIndices.getOrElse(p) { p },
                        retainedBoundingBox = boxP,
                        retainedText = results[p].text
                    )
                }
            }
        }

        return PostRecognitionFilterResult(
            originalResults = results,
            keptResults = kept,
            removedRecords = removed,
            preservedOverlappingPairs = preservedOverlaps
        )
    }

    fun filterDetectedRegions(regions: List<DetectedOcrRegion>): List<DetectedOcrRegion> {
        if (regions.size <= 1) return regions
        val asResults = regions.map {
            OcrResult(
                text = it.text,
                boundingBox = it.boundingBox,
                orientation = it.orientation,
                confidence = it.ocrConfidence
            )
        }
        val filtered = filterPostRecognition(asResults)
        val keptSet = filtered.keptResults.toSet()
        return regions.filterIndexed { index, _ -> asResults[index] in keptSet }
    }

    fun buildDiagnostics(
        rawCount: Int,
        preResult: PreRecognitionFilterResult?,
        postResult: PostRecognitionFilterResult
    ): OcrDeduplicationDiagnostics {
        val mergedRemoved = buildList {
            if (preResult != null) addAll(preResult.removedRecords)
            addAll(postResult.removedRecords)
        }
        return OcrDeduplicationDiagnostics(
            rawDetectionCount = rawCount,
            preFilteredCount = preResult?.keptBoxes?.size ?: rawCount,
            finalResultCount = postResult.keptResults.size,
            removedDuplicates = mergedRemoved,
            preservedOverlappingPairs = postResult.preservedOverlappingPairs
        )
    }

    private fun resolveMultiColumnContainers(
        results: List<OcrResult>,
        normalizedTexts: List<String>,
        removedReasons: Array<DuplicateRemovalReason?>,
        retainedPartner: IntArray
    ) {
        val containersToChildren = mutableMapOf<Int, MutableList<Int>>()

        forEachIntersectingPair(results.map { it.boundingBox }) { idxA, idxB, metrics ->
            if (metrics.ios < SPANNING_CHILD_IOS) return@forEachIntersectingPair
            val boxA = results[idxA].boundingBox ?: return@forEachIntersectingPair
            val boxB = results[idxB].boundingBox ?: return@forEachIntersectingPair
            val areaA = boxA.width * boxA.height
            val areaB = boxB.width * boxB.height

            val (containerIdx, childIdx, childAreaRatio) = if (areaA >= areaB) {
                Triple(idxA, idxB, areaB / areaA.coerceAtLeast(1f))
            } else {
                Triple(idxB, idxA, areaA / areaB.coerceAtLeast(1f))
            }

            if (childAreaRatio <= SPANNING_CHILD_MAX_AREA_RATIO) {
                containersToChildren.getOrPut(containerIdx) { mutableListOf() }.add(childIdx)
            }
        }

        // Process larger containers cleanly
        val sortedContainers = containersToChildren.entries.sortedByDescending { (idx, _) ->
            val b = results[idx].boundingBox
            if (b == null) 0f else b.width * b.height
        }

        for ((containerIdx, childIndices) in sortedContainers) {
            if (removedReasons[containerIdx] != null) continue
            val normContainer = normalizedTexts[containerIdx]
            if (normContainer.length < 4) continue

            // Find genuinely distinct non-overlapping column children (excluding tiny furigana noise)
            val validColumnChildren = childIndices.distinct().filter { cIdx ->
                if (removedReasons[cIdx] != null) return@filter false
                val cBox = results[cIdx].boundingBox ?: return@filter false
                val cNorm = normalizedTexts[cIdx]
                max(cBox.width, cBox.height) >= SPANNING_CHILD_MIN_MAJOR_PX && cNorm.length >= 2
            }.sortedByDescending { cIdx ->
                // Right-to-left manga order for column evaluation
                results[cIdx].boundingBox?.right ?: 0f
            }

            if (validColumnChildren.size < 2) continue

            val independentColumns = mutableListOf<Int>()
            for (cIdx in validColumnChildren) {
                val cBox = results[cIdx].boundingBox ?: continue
                val overlapsExisting = independentColumns.any { existingIdx ->
                    val eBox = results[existingIdx].boundingBox ?: return@any false
                    val m = computeOverlapMetrics(cBox, eBox) ?: return@any false
                    m.ios >= 0.45f
                }
                if (!overlapsExisting) {
                    independentColumns += cIdx
                }
            }

            if (independentColumns.size < 2) continue

            // Check whether the separate column crops already cover almost all of the container's text.
            val combinedChildrenNorm = independentColumns.joinToString("") { normalizedTexts[it] }
            val matchedChars = countOrderedOrBagCoverage(
                target = normContainer,
                source = combinedChildrenNorm
            )
            val containerCoverageRatio = matchedChars.toFloat() / normContainer.length.coerceAtLeast(1)

            // Only drop the mega-container if the separate sub-columns actually capture >= 72% of its text.
            // If DBNet missed intermediate lines (e.g., Manga OCR mega-box read middle line that children missed),
            // preserve the mega-container so no Japanese dialogue is lost.
            if (containerCoverageRatio >= SPANNING_COVERAGE_THRESHOLD) {
                removedReasons[containerIdx] = DuplicateRemovalReason.OVERSIZED_SPANNING_CONTAINER
                retainedPartner[containerIdx] = independentColumns.first()
            }
        }
    }

    private fun classifyPostRecognitionDuplicate(
        parentBox: OcrBoundingBox,
        childBox: OcrBoundingBox,
        normParent: String,
        normChild: String,
        parentTextRaw: String,
        childTextRaw: String,
        metrics: BoxOverlapMetrics,
        childOverParentArea: Float
    ): DuplicateRemovalReason? {
        if (normParent.isEmpty()) return null

        if (normChild.isEmpty()) {
            return if (metrics.ios >= 0.65f) DuplicateRemovalReason.NESTED_REDUNDANT_FRAGMENT else null
        }

        // Exact string containment (e.g. "ぜんぜん!" inside "せんせん!おれはまだ許して...")
        val alignedOverlap = metrics.ios >= ALIGNED_SUBSET_IOS_THRESHOLD &&
            (
                (metrics.interHeightOverMin >= 0.85f && metrics.interWidthOverMin >= 0.32f) ||
                    (metrics.interWidthOverMin >= 0.85f && metrics.interHeightOverMin >= 0.32f)
                )

        if (normParent.contains(normChild) &&
            (metrics.ios >= SUBSET_IOS_THRESHOLD || (alignedOverlap && normChild.length >= 3))
        ) {
            if (normChild.length == 1 && !containsJapaneseKanji(normChild) &&
                metrics.ios < 0.72f && childOverParentArea > 0.25f
            ) {
                return null
            }
            return if (metrics.ios >= 0.75f && childOverParentArea <= 0.55f) {
                DuplicateRemovalReason.RECOGNITION_CONFIRMED_SUBSET
            } else {
                DuplicateRemovalReason.PARTIAL_SAME_TEXT_DUPLICATE
            }
        }

        // Ordered subsequence match for slightly noisy fragment or multi-char overlap (e.g., 1 char diff)
        val orderedRatio = orderedSubsequenceRatio(normChild, normParent)
        val longSupersetMatch = orderedRatio >= 0.75f &&
            normChild.length >= 4 &&
            normParent.length >= normChild.length + 2 &&
            childOverParentArea <= 1.05f
        if ((metrics.ios >= PARTIAL_SUBSET_IOS_THRESHOLD &&
                ((orderedRatio >= 0.70f && childOverParentArea <= 0.85f) || longSupersetMatch)) ||
            (alignedOverlap && orderedRatio >= 0.65f && normChild.length >= 2 && childOverParentArea <= 0.38f)
        ) {
            return DuplicateRemovalReason.PARTIAL_SAME_TEXT_DUPLICATE
        }

        // Short overlapping fragment where individual characters match parent
        val bagRatio = bagCharacterOverlapRatio(normChild, normParent)
        if (metrics.ios >= 0.52f &&
            bagRatio >= 0.65f &&
            normChild.length <= 3 &&
            childOverParentArea <= 0.45f
        ) {
            return DuplicateRemovalReason.RECOGNITION_CONFIRMED_SUBSET
        }

        // Tail / inner-edge fragment overlap sharing >= 50% normalized characters
        if (metrics.ios >= 0.50f &&
            bagRatio >= 0.50f &&
            normChild.length <= 3 &&
            childOverParentArea <= 0.25f &&
            (
                (metrics.interWidthOverMin >= 0.75f && metrics.interHeightOverMin >= 0.60f) ||
                    (metrics.interHeightOverMin >= 0.75f && metrics.interWidthOverMin >= 0.60f)
                )
        ) {
            return DuplicateRemovalReason.PARTIAL_SAME_TEXT_DUPLICATE
        }

        // Inner-ink debris inside a single larger SFX/glyph box (e.g. 6x8 or 14x17 inner curve inside "ゴロ")
        val childMinor = min(childBox.width, childBox.height)
        val childMajor = max(childBox.width, childBox.height)
        if (metrics.ios >= 0.85f &&
            childMinor <= INNER_NOISE_MAX_MINOR_PX &&
            childOverParentArea <= 0.12f &&
            normParent.length >= 2
        ) {
            return DuplicateRemovalReason.NESTED_REDUNDANT_FRAGMENT
        }

        // Furigana ruby annotation (2-4 pure kana) along a kanji-containing parent dialogue box
        if (metrics.ios >= FURIGANA_MIN_IOS &&
            (metrics.interHeightOverMin >= 0.90f || metrics.interWidthOverMin >= 0.90f) &&
            childMinor <= FURIGANA_MAX_MINOR_PX &&
            childMajor <= FURIGANA_MAX_MAJOR_PX &&
            childOverParentArea <= FURIGANA_MAX_AREA_RATIO &&
            normChild.length in 2..4 &&
            normParent.length >= 3 &&
            containsJapaneseKanji(parentTextRaw) &&
            isPureKana(childTextRaw)
        ) {
            return DuplicateRemovalReason.NESTED_REDUNDANT_FRAGMENT
        }

        return null
    }

    private fun isTightSingleSpineContainment(
        large: OcrBoundingBox,
        small: OcrBoundingBox,
        metrics: BoxOverlapMetrics
    ): Boolean {
        val largeArea = large.width * large.height
        val smallArea = small.width * small.height
        val areaRatio = smallArea / largeArea.coerceAtLeast(1f)
        if (areaRatio > 0.72f || areaRatio < 0.14f) return false
        if (metrics.ios < SINGLE_SPINE_MIN_IOS) return false

        val isLargeVertical = large.height >= large.width * 1.15f
        val isLargeHorizontal = large.width >= large.height * 1.15f
        if (!isLargeVertical && !isLargeHorizontal) return false

        val interW = max(0f, min(large.right, small.right) - max(large.left, small.left))
        val interH = max(0f, min(large.bottom, small.bottom) - max(large.top, small.top))

        return if (isLargeVertical) {
            large.width <= SINGLE_SPINE_MAX_MINOR_PX &&
                interW / large.width.coerceAtLeast(1f) >= SINGLE_SPINE_CROSS_COVERAGE &&
                interW / small.width.coerceAtLeast(1f) >= SINGLE_SPINE_INNER_CROSS_COVERAGE
        } else {
            large.height <= SINGLE_SPINE_MAX_MINOR_PX &&
                interH / large.height.coerceAtLeast(1f) >= SINGLE_SPINE_CROSS_COVERAGE &&
                interH / small.height.coerceAtLeast(1f) >= SINGLE_SPINE_INNER_CROSS_COVERAGE
        }
    }

    private fun orientationCompatible(a: OcrBoundingBox, b: OcrBoundingBox): Boolean {
        val vertA = a.height >= a.width * 1.25f
        val vertB = b.height >= b.width * 1.25f
        val horizA = a.width >= a.height * 1.25f
        val horizB = b.width >= b.height * 1.25f
        if (vertA && horizB) return false
        if (horizA && vertB) return false
        return true
    }

    private fun preferDetectedBox(
        a: DetectedTextBox,
        b: DetectedTextBox,
        idxA: Int,
        idxB: Int
    ): Boolean {
        val scoreDiff = a.score - b.score
        if (scoreDiff > 0.05f) return true
        if (scoreDiff < -0.05f) return false
        val areaA = a.boundingBox.width * a.boundingBox.height
        val areaB = b.boundingBox.width * b.boundingBox.height
        if (areaA != areaB) return areaA > areaB
        return idxA <= idxB
    }

    private fun preferRecognizedResult(
        a: OcrResult,
        b: OcrResult,
        normA: String,
        normB: String,
        idxA: Int,
        idxB: Int
    ): Boolean {
        if (normA.length != normB.length) return normA.length > normB.length
        val areaA = (a.boundingBox?.width ?: 0f) * (a.boundingBox?.height ?: 0f)
        val areaB = (b.boundingBox?.width ?: 0f) * (b.boundingBox?.height ?: 0f)
        if (areaA != areaB) return areaA > areaB
        return idxA <= idxB
    }

    private fun selectParentAndChild(
        idxA: Int,
        idxB: Int,
        resA: OcrResult,
        resB: OcrResult,
        normA: String,
        normB: String,
        areaA: Float,
        areaB: Float
    ): Pair<Int, Int> {
        val boxA = resA.boundingBox
        val boxB = resB.boundingBox
        val minorA = if (boxA != null) min(boxA.width, boxA.height) else Float.MAX_VALUE
        val minorB = if (boxB != null) min(boxB.width, boxB.height) else Float.MAX_VALUE

        // A tiny inner-ink fragment (<= 18px) nested in a >= 3x larger box is never the parent
        if (minorB <= INNER_NOISE_MAX_MINOR_PX && areaA >= areaB * 3.0f && normA.length >= 2) {
            return idxA to idxB
        }
        if (minorA <= INNER_NOISE_MAX_MINOR_PX && areaB >= areaA * 3.0f && normB.length >= 2) {
            return idxB to idxA
        }

        // When A strictly contains B's normalized string (and vice versa is false), the superset wins
        if (normA.length > normB.length && normB.isNotEmpty() && normA.contains(normB)) {
            return idxA to idxB
        }
        if (normB.length > normA.length && normA.isNotEmpty() && normB.contains(normA)) {
            return idxB to idxA
        }
        if (areaA >= areaB * 1.15f && normA.length >= normB.length) {
            return idxA to idxB
        }
        if (areaB >= areaA * 1.15f && normB.length >= normA.length) {
            return idxB to idxA
        }
        return if (normA.length > normB.length || (normA.length == normB.length && areaA >= areaB)) {
            idxA to idxB
        } else {
            idxB to idxA
        }
    }

    internal fun normalizeText(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text.trim()) {
            if (ch.isWhitespace()) continue
            if (ch in STRIPPABLE_PUNCT) continue
            sb.append(
                when (ch) {
                    'ぁ' -> 'あ'
                    'ぃ' -> 'い'
                    'ぅ' -> 'う'
                    'ぇ' -> 'え'
                    'ぉ' -> 'お'
                    'っ' -> 'つ'
                    'ゃ' -> 'や'
                    'ゅ' -> 'ゆ'
                    'ょ' -> 'よ'
                    'が' -> 'か'; 'ぎ' -> 'き'; 'ぐ' -> 'く'; 'げ' -> 'け'; 'ご' -> 'こ'
                    'ざ' -> 'さ'; 'じ' -> 'し'; 'ず' -> 'す'; 'ぜ' -> 'せ'; 'ぞ' -> 'そ'
                    'だ' -> 'た'; 'ぢ' -> 'ち'; 'づ' -> 'つ'; 'で' -> 'て'; 'ど' -> 'と'
                    'ば', 'ぱ' -> 'は'; 'び', 'ぴ' -> 'ひ'; 'ぶ', 'ぷ' -> 'ふ'; 'べ', 'ぺ' -> 'へ'; 'ぼ', 'ぽ' -> 'ほ'
                    'ァ' -> 'ア'
                    'ィ' -> 'イ'
                    'ゥ' -> 'ウ'
                    'ェ' -> 'エ'
                    'ォ' -> 'オ'
                    'ッ' -> 'ツ'
                    'ャ' -> 'ヤ'
                    'ュ' -> 'ユ'
                    'ョ' -> 'ヨ'
                    'ヶ' -> 'ケ'
                    'ヵ' -> 'カ'
                    'ガ' -> 'カ'; 'ギ' -> 'キ'; 'グ' -> 'ク'; 'ゲ' -> 'ケ'; 'ゴ' -> 'コ'
                    'ザ' -> 'サ'; 'ジ' -> 'シ'; 'ズ' -> 'ス'; 'ゼ' -> 'セ'; 'ゾ' -> 'ソ'
                    'ダ' -> 'タ'; 'ヂ' -> 'チ'; 'ヅ' -> 'ツ'; 'デ' -> 'テ'; 'ド' -> 'ト'
                    'バ', 'パ' -> 'ハ'; 'ビ', 'ピ' -> 'ヒ'; 'ブ', 'プ' -> 'フ'; 'ベ', 'ペ' -> 'ヘ'; 'ボ', 'ポ' -> 'ホ'
                    else -> ch
                }
            )
        }
        return sb.toString()
    }

    private fun containsJapaneseKanji(text: String): Boolean {
        return text.any { ch -> ch in '\u4E00'..'\u9FFF' || ch == '々' }
    }

    private fun isPureKana(text: String): Boolean {
        val stripped = text.trim()
        if (stripped.isEmpty()) return false
        return stripped.all { ch ->
            ch in '\u3040'..'\u309F' ||
                ch in '\u30A0'..'\u30FF' ||
                ch == 'ー' ||
                ch == '・' ||
                ch == '、' ||
                ch == '。'
        }
    }

    private fun orderedSubsequenceRatio(shorter: String, longer: String): Float {
        if (shorter.isEmpty() || longer.isEmpty()) return 0f
        var j = 0
        var matched = 0
        for (ch in shorter) {
            while (j < longer.length && longer[j] != ch) {
                j++
            }
            if (j < longer.length) {
                matched++
                j++
            }
        }
        return matched.toFloat() / shorter.length.toFloat()
    }

    private fun bagCharacterOverlapRatio(shorter: String, longer: String): Float {
        if (shorter.isEmpty() || longer.isEmpty()) return 0f
        val counts = mutableMapOf<Char, Int>()
        for (ch in longer) {
            counts[ch] = (counts[ch] ?: 0) + 1
        }
        var matched = 0
        for (ch in shorter) {
            val avail = counts[ch] ?: 0
            if (avail > 0) {
                matched++
                counts[ch] = avail - 1
            }
        }
        return matched.toFloat() / shorter.length.toFloat()
    }

    private fun maxCharacterOverlapRatio(a: String, b: String): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        val (s, l) = if (a.length <= b.length) a to b else b to a
        return max(orderedSubsequenceRatio(s, l), bagCharacterOverlapRatio(s, l))
    }

    private fun countOrderedOrBagCoverage(target: String, source: String): Int {
        if (target.isEmpty() || source.isEmpty()) return 0
        val counts = mutableMapOf<Char, Int>()
        for (ch in source) {
            counts[ch] = (counts[ch] ?: 0) + 1
        }
        var matched = 0
        for (ch in target) {
            val avail = counts[ch] ?: 0
            if (avail > 0) {
                matched++
                counts[ch] = avail - 1
            }
        }
        return matched
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    private val STRIPPABLE_PUNCT = setOf(
        '。', '、', '.', ',', '・', '…', '―', '─', '「', '」', '『', '』', '（', '）', '(', ')'
    )
}
