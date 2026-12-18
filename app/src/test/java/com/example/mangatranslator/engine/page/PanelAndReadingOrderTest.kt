package com.example.mangatranslator.engine.page

import com.example.mangatranslator.domain.model.AssociationStatus
import com.example.mangatranslator.domain.model.DialogueGroup
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.TextClassification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelAndReadingOrderTest {

    private fun filledInkRect(lum: IntArray, w: Int, x0: Int, y0: Int, x1: Int, y1: Int) {
        for (y in y0..y1) {
            for (x in x0..x1) {
                lum[y * w + x] = 20
            }
        }
    }

    private fun group(id: String, text: String, left: Float, top: Float, right: Float, bottom: Float) =
        DialogueGroup(
            groupId = id,
            associatedBubbleId = null,
            orderedRegionIds = listOf("r_$id"),
            combinedJapaneseText = text,
            associationStatus = AssociationStatus.CONFIRMED,
            reviewStatus = AssociationStatus.CONFIRMED,
            classification = TextClassification.DIALOGUE,
            boundingBox = OcrBoundingBox(left, top, right, bottom)
        )

    @Test
    fun panelDetectorOrdersThreePanelJapanesePageTopThenRightToLeft() {
        val w = 400
        val h = 600
        val lum = IntArray(w * h) { 255 }

        // Top-Right panel: (210..385, 16..285)
        filledInkRect(lum, w, 240, 60, 350, 240)
        // Top-Left panel: (15..190, 16..285)
        filledInkRect(lum, w, 40, 60, 150, 240)
        // Bottom full-width panel: (15..385, 315..584)
        filledInkRect(lum, w, 80, 360, 320, 530)

        val grid = PageImageAnalyzer.fromLuminance(800, 1200, w, h, lum)
        val panelRes = PanelDetector().detect(grid)

        assertFalse(panelRes.hasUncertainPanels)
        assertEquals(3, panelRes.panels.size)

        // Expected Japanese manga panel order: 1=Top-Right, 2=Top-Left, 3=Bottom
        val p1 = panelRes.panels[0]
        val p2 = panelRes.panels[1]
        val p3 = panelRes.panels[2]
        assertTrue("Panel 1 should be top-right: $p1", p1.boundingBox.left >= 380f && p1.boundingBox.bottom <= 640f)
        assertTrue("Panel 2 should be top-left: $p2", p2.boundingBox.right <= 420f && p2.boundingBox.bottom <= 640f)
        assertTrue("Panel 3 should be bottom: $p3", p3.boundingBox.top >= 580f)

        val gTopLeft = group("g_tl", "左上のセリフ", 120f, 160f, 260f, 340f)
        val gTopRight = group("g_tr", "右上のセリフ", 540f, 160f, 680f, 340f)
        val gBottomRight = group("g_br", "下右", 560f, 740f, 680f, 920f)
        val gBottomLeft = group("g_bl", "下左", 160f, 740f, 280f, 920f)

        val orderRes = MangaReadingOrderReconstructor().reconstruct(
            groups = listOf(gTopLeft, gTopRight, gBottomLeft, gBottomRight),
            panels = panelRes.panels,
            hasUncertainPanels = panelRes.hasUncertainPanels
        )

        assertEquals(
            listOf("g_tr", "g_tl", "g_br", "g_bl"),
            orderRes.entries.map { it.dialogueGroupId }
        )
        assertFalse(orderRes.hasUncertainOrder)
    }

    @Test
    fun borderlessAndOverlappingLayoutsFlagUncertaintyWithoutForcingWrongPanels() {
        val w = 300
        val h = 450
        val lum = IntArray(w * h) { 255 }
        // Diagonal continuous splash artwork spanning across middle -> no full X/Y gutters
        for (t in 20..260) {
            for (dy in 0..80) {
                val y = (t + dy).coerceIn(0, h - 1)
                val x = (t).coerceIn(0, w - 1)
                lum[y * w + x] = 30
            }
        }
        val grid = PageImageAnalyzer.fromLuminance(600, 900, w, h, lum)
        val panelRes = PanelDetector().detect(grid)
        assertTrue(panelRes.hasUncertainPanels)

        val gRight = group("gr", "右", 420f, 120f, 520f, 280f)
        val gLeft = group("gl", "左", 80f, 130f, 180f, 290f)
        val gLower = group("gd", "下", 240f, 520f, 360f, 680f)

        val reconstructor = MangaReadingOrderReconstructor()
        val orderRes = reconstructor.reconstruct(
            groups = listOf(gLeft, gLower, gRight),
            panels = panelRes.panels,
            hasUncertainPanels = panelRes.hasUncertainPanels
        )

        assertTrue(orderRes.hasUncertainOrder)
        assertTrue(orderRes.entries.all { it.isUncertain })
        assertNull(orderRes.entries.first().panelId)
        assertEquals(listOf("gr", "gl", "gd"), orderRes.entries.map { it.dialogueGroupId })

        // Verify manual reorder helper swaps entries cleanly
        val moved = reconstructor.moveGroupOrder(orderRes.entries, orderRes.orderedGroups, "gl", -1)
        assertEquals(listOf("gl", "gr", "gd"), moved.entries.map { it.dialogueGroupId })
    }
}
