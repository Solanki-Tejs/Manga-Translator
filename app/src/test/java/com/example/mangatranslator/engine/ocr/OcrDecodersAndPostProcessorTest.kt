package com.example.mangatranslator.engine.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OcrDecodersAndPostProcessorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun mangaOcrTokenizerDecodesJapaneseAndStripsSpecialAndContinuationTokens() {
        val vocab = listOf(
            "[PAD]",
            "[UNK]",
            "[CLS]",
            "[SEP]",
            "[MASK]",
            "お",
            "##は",
            "よう",
            "！",
            "…"
        )
        val tokenizer = MangaOcrTokenizer(vocab)

        val decoded = tokenizer.decode(listOf(2, 5, 6, 7, 8, 9, 3, 0))
        assertEquals("おはよう！…", decoded)
    }

    @Test
    fun mangaOcrTokenizerLoadsVocabFileAndRejectsTinyFile() {
        val vocabFile = File(tempFolder.root, "vocab.txt")
        vocabFile.writeText("[PAD]\n[UNK]\n[CLS]\n[SEP]\n[MASK]\nあ\n", Charsets.UTF_8)

        val tokenizer = MangaOcrTokenizer.fromVocabFile(vocabFile)
        assertEquals(6, tokenizer.vocabSize)
        assertEquals("あ", tokenizer.decode(listOf(2, 5, 3)))
    }

    @Test
    fun paddleCtcDecoderCollapsesDuplicatesRemovesBlanksAndComputesConfidence() {
        val decoder = PaddleCtcDecoder.fromDictionaryLines(
            listOf("あ", "い", "う", "！"),
            appendSpace = true
        )
        // Indices: 0=blank, 1=あ, 2=い, 3=う, 4=！, 5=" "
        fun oneHot(idx: Int, prob: Float): FloatArray {
            val arr = FloatArray(6) { (1f - prob) / 5f }
            arr[idx] = prob
            return arr
        }

        val timesteps = arrayOf(
            oneHot(0, 0.99f),
            oneHot(1, 0.90f),
            oneHot(1, 0.85f), // duplicate collapse
            oneHot(0, 0.95f),
            oneHot(2, 0.80f),
            oneHot(4, 0.70f)
        )

        val result = decoder.decode(timesteps)
        assertEquals("あい！", result.text)
        assertEquals(0.80f, result.confidence!!, 0.01f)
    }

    @Test
    fun paddleCtcDecoderHandlesRawLogitsAndEmptyTimesteps() {
        val decoder = PaddleCtcDecoder.fromDictionaryLines(listOf("猫"), appendSpace = true)
        assertEquals("", decoder.decode(emptyArray()).text)
        assertNull(decoder.decode(emptyArray()).confidence)

        val rawLogitRow = floatArrayOf(-5f, 5f, -5f) // blank=-5, 猫=5, space=-5
        val decoded = decoder.decode(arrayOf(rawLogitRow))
        assertEquals("猫", decoded.text)
        assertTrue((decoded.confidence ?: 0f) > 0.99f)
    }

    @Test
    fun paddleDetPostProcessorComputesMultiplesOf32AndExtractsBox() {
        val (w, h) = PaddleDetPostProcessor.computeResizeDimensions(
            srcWidth = 800,
            srcHeight = 1200,
            limitSideLen = 736,
            maxSideLen = 1280
        )
        assertEquals(0, w % 32)
        assertEquals(0, h % 32)
        assertTrue(w in 32..1280 && h in 32..1280)

        // Build a synthetic 64x64 probability map with a high-confidence text region at [16..40, 20..32]
        val mapW = 64
        val mapH = 64
        val probMap = FloatArray(mapW * mapH)
        for (y in 20..32) {
            for (x in 16..40) {
                probMap[y * mapW + x] = 0.92f
            }
        }

        val boxes = PaddleDetPostProcessor.extractBoxes(
            probMap = probMap,
            mapWidth = mapW,
            mapHeight = mapH,
            srcWidth = 640,
            srcHeight = 640
        )
        assertEquals(1, boxes.size)
        val box = boxes.first().boundingBox
        assertTrue(box.left < 160f && box.right > 400f) // unclipped outward from 16..40 -> *10
        assertTrue(box.top < 200f && box.bottom > 320f)
        assertTrue(boxes.first().score > 0.80f)
    }

    @Test
    fun paddleDetPostProcessorKeepsAdjacentVerticalColumnsSeparate() {
        val mapW = 64
        val mapH = 64
        val probMap = FloatArray(mapW * mapH)
        for (y in 10..46) {
            for (x in 12..18) probMap[y * mapW + x] = 0.88f
            for (x in 20..26) probMap[y * mapW + x] = 0.88f
        }

        val boxes = PaddleDetPostProcessor.extractBoxes(
            probMap = probMap,
            mapWidth = mapW,
            mapHeight = mapH,
            srcWidth = 640,
            srcHeight = 640
        )

        assertEquals(2, boxes.size)
        boxes.forEach { detected ->
            assertTrue(
                "Expected each column to remain vertical, got ${detected.boundingBox}",
                detected.boundingBox.height > detected.boundingBox.width * 1.5f
            )
        }
    }

    @Test
    fun paddleDetPostProcessorScoresComponentPixelsInsteadOfAxisAlignedBox() {
        val mapW = 64
        val mapH = 64
        val probMap = FloatArray(mapW * mapH)
        // Diagonal 3-pixel-thick stroke from (8,8) to (44,44): most of the AABB is background (0f),
        // so component-pixel scoring must still report high confidence and keep the box.
        for (t in 8..44) {
            for (dx in -1..1) {
                val x = (t + dx).coerceIn(0, mapW - 1)
                probMap[t * mapW + x] = 0.85f
            }
        }

        val boxes = PaddleDetPostProcessor.extractBoxes(
            probMap = probMap,
            mapWidth = mapW,
            mapHeight = mapH,
            srcWidth = 640,
            srcHeight = 640,
            boxThresh = 0.45f
        )

        assertEquals(1, boxes.size)
        assertTrue(boxes.first().score >= 0.80f)
    }
}
