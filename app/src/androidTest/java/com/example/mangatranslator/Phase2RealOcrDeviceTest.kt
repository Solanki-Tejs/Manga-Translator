package com.example.mangatranslator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mangatranslator.core.modelmanager.AndroidModelManager
import com.example.mangatranslator.core.modelmanager.ModelArtifactSpec
import com.example.mangatranslator.core.modelmanager.ModelManifestEntry
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.engine.ocr.MangaOcrOnnxEngine
import com.example.mangatranslator.engine.ocr.OrtSessionManager
import com.example.mangatranslator.engine.ocr.PaddleOcrEngine
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class Phase2RealOcrDeviceTest {

    private fun renderHorizontalJapaneseBitmap(lines: List<String>, width: Int = 800, height: Int = 360): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        canvas.drawRoundRect(24f, 24f, width - 24f, height - 24f, 36f, 36f, borderPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 56f
        }
        var y = 130f
        for (line in lines) {
            canvas.drawText(line, 64f, y, textPaint)
            y += 90f
        }
        return bitmap
    }

    private fun renderVerticalJapaneseBubble(chars: List<String>, width: Int = 240, height: Int = 520): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        canvas.drawOval(16f, 16f, width - 16f, height - 16f, borderPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 52f
            textAlign = Paint.Align.CENTER
        }
        var y = 110f
        for (ch in chars) {
            canvas.drawText(ch, width / 2f, y, textPaint)
            y += 62f
        }
        return bitmap
    }

    @Test
    fun downloadsVerifiesAndRunsGenuineInferenceForBothOcrEngines() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as MangaTranslatorApplication
        val container = app.appContainer
        val modelManager = container.modelManager
        val statusRepo = container.modelStatusRepository
        val sessionManager = container.ortSessionManager

        // 1. Ensure PaddleOCR model is downloaded and SHA-256 verified
        if (!statusRepo.getModelStatus(ModelId.PADDLE_OCR).isInstalled) {
            val res = modelManager.downloadModel(ModelId.PADDLE_OCR)
            assertTrue("PaddleOCR download failed: ${res.exceptionOrNull()?.message}", res.isSuccess)
        }
        assertTrue(statusRepo.getModelStatus(ModelId.PADDLE_OCR).isInstalled)
        val paddleInfo = statusRepo.getModelInfo(ModelId.PADDLE_OCR)
        Log.i(TAG, "PaddleOCR installed: version=${paddleInfo.version}, size=${paddleInfo.verifiedSizeBytes}")

        // 2. Ensure Manga OCR ONNX model is downloaded and SHA-256 verified
        if (!statusRepo.getModelStatus(ModelId.MANGA_OCR_ONNX).isInstalled) {
            val res = modelManager.downloadModel(ModelId.MANGA_OCR_ONNX)
            assertTrue("MangaOCR download failed: ${res.exceptionOrNull()?.message}", res.isSuccess)
        }
        assertTrue(statusRepo.getModelStatus(ModelId.MANGA_OCR_ONNX).isInstalled)
        val mangaInfo = statusRepo.getModelInfo(ModelId.MANGA_OCR_ONNX)
        Log.i(TAG, "MangaOCR installed: version=${mangaInfo.version}, size=${mangaInfo.verifiedSizeBytes}")

        val horizontalSample = renderHorizontalJapaneseBitmap(
            listOf("おはようございます", "マンガ翻訳テスト")
        )
        val verticalSample = renderVerticalJapaneseBubble(
            listOf("日", "本", "語", "テ", "ス", "ト")
        )

        try {
            // 3. Real PaddleOCR inference
            val paddleEngine = container.ocrEngineRegistry.getEngine(com.example.mangatranslator.domain.model.OcrEngineType.PADDLE_OCR)
            val paddleResult = paddleEngine.recognize(horizontalSample)
            assertTrue("PaddleOCR recognize failed: ${paddleResult.exceptionOrNull()?.message}", paddleResult.isSuccess)
            val paddleOutput = paddleResult.getOrThrow()
            assertTrue("PaddleOCR produced empty results", paddleOutput.results.isNotEmpty())
            val paddleJoined = paddleOutput.results.joinToString(" ") { it.text }
            Log.i(
                TAG,
                "PaddleOCR horizontal: time=${paddleOutput.processingTimeMs}ms, memDelta=${paddleOutput.memoryDeltaKb}KB, regions=${paddleOutput.results.size}, text='$paddleJoined'"
            )
            paddleOutput.results.forEachIndexed { idx, r ->
                assertNotNull("PaddleOCR result #$idx must provide a boundingBox", r.boundingBox)
                assertNotNull("PaddleOCR result #$idx must provide confidence", r.confidence)
                Log.i(TAG, "  Region #$idx: text='${r.text}', conf=${r.confidence}, box=${r.boundingBox}, orient=${r.orientation}")
            }
            assertTrue("Expected Japanese characters in PaddleOCR output, got: $paddleJoined", paddleJoined.any { it in '\u3040'..'\u30FF' || it in '\u4E00'..'\u9FFF' })

            val paddleVerticalRes = paddleEngine.recognize(verticalSample)
            assertTrue("PaddleOCR vertical failed: ${paddleVerticalRes.exceptionOrNull()?.message}", paddleVerticalRes.isSuccess)
            val paddleVerticalOut = paddleVerticalRes.getOrThrow()
            val paddleVertText = paddleVerticalOut.results.joinToString("") { it.text }
            Log.i(
                TAG,
                "PaddleOCR vertical: time=${paddleVerticalOut.processingTimeMs}ms, text='$paddleVertText'"
            )

            assertTrue(sessionManager.isLoaded(ModelId.PADDLE_OCR))

            // 4. Real Manga OCR inference (and verify session manager unloads PaddleOCR!)
            val mangaEngine = container.ocrEngineRegistry.getEngine(com.example.mangatranslator.domain.model.OcrEngineType.MANGA_OCR_ONNX)
            val mangaCropHorizontal = renderHorizontalJapaneseBitmap(listOf("おはようございます"), width = 680, height = 180)
            try {
                val mangaResult = mangaEngine.recognize(mangaCropHorizontal)
                assertTrue("MangaOCR recognize failed: ${mangaResult.exceptionOrNull()?.message}", mangaResult.isSuccess)
                val mangaOutput = mangaResult.getOrThrow()
                assertTrue("MangaOCR produced empty results", mangaOutput.results.isNotEmpty())
                val mangaText = mangaOutput.results.first().text
                assertNull("MangaOCR must not fabricate boundingBox", mangaOutput.results.first().boundingBox)
                assertNotNull("MangaOCR should provide softmax confidence", mangaOutput.results.first().confidence)
                Log.i(
                    TAG,
                    "MangaOCR horizontal: time=${mangaOutput.processingTimeMs}ms, memDelta=${mangaOutput.memoryDeltaKb}KB, conf=${mangaOutput.results.first().confidence}, text='$mangaText'"
                )
                assertTrue("Expected Japanese characters in MangaOCR output, got: $mangaText", mangaText.any { it in '\u3040'..'\u30FF' || it in '\u4E00'..'\u9FFF' })

                val mangaVerticalRes = mangaEngine.recognize(verticalSample)
                assertTrue("MangaOCR vertical failed: ${mangaVerticalRes.exceptionOrNull()?.message}", mangaVerticalRes.isSuccess)
                val mangaVertOut = mangaVerticalRes.getOrThrow()
                val mangaVertText = mangaVertOut.results.firstOrNull()?.text.orEmpty()
                Log.i(
                    TAG,
                    "MangaOCR vertical: time=${mangaVertOut.processingTimeMs}ms, memDelta=${mangaVertOut.memoryDeltaKb}KB, conf=${mangaVertOut.results.firstOrNull()?.confidence}, text='$mangaVertText'"
                )
                assertTrue("Expected Japanese characters in MangaOCR vertical output, got: $mangaVertText", mangaVertText.any { it in '\u3040'..'\u30FF' || it in '\u4E00'..'\u9FFF' })
            } finally {
                mangaCropHorizontal.recycle()
            }

            assertTrue(sessionManager.isLoaded(ModelId.MANGA_OCR_ONNX))
            assertFalse("SessionManager must unload inactive PaddleOCR model", sessionManager.isLoaded(ModelId.PADDLE_OCR))

            // 5. Verify release closes sessions cleanly
            mangaEngine.release()
            assertFalse(sessionManager.isLoaded(ModelId.MANGA_OCR_ONNX))
            assertEquals(ModelStatus.DOWNLOADED, mangaEngine.getModelStatus())
        } finally {
            horizontalSample.recycle()
            verticalSample.recycle()
        }
    }

    private fun renderMultiRegionMangaPageBitmap(): Bitmap {
        val width = 1200
        val height = 1600
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 48f
        }
        val verticalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 48f
            textAlign = Paint.Align.CENTER
        }

        // Top-left bubble: horizontal text
        canvas.drawRoundRect(48f, 60f, 640f, 340f, 40f, 40f, borderPaint)
        canvas.drawText("おはようございます", 90f, 180f, textPaint)
        canvas.drawText("マンガ翻訳", 90f, 270f, textPaint)

        // Top-right bubble: two adjacent vertical columns inside one bubble
        canvas.drawOval(700f, 60f, 1140f, 680f, borderPaint)
        val col1 = listOf("日", "本", "語", "テ", "ス", "ト")
        val col2 = listOf("東", "京", "都", "新", "宿")
        var y = 180f
        for (ch in col1) {
            canvas.drawText(ch, 990f, y, verticalPaint)
            y += 66f
        }
        y = 180f
        for (ch in col2) {
            canvas.drawText(ch, 860f, y, verticalPaint)
            y += 66f
        }

        // Bottom panel: spaced short horizontal line + 2-char vertical exclamation
        canvas.drawRoundRect(80f, 820f, 920f, 1460f, 24f, 24f, borderPaint)
        canvas.drawText("こんにちは世界", 140f, 980f, textPaint)
        canvas.drawText("今", 780f, 1120f, verticalPaint)
        canvas.drawText("日", 780f, 1188f, verticalPaint)
        canvas.drawText("は", 780f, 1256f, verticalPaint)

        return bitmap
    }

    @Test
    fun multiRegionMangaPageDetectsAllRegionsAndSupportsRegionCroppedMangaOcr() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as MangaTranslatorApplication
        val container = app.appContainer
        val statusRepo = container.modelStatusRepository

        if (!statusRepo.getModelStatus(ModelId.PADDLE_OCR).isInstalled) {
            val res = container.modelManager.downloadModel(ModelId.PADDLE_OCR)
            assertTrue("PaddleOCR download failed: ${res.exceptionOrNull()?.message}", res.isSuccess)
        }
        if (!statusRepo.getModelStatus(ModelId.MANGA_OCR_ONNX).isInstalled) {
            val res = container.modelManager.downloadModel(ModelId.MANGA_OCR_ONNX)
            assertTrue("MangaOCR download failed: ${res.exceptionOrNull()?.message}", res.isSuccess)
        }

        val page = renderMultiRegionMangaPageBitmap()
        try {
            val paddleEngine = container.ocrEngineRegistry.getEngine(
                com.example.mangatranslator.domain.model.OcrEngineType.PADDLE_OCR
            ) as PaddleOcrEngine

            val paddleOut = paddleEngine.recognize(page).getOrThrow()
            val paddleTexts = paddleOut.results.map { it.text }
            Log.i(TAG, "Multi-region PaddleOCR (${paddleOut.results.size} regions): $paddleTexts")
            assertTrue(
                "Expected at least 4 regions on multi-region manga page, got ${paddleOut.results.size}: $paddleTexts",
                paddleOut.results.size >= 4
            )
            val allPaddleJoined = paddleTexts.joinToString(" ")
            assertTrue(
                "Expected horizontal and vertical Japanese text in PaddleOCR results, got: $paddleTexts",
                allPaddleJoined.contains("おはよう") || allPaddleJoined.contains("こんにちは")
            )

            // Now verify PaddleOCR DBNet detector + per-region Manga OCR (the Auto Regions testing workflow)
            val detectedBoxes = paddleEngine.detectTextRegions(page).getOrThrow()
            Log.i(TAG, "Multi-region detectTextRegions count=${detectedBoxes.size}")
            assertTrue("Expected >= 4 detected boxes, got ${detectedBoxes.size}", detectedBoxes.size >= 4)

            val mangaEngine = container.ocrEngineRegistry.getEngine(
                com.example.mangatranslator.domain.model.OcrEngineType.MANGA_OCR_ONNX
            )
            val mangaTexts = mutableListOf<String>()
            for (box in detectedBoxes) {
                val padX = max(4f, box.width * 0.08f)
                val padY = max(4f, box.height * 0.08f)
                val x = (box.left - padX).roundToInt().coerceIn(0, page.width - 2)
                val y = (box.top - padY).roundToInt().coerceIn(0, page.height - 2)
                val r = (box.right + padX).roundToInt().coerceIn(x + 2, page.width)
                val b = (box.bottom + padY).roundToInt().coerceIn(y + 2, page.height)
                val crop = Bitmap.createBitmap(page, x, y, r - x, b - y)
                try {
                    val out = mangaEngine.recognize(crop).getOrThrow()
                    val txt = out.results.firstOrNull()?.text.orEmpty()
                    if (txt.isNotBlank()) mangaTexts += txt
                } finally {
                    crop.recycle()
                }
            }
            Log.i(TAG, "Multi-region MangaOCR (${mangaTexts.size} regions): $mangaTexts")
            assertTrue(
                "Expected MangaOCR to recognize >= 4 regions from detected crops, got: $mangaTexts",
                mangaTexts.size >= 4
            )
            mangaEngine.release()
        } finally {
            page.recycle()
        }
    }

    @Test
    fun corruptOnnxFilesFailGracefullyWithoutCrashing() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val corruptRoot = File(context.cacheDir, "corrupt_models_test").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            val paddleDir = File(corruptRoot, "paddle_ocr").apply { mkdirs() }
            File(paddleDir, "ch_PP-OCRv4_det_mobile.onnx").writeText("corrupt-onnx-bytes")
            File(paddleDir, "japan_PP-OCRv4_rec_mobile.onnx").writeText("corrupt-onnx-bytes")
            File(paddleDir, "japan_dict.txt").writeText("あ\n")
            File(paddleDir, AndroidModelManager.VERIFIED_MARKER_FILE).writeText("""{"version":"corrupt"}""")

            val manifest = mapOf(
                ModelId.PADDLE_OCR to ModelManifestEntry(
                    modelId = ModelId.PADDLE_OCR,
                    displayName = "Corrupt Paddle",
                    version = "corrupt",
                    license = "Apache-2.0",
                    sourceLabel = "test",
                    directoryName = "paddle_ocr",
                    artifacts = listOf(
                        ModelArtifactSpec("ch_PP-OCRv4_det_mobile.onnx", "https://example.com/a", 18L, "0".repeat(64)),
                        ModelArtifactSpec("japan_PP-OCRv4_rec_mobile.onnx", "https://example.com/b", 18L, "0".repeat(64)),
                        ModelArtifactSpec("japan_dict.txt", "https://example.com/c", 2L, "0".repeat(64))
                    )
                )
            )
            val manager = AndroidModelManager(corruptRoot, manifest, OkHttpClient())
            val sessionManager = OrtSessionManager()
            val paddleEngine = PaddleOcrEngine(manager, sessionManager)
            assertTrue("Corrupt Paddle ONNX file must fail gracefully", paddleEngine.initialize().isFailure)

            val mangaDir = File(corruptRoot, "manga_ocr_onnx").apply { mkdirs() }
            File(mangaDir, "encoder_model_int8.onnx").writeText("corrupt")
            File(mangaDir, "cross_kv_int8.onnx").writeText("corrupt")
            File(mangaDir, "decoder_step_int8.onnx").writeText("corrupt")
            File(mangaDir, "vocab.txt").writeText("[PAD]\n[UNK]\n[CLS]\n[SEP]\n[MASK]\nあ\n")
            File(mangaDir, AndroidModelManager.VERIFIED_MARKER_FILE).writeText("""{"version":"corrupt"}""")

            val mangaManifest = mapOf(
                ModelId.MANGA_OCR_ONNX to ModelManifestEntry(
                    modelId = ModelId.MANGA_OCR_ONNX,
                    displayName = "Corrupt Manga",
                    version = "corrupt",
                    license = "Apache-2.0",
                    sourceLabel = "test",
                    directoryName = "manga_ocr_onnx",
                    artifacts = listOf(
                        ModelArtifactSpec("encoder_model_int8.onnx", "https://example.com/e", 7L, "0".repeat(64)),
                        ModelArtifactSpec("cross_kv_int8.onnx", "https://example.com/c", 7L, "0".repeat(64)),
                        ModelArtifactSpec("decoder_step_int8.onnx", "https://example.com/d", 7L, "0".repeat(64)),
                        ModelArtifactSpec("vocab.txt", "https://example.com/v", 33L, "0".repeat(64))
                    )
                )
            )
            val mangaManager = AndroidModelManager(corruptRoot, mangaManifest, OkHttpClient())
            val mangaEngine = MangaOcrOnnxEngine(mangaManager, sessionManager)
            assertTrue("Corrupt Manga ONNX file must fail gracefully", mangaEngine.initialize().isFailure)
        } finally {
            corruptRoot.deleteRecursively()
        }
    }

    companion object {
        private const val TAG = "Phase2RealOcrTest"
    }
}
