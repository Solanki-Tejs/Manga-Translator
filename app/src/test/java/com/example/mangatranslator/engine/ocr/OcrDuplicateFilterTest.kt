package com.example.mangatranslator.engine.ocr

import com.example.mangatranslator.domain.model.DuplicateRemovalReason
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.OcrResult
import com.example.mangatranslator.domain.model.OcrTextOrientation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests covering all 12 duplicate/nested/overlapping detection scenarios and crop padding
 * guarantees required for MangaTranslator OCR deduplication.
 */
class OcrDuplicateFilterTest {

    @Test
    fun scenario01_twoIdenticalDetections_removesOnePreAndPostRecognition() {
        val box = OcrBoundingBox(100f, 200f, 142f, 410f)
        val pre = OcrDuplicateFilter.filterPreRecognition(
            listOf(
                DetectedTextBox(box, score = 0.88f),
                DetectedTextBox(box, score = 0.94f)
            )
        )
        assertEquals(1, pre.keptBoxes.size)
        assertEquals(0.94f, pre.keptBoxes.first().score, 0.001f)
        assertEquals(1, pre.removedRecords.size)
        assertEquals(
            DuplicateRemovalReason.EXACT_OR_SHIFTED_DUPLICATE,
            pre.removedRecords.first().reason
        )

        val post = OcrDuplicateFilter.filterPostRecognition(
            listOf(
                OcrResult("そろそろ帰ろう", box, OcrTextOrientation.VERTICAL, 0.95f),
                OcrResult("そろそろ帰ろう", box, OcrTextOrientation.VERTICAL, 0.91f)
            )
        )
        assertEquals(1, post.keptResults.size)
        assertEquals("そろそろ帰ろう", post.keptResults.first().text)
    }

    @Test
    fun scenario02_smallerBoxInsideSingleColumn_removesNestedFragment() {
        val fullColumn = OcrBoundingBox(120f, 100f, 162f, 320f)
        val nestedPart = OcrBoundingBox(122f, 105f, 158f, 195f)

        val pre = OcrDuplicateFilter.filterPreRecognition(
            listOf(
                DetectedTextBox(fullColumn, 0.92f),
                DetectedTextBox(nestedPart, 0.89f)
            )
        )
        assertEquals(1, pre.keptBoxes.size)
        assertEquals(fullColumn, pre.keptBoxes.first().boundingBox)
        assertEquals(DuplicateRemovalReason.NESTED_REDUNDANT_FRAGMENT, pre.removedRecords.first().reason)

        val post = OcrDuplicateFilter.filterPostRecognition(
            listOf(
                OcrResult("ぜんぜんおれはまだ許してない", fullColumn, OcrTextOrientation.VERTICAL, 0.96f),
                OcrResult("ぜんぜん", nestedPart, OcrTextOrientation.VERTICAL, 0.99f)
            )
        )
        assertEquals(1, post.keptResults.size)
        assertEquals("ぜんぜんおれはまだ許してない", post.keptResults.first().text)
    }

    @Test
    fun scenario03_twoOverlappingVerticalColumns_preservesBothColumns() {
        val rightCol = OcrBoundingBox(132f, 100f, 174f, 310f)
        val leftCol = OcrBoundingBox(100f, 104f, 144f, 312f) // 12px horizontal overlap (~29% of col width)

        val pre = OcrDuplicateFilter.filterPreRecognition(
            listOf(
                DetectedTextBox(leftCol, 0.90f),
                DetectedTextBox(rightCol, 0.91f)
            )
        )
        assertEquals(2, pre.keptBoxes.size)

        val post = OcrDuplicateFilter.filterPostRecognition(
            listOf(
                OcrResult("さみしくなって", leftCol, OcrTextOrientation.VERTICAL, 0.92f),
                OcrResult("きたんじゃない?", rightCol, OcrTextOrientation.VERTICAL, 0.94f)
            )
        )
        assertEquals(2, post.keptResults.size)
        assertEquals(setOf("さみしくなって", "きたんじゃない?"), post.keptResults.map { it.text }.toSet())
    }

    @Test
    fun scenario04_multipleSeparateColumnsInsideOneBubble_preservesAllColumns() {
        // Right-to-left 4 columns inside one manga bubble with slight realistic DBNet overlap
        val col1 = OcrBoundingBox(648f, 1270f, 688f, 1370f)
        val col2 = OcrBoundingBox(617f, 1265f, 661f, 1426f)
        val col3 = OcrBoundingBox(568f, 1261f, 624f, 1432f)
        val col4 = OcrBoundingBox(546f, 1264f, 587f, 1427f)

        val pre = OcrDuplicateFilter.filterPreRecognition(
            listOf(col1, col2, col3, col4).map { DetectedTextBox(it, 0.9f) }
        )
        assertEquals(4, pre.keptBoxes.size)

        val results = listOf(
            OcrResult("男には", col1, OcrTextOrientation.VERTICAL, 0.99f),
            OcrResult("やらなきゃ", col2, OcrTextOrientation.VERTICAL, 0.99f),
            OcrResult("いけねェ時が", col3, OcrTextOrientation.VERTICAL, 0.99f),
            OcrResult("あるんだ!!", col4, OcrTextOrientation.VERTICAL, 0.99f)
        )
        val post = OcrDuplicateFilter.filterPostRecognition(results)
        assertEquals(4, post.keptResults.size)
        // Right-to-left reading order remains intact
        val rtlOrdered = post.keptResults.sortedByDescending { it.boundingBox?.right ?: 0f }
        assertEquals(
            listOf("男には", "やらなきゃ", "いけねェ時が", "あるんだ!!"),
            rtlOrdered.map { it.text }
        )
    }

