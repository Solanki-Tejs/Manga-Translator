package com.example.mangatranslator.engine.page

import com.example.mangatranslator.domain.model.BubbleType
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.OcrTextOrientation
import com.example.mangatranslator.domain.model.TextClassification
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SpeechBubbleDetectorTest {

    private fun blankWhiteGrid(
        width: Int = 400,
        height: Int = 600,
        sourceWidth: Int = 800,
        sourceHeight: Int = 1200
    ): Pair<IntArray, Array<IntArray>> {
        val lum = IntArray(width * height) { 255 }
        return lum to arrayOf(intArrayOf(width, height, sourceWidth, sourceHeight))
    }

    private fun drawCircleOutline(
        lum: IntArray,
        w: Int,
        cx: Int,
        cy: Int,
        rx: Int,
        ry: Int,
        thickness: Int = 2,
        color: Int = 10
    ) {
        for (y in (cy - ry - thickness)..(cy + ry + thickness)) {
            for (x in (cx - rx - thickness)..(cx + rx + thickness)) {
                if (x !in 0 until w || y * w + x !in lum.indices) continue
                val nx = (x - cx).toFloat() / rx.toFloat()
                val ny = (y - cy).toFloat() / ry.toFloat()
                val distSq = nx * nx + ny * ny
                if (distSq in 0.86f..1.16f) {
                    lum[y * w + x] = color
                }
            }
        }
    }

    private fun drawRectOutline(
        lum: IntArray,
        w: Int,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        thickness: Int = 2,
        color: Int = 10
    ) {
        for (y in y0..y1) {
            for (x in x0..x1) {
                if (x !in 0 until w || y * w + x !in lum.indices) continue
                val onBorder = x - x0 < thickness || x1 - x < thickness || y - y0 < thickness || y1 - y < thickness
                if (onBorder) {
                    lum[y * w + x] = color
                }
            }
        }
    }

    @Test
    fun detectsRoundOvalNarrationAdjacentAndRejectsLargeUnenclosedRegions() = runTest {
        val (lum, dims) = blankWhiteGrid(width = 400, height = 600, sourceWidth = 800, sourceHeight = 1200)
        val w = dims[0][0]
        val h = dims[0][1]

        // 1. Round bubble centered at (90, 90)
        drawCircleOutline(lum, w, cx = 90, cy = 90, rx = 50, ry = 50)
        // Put fake text strokes inside the round bubble to verify hole-filling handles internal ink
        drawRectOutline(lum, w, 82, 70, 98, 110, thickness = 1, color = 15)

        // 2. Oval bubble at (260, 95)
        drawCircleOutline(lum, w, cx = 260, cy = 95, rx = 70, ry = 40)

        // 3. Rectangular narration box at (40..180, 200..280)
        drawRectOutline(lum, w, x0 = 40, y0 = 200, x1 = 180, y1 = 280)

        // 4. Two adjacent round bubbles separated by a thin 4px wall at (230, 240) and (334, 240)
        drawCircleOutline(lum, w, cx = 232, cy = 240, rx = 44, ry = 44)
        drawCircleOutline(lum, w, cx = 332, cy = 240, rx = 44, ry = 44)

        // 5. Borderless text strokes outside any bubble at bottom left (40..130, 420..480)
        drawRectOutline(lum, w, 60, 430, 72, 460, thickness = 1, color = 15)
        drawRectOutline(lum, w, 82, 430, 94, 460, thickness = 1, color = 15)

        val grid = PageImageAnalyzer.fromLuminance(
            sourceWidth = 800,
            sourceHeight = 1200,
            gridWidth = w,
            gridHeight = h,
            luminance = lum
        )
        val bubbles = SpeechBubbleDetector().detect(grid)

        // Expect exactly the 5 real enclosed bubbles and NO giant white background false positive
        assertEquals("Expected 5 bubbles, got: ${bubbles.map { it.bubbleType to it.boundingBox }}", 5, bubbles.size)
        assertTrue(bubbles.all { it.detectionConfidence == null })
        assertTrue(bubbles.all { it.geometryMetrics.enclosureRatio >= 0.58f })

        // Verify exact 2x coordinate mapping to original source dimensions (800x1200)
        val round = bubbles.first { it.boundingBox.left < 160f && it.boundingBox.top < 150f }
        assertEquals(BubbleType.ROUND, round.bubbleType)
        assertTrue(round.boundingBox.right <= 300f && round.boundingBox.bottom <= 300f)

        val oval = bubbles.first { it.boundingBox.left > 350f && it.boundingBox.top < 200f }
        assertEquals(BubbleType.OVAL, oval.bubbleType)

        val narration = bubbles.first { it.bubbleType == BubbleType.RECTANGULAR_NARRATION }
        assertTrue(abs(narration.boundingBox.left - 80f) < 16f)
        assertTrue(abs(narration.boundingBox.right - 360f) < 16f)

        // Two adjacent bubbles remain 2 separate candidates
        val rightMid = bubbles.filter { it.boundingBox.top in 350f..550f && it.boundingBox.left > 340f }
        assertEquals(2, rightMid.size)
    }

    @Test
    fun detectsDarkSpeechBubbleWithBrightTextStrokesInsideAndHandlesIrregularShape() = runTest {
        val (lum, dims) = blankWhiteGrid(width = 360, height = 480, sourceWidth = 720, sourceHeight = 960)
        val w = dims[0][0]
        val h = dims[0][1]

        // Dark filled speech bubble at (40..170, 50..180)
        for (y in 50..180) {
            for (x in 40..170) {
                val nx = (x - 105).toFloat() / 65f
                val ny = (y - 115).toFloat() / 65f
                if (nx * nx + ny * ny <= 1f) {
                    lum[y * w + x] = 15
                }
            }
        }
        // Bright white text strokes inside the dark bubble
        for (y in 80..145) {
            for (x in 95..112) {
                if ((y % 12) < 5 || x in 101..105) {
                    lum[y * w + x] = 245
                }
            }
        }

        // Jagged/irregular star-like light bubble at center (265, 310) with continuous polygon segments
        val vertices = 16
        val pts = (0 until vertices).map { i ->
            val angle = (2.0 * Math.PI * i) / vertices
            val r = if (i % 2 == 0) 64.0 else 40.0
            (265 + (r * Math.cos(angle)).toInt()) to (310 + (r * Math.sin(angle)).toInt())
        }
        for (i in 0 until vertices) {
            val (x0, y0) = pts[i]
            val (x1, y1) = pts[(i + 1) % vertices]
            val steps = kotlin.math.max(abs(x1 - x0), abs(y1 - y0)).coerceAtLeast(1) * 2
            for (s in 0..steps) {
                val x = x0 + ((x1 - x0) * s) / steps
                val y = y0 + ((y1 - y0) * s) / steps
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val px = x + dx
                        val py = y + dy
                        if (px in 0 until w && py in 0 until h) {
                            lum[py * w + px] = 10
                        }
                    }
                }
            }
        }

        val grid = PageImageAnalyzer.fromLuminance(720, 960, w, h, lum)
        val bubbles = SpeechBubbleDetector().detect(grid)

        assertTrue(bubbles.any { it.bubbleType == BubbleType.DARK_BUBBLE })
        assertTrue(bubbles.any { it.bubbleType != BubbleType.DARK_BUBBLE && it.boundingBox.left >= 360f })
        assertNull(bubbles.first().detectionConfidence)
    }

    @Test
    fun textClassificationHeuristicsDistinguishesSfxSignAndDialogue() {
        val sfx = TextClassificationHeuristics.classify(
            text = "ドゴォォ",
            boundingBox = OcrBoundingBox(50f, 50f, 280f, 160f),
            orientation = OcrTextOrientation.HORIZONTAL,
            pageWidth = 800,
            pageHeight = 1200
        )
        assertEquals(TextClassification.SOUND_EFFECT, sfx)

        val dialogue = TextClassificationHeuristics.classify(
            text = "何をしているんだ？",
            boundingBox = OcrBoundingBox(100f, 100f, 160f, 340f),
            orientation = OcrTextOrientation.VERTICAL,
            pageWidth = 800,
            pageHeight = 1200
        )
        assertEquals(TextClassification.DIALOGUE, dialogue)
    }
}
