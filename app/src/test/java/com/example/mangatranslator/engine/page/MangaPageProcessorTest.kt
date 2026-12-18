package com.example.mangatranslator.engine.page

import com.example.mangatranslator.domain.model.AssociationStatus
import com.example.mangatranslator.domain.model.BubbleType
import com.example.mangatranslator.domain.model.DetectedOcrRegion
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.OcrTextOrientation
import com.example.mangatranslator.domain.model.TextClassification
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MangaPageProcessorTest {

    private fun drawBoxOutline(lum: IntArray, w: Int, x0: Int, y0: Int, x1: Int, y1: Int) {
        for (y in y0..y1) {
            for (x in x0..x1) {
                val onBorder = x - x0 < 2 || x1 - x < 2 || y - y0 < 2 || y1 - y < 2
                if (onBorder) lum[y * w + x] = 15
            }
        }
    }

    @Test
    fun incrementalEditsPreserveOriginalOcrUpdateGroupsAndProduceOrderedTranslationInputs() = runTest {
        val w = 360
        val h = 480
        val lum = IntArray(w * h) { 255 }
        // Right bubble in top area
        drawBoxOutline(lum, w, 200, 40, 320, 180)
        // Left bubble in top area
        drawBoxOutline(lum, w, 40, 40, 160, 180)
        // Panel separator bar content in bottom half
        for (y in 260..420) for (x in 120..240) lum[y * w + x] = 40

        val grid = PageImageAnalyzer.fromLuminance(720, 960, w, h, lum)
        val regions = listOf(
            DetectedOcrRegion("reg_1", "何をしている", OcrBoundingBox(540f, 100f, 610f, 320f), OcrTextOrientation.VERTICAL, 0.98f, TextClassification.DIALOGUE),
            DetectedOcrRegion("reg_2", "んだ？", OcrBoundingBox(430f, 100f, 500f, 260f), OcrTextOrientation.VERTICAL, 0.95f, TextClassification.DIALOGUE),
            DetectedOcrRegion("reg_3", "いや、別に……", OcrBoundingBox(120f, 110f, 240f, 320f), OcrTextOrientation.VERTICAL, 0.93f, TextClassification.DIALOGUE),
            DetectedOcrRegion("reg_4", "ドゴォ", OcrBoundingBox(50f, 700f, 180f, 800f), OcrTextOrientation.HORIZONTAL, 0.90f, TextClassification.SOUND_EFFECT)
        )

        val processor = MangaPageProcessor(
            textDetector = null,
            defaultDispatcher = UnconfinedTestDispatcher(testScheduler)
        )
        val initial = processor.analyzeGridAndRegions(grid, regions, OcrEngineType.PADDLE_OCR).getOrThrow()

        assertEquals(4, initial.originalOcrRegions.size)
        assertEquals(2, initial.bubbleCandidates.size)
        assertTrue(initial.bubbleCandidates.all { it.bubbleType == BubbleType.RECTANGULAR_NARRATION })
        assertEquals(3, initial.dialogueGroups.size)

        // Ordered inputs preserve right-to-left manga order and group IDs
        val inputs = processor.toOrderedDialogueInputs(initial)
        assertEquals(3, inputs.size)
        assertEquals("何をしているんだ？", inputs[0].text)
        assertEquals("いや、別に……", inputs[1].text)
        assertEquals("ドゴォ", inputs[2].text)

        // 1. Edit OCR text incrementally -> originalOcrRegions remains immutable!
        val afterTextEdit = processor.updateRegionText(initial, "reg_3", "いや、何でもない")
        assertEquals("いや、別に……", afterTextEdit.originalOcrRegions.first { it.regionId == "reg_3" }.text)
        assertEquals("いや、何でもない", afterTextEdit.workingRegions.first { it.regionId == "reg_3" }.text)
        assertEquals(
            "いや、何でもない",
            afterTextEdit.dialogueGroups.first { "reg_3" in it.orderedRegionIds }.combinedJapaneseText
        )

        // 2. Reclassify without rerunning OCR
        val afterClassEdit = processor.updateRegionClassification(afterTextEdit, "reg_4", TextClassification.OTHER)
        assertEquals(
            TextClassification.OTHER,
            afterClassEdit.dialogueGroups.first { "reg_4" in it.orderedRegionIds }.classification
        )

        // 3. Split multi-region group and merge back
        val multiGroup = afterClassEdit.dialogueGroups.first { it.orderedRegionIds.size == 2 }
        val afterSplit = processor.splitDialogueGroup(afterClassEdit, multiGroup.groupId)
        assertEquals(4, afterSplit.dialogueGroups.size)
        assertEquals(4, afterSplit.readingOrder.size)

        val splitIds = afterSplit.dialogueGroups
            .filter { "reg_1" in it.orderedRegionIds || "reg_2" in it.orderedRegionIds }
            .map { it.groupId }
        val afterMerge = processor.mergeDialogueGroups(afterSplit, splitIds)
        assertEquals(3, afterMerge.dialogueGroups.size)

        // 4. Move reading order
        val lastGroupId = afterMerge.readingOrder.last().dialogueGroupId
        val afterMove = processor.moveReadingOrder(afterMerge, lastGroupId, -1)
        assertEquals(lastGroupId, afterMove.readingOrder[1].dialogueGroupId)
        assertFalse(afterMove.isSavedInSession)

        // 5. Reassign region to bubble & reset back to original OCR snapshot
        val leftBubbleId = afterMove.bubbleCandidates.first { it.boundingBox.left < 300f }.bubbleId
        val afterReassign = processor.assignRegionToBubble(afterMove, "reg_4", leftBubbleId)
        assertEquals(AssociationStatus.CONFIRMED, afterReassign.workingRegions.first { it.regionId == "reg_4" }.associationStatus)

        val reset = processor.resetToOriginalOcr(afterReassign)
        assertEquals("いや、別に……", reset.workingRegions.first { it.regionId == "reg_3" }.text)
        assertEquals(AssociationStatus.UNASSIGNED, reset.workingRegions.first { it.regionId == "reg_4" }.associationStatus)
    }
}