    @Test
    fun scenario05_smallPunctuationNextToDialogue_preservesPunctuation() {
        val dialogue = OcrBoundingBox(400f, 100f, 442f, 260f)
        val punctuation = OcrBoundingBox(396f, 264f, 434f, 294f)

        val post = OcrDuplicateFilter.filterPostRecognition(
            listOf(
                OcrResult("本当なのか", dialogue, OcrTextOrientation.VERTICAL, 0.96f),
                OcrResult("！？", punctuation, OcrTextOrientation.VERTICAL, 0.91f)
            )
        )
        assertEquals(2, post.keptResults.size)
        assertTrue(post.keptResults.any { it.text == "！？" })
    }

    @Test
    fun scenario06_soundEffectsOverlappingNearbyDialogue_preservesBoth() {
        val sfx = OcrBoundingBox(590f, 1140f, 750f, 1200f)
        val dialogue = OcrBoundingBox(575f, 1030f, 622f, 1165f)

        val pre = OcrDuplicateFilter.filterPreRecognition(
            listOf(DetectedTextBox(sfx, 0.85f), DetectedTextBox(dialogue, 0.93f))
        )
        assertEquals(2, pre.keptBoxes.size)

        val post = OcrDuplicateFilter.filterPostRecognition(
            listOf(
                OcrResult("ゴゴゴ", sfx, OcrTextOrientation.HORIZONTAL, 0.88f),
                OcrResult("やめろってば", dialogue, OcrTextOrientation.VERTICAL, 0.95f)
            )
        )
        assertEquals(2, post.keptResults.size)
    }

    @Test
    fun scenario07_twoAdjacentSpeechBubbles_preservesBoth() {
        val bubble1 = OcrBoundingBox(760f, 840f, 800f, 1040f)
        val bubble2 = OcrBoundingBox(520f, 840f, 560f, 1040f)

        val post = OcrDuplicateFilter.filterPostRecognition(
            listOf(
                OcrResult("おれは行く", bubble1, OcrTextOrientation.VERTICAL, 0.97f),
                OcrResult("待ってよ", bubble2, OcrTextOrientation.VERTICAL, 0.98f)
            )
        )
        assertEquals(2, post.keptResults.size)
    }

    @Test
    fun scenario08_largeCropSpanningTwoSeparateColumns_keepsColumnsDropsSpanningContainer() {
        val megaContainer = OcrBoundingBox(520f, 400f, 650f, 620f)
        val colRight = OcrBoundingBox(600f, 410f, 642f, 610f)
        val colLeft = OcrBoundingBox(528f, 410f, 572f, 610f)

        // Pre-recognition intentionally preserves both container & columns for multi-column resolution
        val pre = OcrDuplicateFilter.filterPreRecognition(
            listOf(
                DetectedTextBox(megaContainer, 0.88f),
                DetectedTextBox(colRight, 0.92f),
                DetectedTextBox(colLeft, 0.91f)
            )
        )
        assertEquals(3, pre.keptBoxes.size)

        // Post-recognition sees colRight + colLeft already cover megaContainer's text cleanly
        val post = OcrDuplicateFilter.filterPostRecognition(
            listOf(
                OcrResult("今日はいい天気ですね", megaContainer, OcrTextOrientation.VERTICAL, 0.94f),
                OcrResult("今日はいい", colRight, OcrTextOrientation.VERTICAL, 0.98f),
                OcrResult("天気ですね", colLeft, OcrTextOrientation.VERTICAL, 0.97f)
            )
        )
        assertEquals(2, post.keptResults.size)
        assertEquals(listOf("今日はいい", "天気ですね"), post.keptResults.map { it.text })
        assertEquals(1, post.removedRecords.size)
        assertEquals(
            DuplicateRemovalReason.OVERSIZED_SPANNING_CONTAINER,
            post.removedRecords.first().reason
        )
    }

