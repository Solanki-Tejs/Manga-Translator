package com.example.mangatranslator.engine.page

import com.example.mangatranslator.domain.model.AssociationStatus
import com.example.mangatranslator.domain.model.BubbleGeometryMetrics
import com.example.mangatranslator.domain.model.BubbleType
import com.example.mangatranslator.domain.model.DetectedOcrRegion
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.OcrTextOrientation
import com.example.mangatranslator.domain.model.SpeechBubbleCandidate
import com.example.mangatranslator.domain.model.TextClassification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextToBubbleAssociatorAndGrouperTest {

    private fun bubble(id: String, left: Float, top: Float, right: Float, bottom: Float, type: BubbleType = BubbleType.OVAL) =
        SpeechBubbleCandidate(
            bubbleId = id,
            boundingBox = OcrBoundingBox(left, top, right, bottom),
            bubbleType = type,
            detectionConfidence = null,
            geometryMetrics = BubbleGeometryMetrics(0.90f, 0.78f, 0.78f, 1.0f, 0.05f)
        )

    private fun region(
        id: String,
        text: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        orientation: OcrTextOrientation = OcrTextOrientation.VERTICAL
    ) = DetectedOcrRegion(
        regionId = id,
        text = text,
        boundingBox = OcrBoundingBox(left, top, right, bottom),
        orientation = orientation,
        ocrConfidence = 0.96f,
        classification = TextClassification.DIALOGUE
    )

    @Test
    fun associatesInsideBoundaryAmbiguousAndUnassignedCorrectly() {
        val bubbles = listOf(
            bubble("bbl_1", 500f, 100f, 700f, 340f),
            bubble("bbl_2", 120f, 100f, 320f, 340f),
            // Two overlapping adjacent bubbles straddling a region in the middle
            bubble("bbl_3", 400f, 450f, 540f, 650f),
            bubble("bbl_4", 470f, 450f, 620f, 650f)
        )
        val regions = listOf(
            // Two vertical columns cleanly inside bbl_1
            region("reg_1", "何をしている", 615f, 130f, 655f, 300f),
            region("reg_2", "んだ？", 545f, 130f, 585f, 250f),
            // Slightly extending out of bbl_2 edge -> POSSIBLE
            region("reg_3", "いや、別に……", 265f, 140f, 360f, 280f),
            // Straddling bbl_3 and bbl_4 equally -> NEEDS_REVIEW (not forced)
            region("reg_4", "待って", 480f, 480f, 530f, 610f),
            // Outside all bubbles -> UNASSIGNED
            region("reg_5", "ドゴォォ", 60f, 760f, 260f, 880f, OcrTextOrientation.HORIZONTAL)
        )

        val assoc = TextToBubbleAssociator().associate(regions, bubbles)

        val byId = assoc.regions.associateBy { it.regionId }
        assertEquals("bbl_1", byId["reg_1"]?.associatedBubbleId)
        assertEquals(AssociationStatus.CONFIRMED, byId["reg_1"]?.associationStatus)
        assertEquals("bbl_1", byId["reg_2"]?.associatedBubbleId)
        assertEquals(AssociationStatus.CONFIRMED, byId["reg_2"]?.associationStatus)

        assertEquals("bbl_2", byId["reg_3"]?.associatedBubbleId)
        assertEquals(AssociationStatus.POSSIBLE, byId["reg_3"]?.associationStatus)

        assertNull(byId["reg_4"]?.associatedBubbleId)
        assertEquals(AssociationStatus.NEEDS_REVIEW, byId["reg_4"]?.associationStatus)

        assertNull(byId["reg_5"]?.associatedBubbleId)
        assertEquals(AssociationStatus.UNASSIGNED, byId["reg_5"]?.associationStatus)

        // Grouping combines reg_1 + reg_2 in RTL column order inside bbl_1, without merging bbl_2 or orphans
        val grouper = DialogueGrouper()
        val groups = grouper.group(assoc.regions, assoc.bubbles)
        assertEquals(4, groups.size)

        val b1Group = groups.first { it.associatedBubbleId == "bbl_1" }
        assertEquals(listOf("reg_1", "reg_2"), b1Group.orderedRegionIds)
        assertEquals("何をしているんだ？", b1Group.combinedJapaneseText)
        assertEquals(AssociationStatus.CONFIRMED, b1Group.associationStatus)

        val b2Group = groups.first { it.associatedBubbleId == "bbl_2" }
        assertEquals(listOf("reg_3"), b2Group.orderedRegionIds)

        val orphanSfx = groups.first { it.orderedRegionIds == listOf("reg_5") }
        assertEquals(AssociationStatus.UNASSIGNED, orphanSfx.associationStatus)
    }

    @Test
    fun mergeAndSplitGroupsPreserveOriginalRegionIdsAndUpdateTexts() {
        val r1 = region("reg_1", "おはよう", 600f, 120f, 640f, 260f)
        val r2 = region("reg_2", "ござい", 540f, 120f, 580f, 260f)
        val r3 = region("reg_3", "ます！", 480f, 120f, 520f, 220f)
        val regions = listOf(
            r1.copy(associatedBubbleId = "bbl_1", associationStatus = AssociationStatus.CONFIRMED),
            r2.copy(associatedBubbleId = "bbl_1", associationStatus = AssociationStatus.CONFIRMED),
            r3.copy(associatedBubbleId = null, associationStatus = AssociationStatus.UNASSIGNED)
        )
        val bubbles = listOf(bubble("bbl_1", 520f, 100f, 660f, 300f))

        val grouper = DialogueGrouper()
        val initial = grouper.group(regions, bubbles)
        assertEquals(2, initial.size)

        val merged = grouper.mergeGroups(initial.map { it.groupId }, initial, regions)
        assertEquals(1, merged.size)
        assertEquals(listOf("reg_1", "reg_2", "reg_3"), merged.first().orderedRegionIds)
        assertEquals("おはようございます！", merged.first().combinedJapaneseText)

        val split = grouper.splitGroup(merged.first().groupId, merged, regions)
        assertEquals(3, split.size)
        assertTrue(split.all { it.orderedRegionIds.size == 1 })
        assertEquals(listOf("おはよう", "ござい", "ます！"), split.map { it.combinedJapaneseText })
    }
}
