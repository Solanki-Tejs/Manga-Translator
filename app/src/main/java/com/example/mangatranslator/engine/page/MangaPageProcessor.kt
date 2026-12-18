package com.example.mangatranslator.engine.page

import android.graphics.Bitmap
import com.example.mangatranslator.domain.model.AssociationStatus
import com.example.mangatranslator.domain.model.DetectedOcrRegion
import com.example.mangatranslator.domain.model.DialogueGroup
import com.example.mangatranslator.domain.model.DialogueInput
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.PageAnalysisResult
import com.example.mangatranslator.domain.model.PageStageTimingsMs
import com.example.mangatranslator.domain.model.SpeechBubbleCandidate
import com.example.mangatranslator.domain.model.TextClassification
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Coordinates the multi-stage Phase 4 manga page-understanding pipeline off the main thread
 * and provides pure, incremental manual-correction transformations that keep
 * [PageAnalysisResult.originalOcrRegions] immutable without rerunning OCR or detection.
 *
 * Bitmap ownership contract: caller retains ownership of [sourceBitmap] and must not recycle
 * it while [analyzePage] is active.
 */
class MangaPageProcessor(
    private val textDetector: PageTextDetector?,
    private val bubbleDetector: SpeechBubbleDetector = SpeechBubbleDetector(),
    private val associator: TextToBubbleAssociator = TextToBubbleAssociator(),
    private val grouper: DialogueGrouper = DialogueGrouper(),
    private val panelDetector: PanelDetector = PanelDetector(),
    private val readingOrderReconstructor: MangaReadingOrderReconstructor = MangaReadingOrderReconstructor(),
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default
) {

    suspend fun analyzePage(
        sourceBitmap: Bitmap,
        ocrEngineType: OcrEngineType
    ): Result<PageAnalysisResult> = withContext(defaultDispatcher) {
        val detector = textDetector
            ?: return@withContext Result.failure(IllegalStateException("Text detector is unavailable."))
        try {
            val totalStartNs = System.nanoTime()

            val imgStartNs = System.nanoTime()
            val grid = PageImageAnalyzer.analyzeBitmap(sourceBitmap)
            val imageAnalysisMs = elapsedMsSince(imgStartNs)
            currentCoroutineContext().ensureActive()

            val textStage = detector.detectAndRecognize(sourceBitmap, ocrEngineType)
                .getOrElse { err ->
                    if (err is CancellationException) throw err
                    return@withContext Result.failure(err)
                }
            currentCoroutineContext().ensureActive()

            analyzeGridAndRegions(
                grid = grid,
                rawRegions = textStage.regions,
                ocrEngineType = ocrEngineType,
                imageAnalysisMs = imageAnalysisMs,
                textDetectionMs = textStage.detectionMs,
                ocrRecognitionMs = textStage.recognitionMs,
                totalStartNs = totalStartNs
            )
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    internal suspend fun analyzeGridAndRegions(
        grid: PageAnalysisGrid,
        rawRegions: List<DetectedOcrRegion>,
        ocrEngineType: OcrEngineType,
        imageAnalysisMs: Long = 0L,
        textDetectionMs: Long = 0L,
        ocrRecognitionMs: Long = 0L,
        totalStartNs: Long = System.nanoTime()
    ): Result<PageAnalysisResult> {
        currentCoroutineContext().ensureActive()

        val bubbleStartNs = System.nanoTime()
        val rawBubbles = bubbleDetector.detect(grid)
        val bubbleDetectionMs = elapsedMsSince(bubbleStartNs)
        currentCoroutineContext().ensureActive()

        val assocStartNs = System.nanoTime()
        val assoc = associator.associate(rawRegions, rawBubbles)
        val associationMs = elapsedMsSince(assocStartNs)
        currentCoroutineContext().ensureActive()

        val groupStartNs = System.nanoTime()
        val initialGroups = grouper.group(assoc.regions, assoc.bubbles)
        val groupingMs = elapsedMsSince(groupStartNs)
        currentCoroutineContext().ensureActive()

        val panelStartNs = System.nanoTime()
        val panelStage = panelDetector.detect(grid)
        val panelDetectionMs = elapsedMsSince(panelStartNs)
        currentCoroutineContext().ensureActive()

        val orderStartNs = System.nanoTime()
        val orderResult = readingOrderReconstructor.reconstruct(
            groups = initialGroups,
            panels = panelStage.panels,
            hasUncertainPanels = panelStage.hasUncertainPanels
        )
        val readingOrderMs = elapsedMsSince(orderStartNs)
        val totalMs = elapsedMsSince(totalStartNs)

        // Keep originalOcrRegions immutable as detected+initially annotated; workingRegions receives edits.
        val immutableSnapshot = assoc.regions.toList()
        return Result.success(
            PageAnalysisResult(
                sourceWidth = grid.sourceWidth,
                sourceHeight = grid.sourceHeight,
                ocrEngineType = ocrEngineType,
                originalOcrRegions = immutableSnapshot,
                workingRegions = immutableSnapshot,
                bubbleCandidates = assoc.bubbles,
                dialogueGroups = orderResult.orderedGroups,
                panels = panelStage.panels,
                readingOrder = orderResult.entries,
                hasUncertainPanels = panelStage.hasUncertainPanels,
                hasUncertainReadingOrder = orderResult.hasUncertainOrder,
                timings = PageStageTimingsMs(
                    imageAnalysisMs = imageAnalysisMs,
                    textDetectionMs = textDetectionMs,
                    ocrRecognitionMs = ocrRecognitionMs,
                    bubbleDetectionMs = bubbleDetectionMs,
                    associationMs = associationMs,
                    groupingMs = groupingMs,
                    panelDetectionMs = panelDetectionMs,
                    readingOrderMs = readingOrderMs,
                    totalMs = totalMs
                ),
                isSavedInSession = false
            )
        )
    }

    /**
     * Incrementally updates bubble association for one text region and updates affected dialogue
     * groups + reading order without rerunning OCR or detection.
     */
    fun assignRegionToBubble(
        current: PageAnalysisResult,
        regionId: String,
        bubbleId: String?
    ): PageAnalysisResult {
        val updatedRegions = current.workingRegions.map { region ->
            if (region.regionId == regionId) {
                if (bubbleId != null) {
                    region.copy(
                        associatedBubbleId = bubbleId,
                        associationStatus = AssociationStatus.CONFIRMED
                    )
                } else {
                    region.copy(
                        associatedBubbleId = null,
                        associationStatus = AssociationStatus.UNASSIGNED
                    )
                }
            } else {
                region
            }
        }
        val updatedBubbles = refreshBubbleAssociations(updatedRegions, current.bubbleCandidates)
        val rebuiltGroups = grouper.rebuildAfterRegionEdit(
            updatedRegions = updatedRegions,
            existingGroups = current.dialogueGroups,
            bubbles = updatedBubbles,
            associationChanged = true
        )
        val updatedOrder = readingOrderReconstructor.reorderExisting(
            currentOrder = current.readingOrder,
            updatedGroups = rebuiltGroups,
            panels = current.panels
        )
        return current.copy(
            workingRegions = updatedRegions,
            bubbleCandidates = updatedBubbles,
            dialogueGroups = updatedOrder.orderedGroups,
            readingOrder = updatedOrder.entries,
            hasUncertainReadingOrder = updatedOrder.hasUncertainOrder,
            isSavedInSession = false
        )
    }

    /**
     * Incrementally updates edited OCR text in [workingRegions] and recomputes the affected
     * dialogue group text while keeping [PageAnalysisResult.originalOcrRegions] immutable.
     */
    fun updateRegionText(
        current: PageAnalysisResult,
        regionId: String,
        newText: String
    ): PageAnalysisResult {
        val sanitized = newText.trim()
        val updatedRegions = current.workingRegions.map { region ->
            if (region.regionId == regionId) region.copy(text = sanitized) else region
        }
        val rebuiltGroups = grouper.rebuildAfterRegionEdit(
            updatedRegions = updatedRegions,
            existingGroups = current.dialogueGroups,
            bubbles = current.bubbleCandidates,
            associationChanged = false
        )
        return current.copy(
            workingRegions = updatedRegions,
            dialogueGroups = rebuiltGroups,
            isSavedInSession = false
        )
    }

    /**
     * Updates classification on [regionId] (and its containing group) without touching OCR or detection.
     */
    fun updateRegionClassification(
        current: PageAnalysisResult,
        regionId: String,
        classification: TextClassification
    ): PageAnalysisResult {
        val updatedRegions = current.workingRegions.map { region ->
            if (region.regionId == regionId) region.copy(classification = classification) else region
        }
        val updatedGroups = current.dialogueGroups.map { group ->
            if (regionId in group.orderedRegionIds) {
                group.copy(classification = classification)
            } else {
                group
            }
        }
        return current.copy(
            workingRegions = updatedRegions,
            dialogueGroups = updatedGroups,
            isSavedInSession = false
        )
    }

    fun mergeDialogueGroups(
        current: PageAnalysisResult,
        groupIds: List<String>
    ): PageAnalysisResult {
        val mergedGroups = grouper.mergeGroups(
            groupIds = groupIds,
            currentGroups = current.dialogueGroups,
            allRegions = current.workingRegions
        )
        val reordered = readingOrderReconstructor.reorderExisting(
            currentOrder = current.readingOrder,
            updatedGroups = mergedGroups,
            panels = current.panels
        )
        return current.copy(
            dialogueGroups = reordered.orderedGroups,
            readingOrder = reordered.entries,
            hasUncertainReadingOrder = reordered.hasUncertainOrder,
            isSavedInSession = false
        )
    }

    fun splitDialogueGroup(
        current: PageAnalysisResult,
        groupId: String
    ): PageAnalysisResult {
        val splitGroups = grouper.splitGroup(
            groupId = groupId,
            currentGroups = current.dialogueGroups,
            allRegions = current.workingRegions
        )
        val reordered = readingOrderReconstructor.reorderExisting(
            currentOrder = current.readingOrder,
            updatedGroups = splitGroups,
            panels = current.panels
        )
        return current.copy(
            dialogueGroups = reordered.orderedGroups,
            readingOrder = reordered.entries,
            hasUncertainReadingOrder = reordered.hasUncertainOrder,
            isSavedInSession = false
        )
    }

    fun moveReadingOrder(
        current: PageAnalysisResult,
        groupId: String,
        delta: Int
    ): PageAnalysisResult {
        val moved = readingOrderReconstructor.moveGroupOrder(
            currentOrder = current.readingOrder,
            groups = current.dialogueGroups,
            groupId = groupId,
            delta = delta
        )
        return current.copy(
            dialogueGroups = moved.orderedGroups,
            readingOrder = moved.entries,
            hasUncertainReadingOrder = moved.hasUncertainOrder,
            isSavedInSession = false
        )
    }

    fun resetToOriginalOcr(current: PageAnalysisResult): PageAnalysisResult {
        val orig = current.originalOcrRegions
        val bubbles = refreshBubbleAssociations(orig, current.bubbleCandidates)
        val groups = grouper.group(orig, bubbles)
        val orderResult = readingOrderReconstructor.reconstruct(
            groups = groups,
            panels = current.panels,
            hasUncertainPanels = current.hasUncertainPanels
        )
        return current.copy(
            workingRegions = orig,
            bubbleCandidates = bubbles,
            dialogueGroups = orderResult.orderedGroups,
            readingOrder = orderResult.entries,
            hasUncertainReadingOrder = orderResult.hasUncertainOrder,
            isSavedInSession = false
        )
    }

    fun toOrderedDialogueInputs(analysis: PageAnalysisResult): List<DialogueInput> {
        val groupById = analysis.dialogueGroups.associateBy { it.groupId }
        return analysis.readingOrder
            .sortedBy { it.dialogueOrder }
            .mapNotNull { entry ->
                val group: DialogueGroup = groupById[entry.dialogueGroupId] ?: return@mapNotNull null
                val text = group.combinedJapaneseText.trim()
                if (text.isEmpty()) {
                    null
                } else {
                    DialogueInput(
                        id = group.groupId,
                        text = text,
                        readingOrder = entry.dialogueOrder
                    )
                }
            }
    }

    private fun refreshBubbleAssociations(
        regions: List<DetectedOcrRegion>,
        bubbles: List<SpeechBubbleCandidate>
    ): List<SpeechBubbleCandidate> {
        val byBubble = regions.filter { it.associatedBubbleId != null }.groupBy { it.associatedBubbleId!! }
        return bubbles.map { bubble ->
            val linked = byBubble[bubble.bubbleId].orEmpty()
            val aggStatus = when {
                linked.isEmpty() -> AssociationStatus.UNASSIGNED
                linked.any { it.associationStatus == AssociationStatus.NEEDS_REVIEW } -> AssociationStatus.NEEDS_REVIEW
                linked.all { it.associationStatus == AssociationStatus.CONFIRMED } -> AssociationStatus.CONFIRMED
                else -> AssociationStatus.POSSIBLE
            }
            bubble.copy(
                associatedRegionIds = linked.map { it.regionId },
                associationStatus = aggStatus
            )
        }
    }

    private fun elapsedMsSince(startNs: Long): Long =
        ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
}