    @Test
    fun scenario08b_megaBoxCoveringMissingLinesRetainsMegaAndDropsIncompleteShards() {
        val megaContainer = OcrBoundingBox(525f, 394f, 666f, 581f)
        val shard1 = OcrBoundingBox(619f, 428f, 646f, 481f)
        val shard2 = OcrBoundingBox(553f, 482f, 590f, 561f)

        // Middle segment "達が航海に出て" is present ONLY in megaContainer -> must keep megaContainer!
        val post = OcrDuplicateFilter.filterPostRecognition(
            listOf(
                OcrResult("もう船長さん達が航海に出て長いわね", megaContainer, OcrTextOrientation.VERTICAL, 0.99f),
                OcrResult("もう", shard1, OcrTextOrientation.VERTICAL, 0.99f),
                OcrResult("長いわね", shard2, OcrTextOrientation.VERTICAL, 0.99f)
            )
        )
        assertEquals(1, post.keptResults.size)
        assertEquals("もう船長さん達が航海に出て長いわね", post.keptResults.first().text)
    }

    @Test
    fun scenario09_partialOverlapBetweenLegitimateNeighbors_preservesBoth() {
        val colA = OcrBoundingBox(336f, 1604f, 392f, 1726f)
        val colB = OcrBoundingBox(378f, 1613f, 415f, 1686f) // ~37% width overlap on adjacent column

        val post = OcrDuplicateFilter.filterPostRecognition(
            listOf(
                OcrResult("だめだ", colA, OcrTextOrientation.VERTICAL, 0.99f),
                OcrResult("うん", colB, OcrTextOrientation.VERTICAL, 0.99f)
            )
        )
        assertEquals(2, post.keptResults.size)
    }

    @Test
    fun scenario10_slightlyShiftedDuplicateDetections_removesDuplicatePreservingCoords() {
        val boxA = OcrBoundingBox(100f, 200f, 142f, 400f)
        val boxB = OcrBoundingBox(105f, 204f, 146f, 403f) // shifted by ~4-5px

        val pre = OcrDuplicateFilter.filterPreRecognition(
            listOf(DetectedTextBox(boxA, 0.93f), DetectedTextBox(boxB, 0.87f))
        )
        assertEquals(1, pre.keptBoxes.size)
        assertEquals(boxA, pre.keptBoxes.first().boundingBox)

        val post = OcrDuplicateFilter.filterPostRecognition(
            listOf(
                OcrResult("行こう", boxA, OcrTextOrientation.VERTICAL, 0.94f),
                OcrResult("行こう", boxB, OcrTextOrientation.VERTICAL, 0.90f)
            )
        )
        assertEquals(1, post.keptResults.size)
        assertEquals(boxA, post.keptResults.first().boundingBox)
    }

    @Test
    fun scenario11_legitimateSmallCharacterInsideLargerDialogueArea_preservesBoth() {
        val broadArea = OcrBoundingBox(100f, 100f, 250f, 310f)
        val smallChar = OcrBoundingBox(112f, 250f, 148f, 286f) // separate standalone small character inside corner

        val pre = OcrDuplicateFilter.filterPreRecognition(
            listOf(DetectedTextBox(broadArea, 0.90f), DetectedTextBox(smallChar, 0.91f))
        )
        assertEquals(2, pre.keptBoxes.size)

        val post = OcrDuplicateFilter.filterPostRecognition(
            listOf(
                OcrResult("今日はもう遅いよ", broadArea, OcrTextOrientation.VERTICAL, 0.95f),
                OcrResult("完", smallChar, OcrTextOrientation.UNKNOWN, 0.92f)
            )
        )
        assertEquals(2, post.keptResults.size)
        assertTrue(post.keptResults.any { it.text == "完" })
    }

    @Test
    fun scenario12_repeatedJapaneseWordsInDifferentLocations_preservesBoth() {
        val firstLoc = OcrBoundingBox(80f, 120f, 120f, 260f)
        val secondLoc = OcrBoundingBox(620f, 920f, 660f, 1060f)

        val post = OcrDuplicateFilter.filterPostRecognition(
            listOf(
                OcrResult("そうなのか", firstLoc, OcrTextOrientation.VERTICAL, 0.98f),
                OcrResult("そうなのか", secondLoc, OcrTextOrientation.VERTICAL, 0.97f)
            )
        )
        assertEquals(2, post.keptResults.size)
        assertEquals(0, post.removedRecords.size)
    }

    @Test
    fun cropPaddingStaysConservativeAndBoundsSafe() {
        val tallBox = OcrBoundingBox(100f, 10f, 140f, 250f)
        val padded = OcrBitmapUtils.padCropBox(tallBox, imageWidth = 945, imageHeight = 2048)

        // Vertical height is 240px; conservative padding must cap at 6px instead of swelling by 8% (~19px)
        assertEquals(2f, tallBox.left - padded.left, 0.01f)
        assertEquals(6f, tallBox.top - padded.top, 0.01f)
        assertEquals(2f, padded.right - tallBox.right, 0.01f)
        assertEquals(6f, padded.bottom - tallBox.bottom, 0.01f)
    }
}
