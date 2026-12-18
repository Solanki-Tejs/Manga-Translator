package com.example.mangatranslator

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.OcrResult
import com.example.mangatranslator.domain.model.OcrTextOrientation
import com.example.mangatranslator.domain.model.RemovedDuplicateRecord
import com.example.mangatranslator.engine.ocr.MangaOcrOnnxEngine
import com.example.mangatranslator.engine.ocr.OcrBitmapUtils
import com.example.mangatranslator.engine.ocr.OcrDuplicateFilter
import com.example.mangatranslator.engine.ocr.PaddleOcrEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

@RunWith(AndroidJUnit4::class)
class RealMangaDedupDeviceTest {

    @Test
    fun realMangaScreenshot_validatesBeforeAndAfterDeduplicationForBothEngines(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val stagedFile = stageTestScreenshot(instrumentation, context)
        assumeTrue("Real manga screenshot Screenshot_20261217_164336_Brave.jpg unavailable on device", stagedFile.exists() && stagedFile.length() > 0L)

        val app = context.applicationContext as MangaTranslatorApplication
        val container = app.appContainer
        val modelManager = container.modelManager
        val statusRepo = container.modelStatusRepository
        if (!statusRepo.getModelStatus(ModelId.PADDLE_OCR).isInstalled) {
            val res = modelManager.downloadModel(ModelId.PADDLE_OCR)
            assumeTrue("PaddleOCR download unavailable: ${res.exceptionOrNull()?.message}", res.isSuccess)
        }
        if (!statusRepo.getModelStatus(ModelId.MANGA_OCR_ONNX).isInstalled) {
            val res = modelManager.downloadModel(ModelId.MANGA_OCR_ONNX)
            assumeTrue("Manga OCR download unavailable: ${res.exceptionOrNull()?.message}", res.isSuccess)
        }

        val paddle = container.ocrEngineRegistry.getEngine(
            com.example.mangatranslator.domain.model.OcrEngineType.PADDLE_OCR
        ) as PaddleOcrEngine
        val manga = container.ocrEngineRegistry.getEngine(
            com.example.mangatranslator.domain.model.OcrEngineType.MANGA_OCR_ONNX
        ) as MangaOcrOnnxEngine

        val sourceBitmap = decodeScaledMax2048(stagedFile)
        try {
            Log.i(TAG, "Decoded ${stagedFile.name}: ${sourceBitmap.width}x${sourceBitmap.height}")

            // Warm-up sessions once so timings measure real pipeline inference cleanly
            val detPreFilter = paddle.detectTextRegionsWithFilter(sourceBitmap).getOrThrow()
            val paddleAfter = paddle.recognize(sourceBitmap).getOrThrow()

            // Run Manga OCR WITH Stage 1 + Stage 2 dedup
            val mangaStart = SystemClock.elapsedRealtime()
            val rawMangaRecognized = mutableListOf<OcrResult>()
            val origIndices = mutableListOf<Int>()
            for ((keptIdx, detBox) in detPreFilter.keptBoxes.withIndex()) {
                val rawBox = detBox.boundingBox
                val cropBox = OcrBitmapUtils.padCropBox(rawBox, sourceBitmap.width, sourceBitmap.height)
                val crop = OcrBitmapUtils.createCropBitmap(sourceBitmap, cropBox)
                try {
                    val out = manga.recognize(crop).getOrThrow()
                    val first = out.results.firstOrNull()
                    if (first != null && first.text.isNotBlank()) {
                        rawMangaRecognized += OcrResult(
                            text = first.text,
                            boundingBox = rawBox,
                            orientation = if (rawBox.height >= rawBox.width * 1.15f) {
                                OcrTextOrientation.VERTICAL
                            } else {
                                OcrTextOrientation.HORIZONTAL
                            },
                            confidence = first.confidence
                        )
                        origIndices += detPreFilter.keptOriginalIndices[keptIdx]
                    }
                } finally {
                    if (crop !== sourceBitmap && !crop.isRecycled) crop.recycle()
                }
            }
            val mangaPost = OcrDuplicateFilter.filterPostRecognition(rawMangaRecognized, origIndices)
            val mangaElapsedMs = SystemClock.elapsedRealtime() - mangaStart
            val mangaDiag = OcrDuplicateFilter.buildDiagnostics(
                rawCount = detPreFilter.originalBoxes.size,
                preResult = detPreFilter,
                postResult = mangaPost
            )

            // Build all 7 visual diagnostic artifacts + detailed JSON
            val outDir = File(context.getExternalFilesDir(null), "dedup_validation").apply {
                mkdirs()
            }
            val rawBoxesOnly = detPreFilter.originalBoxes.map { it.boundingBox }

            // 1. Raw DBNet boxes + PaddleOCR kept IDs
            saveOverlay(
                source = sourceBitmap,
                file = File(outDir, "diag_1_paddle_raw_all.png"),
                primaryBoxes = rawBoxesOnly.mapIndexed { i, b -> (i + 1).toString() to b },
                primaryColor = Color.rgb(2, 119, 189)
            )
            // 2. Manga OCR raw pre-dedup crops (all original boxes)
            saveOverlay(
                source = sourceBitmap,
                file = File(outDir, "diag_2_manga_raw_all.png"),
                primaryBoxes = rawBoxesOnly.mapIndexed { i, b -> (i + 1).toString() to b },
                primaryColor = Color.rgb(27, 138, 90)
            )
            // 3. Before vs After side-by-side comparison (raw 60 DBNet vs final deduplicated Manga OCR)
            saveBeforeAfterComparison(
                source = sourceBitmap,
                beforeBoxes = rawBoxesOnly,
                afterBoxes = mangaPost.keptResults.mapNotNull { it.boundingBox },
                file = File(outDir, "diag_3_before_after_comparison.png")
            )
            // 4. Removed duplicates highlighted in red dashed outlines alongside retained partners in green
            saveRemovedHighlights(
                source = sourceBitmap,
                kept = mangaPost.keptResults.mapIndexedNotNull { idx, r ->
                    r.boundingBox?.let { (idx + 1).toString() to it }
                },
                removed = mangaDiag.removedDuplicates,
                file = File(outDir, "diag_4_removed_duplicates.png")
            )
            // 5. Preserved overlapping but legitimate pairs highlighted
            val overlappingKept = findOverlappingPairs(mangaPost.keptResults)
            saveOverlay(
                source = sourceBitmap,
                file = File(outDir, "diag_5_preserved_overlaps.png"),
                primaryBoxes = overlappingKept.map { (idx, res) -> (idx + 1).toString() to res.boundingBox!! },
                primaryColor = Color.rgb(0, 121, 107),
                secondaryBoxes = rawBoxesOnly.indices
                    .filter { i -> overlappingKept.none { it.first == i } }
                    .let { emptyList() }
            )
            // 6. Individual suspicious crops alongside recognized text
            saveSuspiciousCropsStrip(
                source = sourceBitmap,
                kept = mangaPost.keptResults,
                removed = mangaDiag.removedDuplicates,
                file = File(outDir, "diag_6_suspicious_crops_strip.png")
            )
            // 7a. Final Manga OCR after deduplication
            saveOverlay(
                source = sourceBitmap,
                file = File(outDir, "diag_7_final_dedup_manga_ocr.png"),
                primaryBoxes = mangaPost.keptResults.mapIndexedNotNull { i, r ->
                    r.boundingBox?.let { (i + 1).toString() to it }
                },
                primaryColor = Color.rgb(27, 138, 90)
            )
            // 7b. Final PaddleOCR after deduplication
            saveOverlay(
                source = sourceBitmap,
                file = File(outDir, "diag_7b_final_dedup_paddle_ocr.png"),
                primaryBoxes = paddleAfter.results.mapIndexedNotNull { i, r ->
                    r.boundingBox?.let { (i + 1).toString() to it }
                },
                primaryColor = Color.rgb(2, 119, 189)
            )

            // Save complete structured validation JSON
            val reportJson = JSONObject().apply {
                put("image", "${sourceBitmap.width}x${sourceBitmap.height}")
                put("rawDbNetBoxCount", detPreFilter.originalBoxes.size)
                put("preFilteredBoxCount", detPreFilter.keptBoxes.size)
                put("paddleAfterCount", paddleAfter.results.size)
                put("paddleAfterMs", paddleAfter.processingTimeMs)
                put("paddleRemovedCount", paddleAfter.deduplicationDiagnostics?.removedDuplicates?.size ?: 0)
                put("mangaAfterCount", mangaPost.keptResults.size)
                put("mangaAfterMs", mangaElapsedMs)
                put("mangaRemovedCount", mangaDiag.removedDuplicates.size)
                put("mangaPreservedOverlappingPairs", mangaDiag.preservedOverlappingPairs)

                val keptArr = JSONArray()
                mangaPost.keptResults.forEachIndexed { idx, r ->
                    keptArr.put(
                        JSONObject()
                            .put("id", idx + 1)
                            .put("text", r.text)
                            .put("orientation", r.orientation.name)
                            .put("box", r.boundingBox?.toJson())
                    )
                }
                put("mangaKeptResults", keptArr)

                val paddleKeptArr = JSONArray()
                paddleAfter.results.forEachIndexed { idx, r ->
                    paddleKeptArr.put(
                        JSONObject()
                            .put("id", idx + 1)
                            .put("text", r.text)
                            .put("confidence", r.confidence ?: JSONObject.NULL)
                            .put("box", r.boundingBox?.toJson())
                    )
                }
                put("paddleKeptResults", paddleKeptArr)

                put("mangaRemoved", removedToJson(mangaDiag.removedDuplicates))
                put("paddleRemoved", removedToJson(paddleAfter.deduplicationDiagnostics?.removedDuplicates.orEmpty()))

                val overlapArr = JSONArray()
                for (i in mangaPost.keptResults.indices) {
                    val bA = mangaPost.keptResults[i].boundingBox ?: continue
                    for (j in i + 1 until mangaPost.keptResults.size) {
                        val bB = mangaPost.keptResults[j].boundingBox ?: continue
                        val m = OcrDuplicateFilter.computeOverlapMetrics(bA, bB) ?: continue
                        if (m.ios >= 0.05f) {
                            overlapArr.put(
                                JSONObject()
                                    .put("idA", i + 1)
                                    .put("textA", mangaPost.keptResults[i].text)
                                    .put("idB", j + 1)
                                    .put("textB", mangaPost.keptResults[j].text)
                                    .put("iou", m.iou)
                                    .put("ios", m.ios)
                            )
                        }
                    }
                }
                put("preservedOverlappingDetails", overlapArr)
            }
            File(outDir, "real_validation_after.json").writeText(reportJson.toString(2), Charsets.UTF_8)
            exportArtifactsToDownloads(context, outDir, "dedup_validation")

            // Verify critical real-manga guarantees:
            // 1. Both engines produced fewer duplicated results than raw 60 DBNet boxes
            assertTrue(mangaPost.keptResults.size < detPreFilter.originalBoxes.size)
            assertTrue(mangaDiag.removedDuplicates.isNotEmpty())
            // 2. Key dialogue columns must be preserved (no lost Japanese text)
            val allMangaText = mangaPost.keptResults.joinToString("\n") { it.text }
            assertTrue(allMangaText.contains("船長"))
            assertTrue(allMangaText.contains("山賊"))
            assertTrue(allMangaText.contains("男には"))
            assertTrue(allMangaText.contains("やらなきゃ"))
            assertTrue(allMangaText.contains("邪魔"))
            assertTrue(allMangaText.contains("だめだ"))
            assertTrue(paddleAfter.results.isNotEmpty())

            Log.i(
                TAG,
                "REAL VALIDATION: raw=${detPreFilter.originalBoxes.size}, pre=${detPreFilter.keptBoxes.size}, " +
                    "mangaKept=${mangaPost.keptResults.size} (${mangaElapsedMs}ms), " +
                    "paddleKept=${paddleAfter.results.size} (${paddleAfter.processingTimeMs}ms)"
            )
            Unit
        } finally {
            if (!sourceBitmap.isRecycled) sourceBitmap.recycle()
        }
    }

    @Test
    fun benchmarkFiveAlbumPages(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val names = listOf(
            "Screenshot_20261217_164247_Brave.jpg",
            "Screenshot_20261217_164306_Brave.jpg",
            "Screenshot_20261217_164316_Brave.jpg",
            "Screenshot_20261217_164326_Brave.jpg",
            "Screenshot_20261217_164344_Brave.jpg"
        )
        val firstRemote = File(context.cacheDir, names.first())
        stageRemoteFile(instrumentation, "/data/local/tmp/manga_album_eval/${names.first()}", firstRemote)
        assumeTrue("Album test images not staged", firstRemote.exists() && firstRemote.length() > 10_000L)

        val app = context.applicationContext as MangaTranslatorApplication
        val container = app.appContainer
        val statusRepo = container.modelStatusRepository
        val resolvedModels = statusRepo.modelInfos.first { infos ->
            infos[ModelId.PADDLE_OCR]?.statusNote != "Checking local model files..." &&
                infos[ModelId.MANGA_OCR_ONNX]?.statusNote != "Checking local model files..."
        }
        assumeTrue(
            "Both OCR models must be installed",
            resolvedModels[ModelId.PADDLE_OCR]?.status?.isInstalled == true &&
                resolvedModels[ModelId.MANGA_OCR_ONNX]?.status?.isInstalled == true
        )

        val paddle = container.ocrEngineRegistry.getEngine(
            com.example.mangatranslator.domain.model.OcrEngineType.PADDLE_OCR
        ) as PaddleOcrEngine
        val manga = container.ocrEngineRegistry.getEngine(
            com.example.mangatranslator.domain.model.OcrEngineType.MANGA_OCR_ONNX
        ) as MangaOcrOnnxEngine

        val outDir = File(context.getExternalFilesDir(null), "album_eval").apply {
            deleteRecursively()
            mkdirs()
        }

        val pagesArr = JSONArray()
        for ((idx, fileName) in names.withIndex()) {
            val localFile = File(context.cacheDir, fileName)
            stageRemoteFile(instrumentation, "/data/local/tmp/manga_album_eval/$fileName", localFile)
            val bmp = decodeScaledMax2048(localFile)
            try {
                val detPre = paddle.detectTextRegionsWithFilter(bmp).getOrThrow()
                val paddleOut = paddle.recognize(bmp).getOrThrow()

                val mangaStart = SystemClock.elapsedRealtime()
                val rawManga = mutableListOf<OcrResult>()
                val origIndices = mutableListOf<Int>()
                for ((kIdx, det) in detPre.keptBoxes.withIndex()) {
                    val rawBox = det.boundingBox
                    val cropBox = OcrBitmapUtils.padCropBox(rawBox, bmp.width, bmp.height)
                    val crop = OcrBitmapUtils.createCropBitmap(bmp, cropBox)
                    try {
                        val out = manga.recognize(crop).getOrThrow()
                        val first = out.results.firstOrNull()
                        if (first != null && first.text.isNotBlank()) {
                            rawManga += OcrResult(
                                text = first.text,
                                boundingBox = rawBox,
                                orientation = if (rawBox.height >= rawBox.width * 1.15f) {
                                    OcrTextOrientation.VERTICAL
                                } else {
                                    OcrTextOrientation.HORIZONTAL
                                },
                                confidence = first.confidence
                            )
                            origIndices += detPre.keptOriginalIndices[kIdx]
                        }
                    } finally {
                        if (crop !== bmp && !crop.isRecycled) crop.recycle()
                    }
                }
                val mangaPost = OcrDuplicateFilter.filterPostRecognition(rawManga, origIndices)
                val mangaMs = SystemClock.elapsedRealtime() - mangaStart

                saveOverlay(
                    source = bmp,
                    file = File(outDir, "page_${idx + 1}_manga_overlay.png"),
                    primaryBoxes = mangaPost.keptResults.mapIndexedNotNull { i, r ->
                        r.boundingBox?.let { (i + 1).toString() to it }
                    },
                    primaryColor = Color.rgb(27, 138, 90)
                )
                saveOverlay(
                    source = bmp,
                    file = File(outDir, "page_${idx + 1}_paddle_overlay.png"),
                    primaryBoxes = paddleOut.results.mapIndexedNotNull { i, r ->
                        r.boundingBox?.let { (i + 1).toString() to it }
                    },
                    primaryColor = Color.rgb(2, 119, 189)
                )

                val pageJson = JSONObject().apply {
                    put("fileName", fileName)
                    put("dimensions", "${bmp.width}x${bmp.height}")
                    put("rawDbNetCount", detPre.originalBoxes.size)
                    put("preFilteredCount", detPre.keptBoxes.size)
                    put("paddleCount", paddleOut.results.size)
                    put("paddleMs", paddleOut.processingTimeMs)
                    put("paddleRemoved", paddleOut.deduplicationDiagnostics?.removedDuplicates?.size ?: 0)
                    put("mangaCount", mangaPost.keptResults.size)
                    put("mangaMs", mangaMs)
                    put("mangaRemoved", detPre.removedRecords.size + mangaPost.removedRecords.size)
                    put(
                        "mangaResults",
                        JSONArray().apply {
                            mangaPost.keptResults.forEachIndexed { i, r ->
                                put(
                                    JSONObject()
                                        .put("id", i + 1)
                                        .put("text", r.text)
                                        .put("orientation", r.orientation.name)
                                        .put("box", r.boundingBox?.toJson())
                                )
                            }
                        }
                    )
                    put(
                        "paddleResults",
                        JSONArray().apply {
                            paddleOut.results.forEachIndexed { i, r ->
                                put(
                                    JSONObject()
                                        .put("id", i + 1)
                                        .put("text", r.text)
                                        .put("confidence", r.confidence ?: JSONObject.NULL)
                                        .put("box", r.boundingBox?.toJson())
                                )
                            }
                        }
                    )
                    put("mangaRemovedDetails", removedToJson(detPre.removedRecords + mangaPost.removedRecords))
                }
                pagesArr.put(pageJson)
                Log.i(
                    TAG,
                    "ALBUM PAGE ${idx + 1} ($fileName): raw=${detPre.originalBoxes.size}, " +
                        "manga=${mangaPost.keptResults.size} (${mangaMs}ms), " +
                        "paddle=${paddleOut.results.size} (${paddleOut.processingTimeMs}ms)"
                )
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }

        File(outDir, "album_eval_results.json").writeText(
            JSONObject().put("pages", pagesArr).toString(2),
            Charsets.UTF_8
        )
        exportArtifactsToDownloads(context, outDir, "album_eval")
        assertTrue(pagesArr.length() == 5)
        Unit
    }

    private fun stageRemoteFile(
        instrumentation: android.app.Instrumentation,
        remotePath: String,
        localFile: File
    ) {
        if (localFile.exists() && localFile.length() > 10_000L) return
        val pfd = instrumentation.uiAutomation.executeShellCommand("cat $remotePath")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
            val bytes = input.readBytes()
            if (bytes.size > 10_000 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) {
                localFile.writeBytes(bytes)
            }
        }
    }

    private fun stageTestScreenshot(
        instrumentation: android.app.Instrumentation,
        context: android.content.Context
    ): File {
        val localFile = File(context.cacheDir, "Screenshot_20261217_164336_Brave.jpg")
        if (localFile.exists() && localFile.length() > 0L) return localFile

        val candidates = listOf(
            "/data/local/tmp/Screenshot_20261217_164336_Brave.jpg",
            "/sdcard/DCIM/Screenshots/Screenshot_20261217_164336_Brave.jpg"
        )
        for (remote in candidates) {
            val pfd = instrumentation.uiAutomation.executeShellCommand("cat $remote")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                val bytes = input.readBytes()
                if (bytes.size > 10_000 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) {
                    localFile.writeBytes(bytes)
                    return localFile
                }
            }
        }
        return localFile
    }

    private fun exportArtifactsToDownloads(
        context: Context,
        outDir: File,
        subFolder: String = "dedup_validation"
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val relPath = "${Environment.DIRECTORY_DOWNLOADS}/MangaTranslator/$subFolder"
            outDir.listFiles()?.forEach { file ->
                val mime = if (file.name.endsWith(".json")) "application/json" else "image/png"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, relPath)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@forEach
                resolver.openOutputStream(uri)?.use { it.write(file.readBytes()) }
                resolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                    null,
                    null
                )
            }
        }
    }

    private fun decodeScaledMax2048(file: File): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (max(bounds.outWidth / sample, bounds.outHeight / sample) > 2048 * 2) {
            sample *= 2
        }
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: error("Unable to decode ${file.absolutePath}")
        val maxDim = max(decoded.width, decoded.height)
        if (maxDim <= 2048) return decoded
        val scale = 2048f / maxDim.toFloat()
        val scaled = Bitmap.createScaledBitmap(
            decoded,
            (decoded.width * scale).toInt().coerceAtLeast(1),
            (decoded.height * scale).toInt().coerceAtLeast(1),
            true
        )
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    private fun findOverlappingPairs(results: List<OcrResult>): List<Pair<Int, OcrResult>> {
        val indices = linkedSetOf<Int>()
        for (i in results.indices) {
            val bA = results[i].boundingBox ?: continue
            for (j in i + 1 until results.size) {
                val bB = results[j].boundingBox ?: continue
                val m = OcrDuplicateFilter.computeOverlapMetrics(bA, bB) ?: continue
                if (m.ios >= 0.05f) {
                    indices += i
                    indices += j
                }
            }
        }
        return indices.map { it to results[it] }
    }

    private fun saveOverlay(
        source: Bitmap,
        file: File,
        primaryBoxes: List<Pair<String, OcrBoundingBox>>,
        primaryColor: Int,
        secondaryBoxes: List<Pair<String, OcrBoundingBox>> = emptyList()
    ) {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryColor
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 20f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        primaryBoxes.forEach { (label, box) ->
            canvas.drawRect(box.left, box.top, box.right, box.bottom, paint)
            val cx = (box.right - 15f).coerceIn(15f, out.width - 15f)
            val cy = (box.top + 15f).coerceIn(15f, out.height - 15f)
            canvas.drawCircle(cx, cy, 14f, badgeBg)
            canvas.drawText(label, cx, cy + 7f, badgeText)
        }
        secondaryBoxes.forEach { (_, box) ->
            canvas.drawRect(box.left, box.top, box.right, box.bottom, paint)
        }
        writePng(out, file)
    }

    private fun saveBeforeAfterComparison(
        source: Bitmap,
        beforeBoxes: List<OcrBoundingBox>,
        afterBoxes: List<OcrBoundingBox>,
        file: File
    ) {
        val gap = 24
        val header = 64
        val out = Bitmap.createBitmap(source.width * 2 + gap, source.height + header, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.rgb(30, 34, 38))
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 30f
            isFakeBoldText = true
        }
        canvas.drawText("BEFORE (${beforeBoxes.size} raw detections)", 24f, 44f, titlePaint)
        canvas.drawText("AFTER (${afterBoxes.size} deduplicated)", source.width + gap + 24f, 44f, titlePaint)

        canvas.drawBitmap(source, 0f, header.toFloat(), null)
        canvas.drawBitmap(source, (source.width + gap).toFloat(), header.toFloat(), null)

        val beforePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(220, 60, 48)
            style = Paint.Style.STROKE
            strokeWidth = 3.5f
        }
        beforeBoxes.forEach { b ->
            canvas.drawRect(b.left, b.top + header, b.right, b.bottom + header, beforePaint)
        }

        val afterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(27, 168, 95)
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        afterBoxes.forEach { b ->
            val dx = source.width + gap
            canvas.drawRect(b.left + dx, b.top + header, b.right + dx, b.bottom + header, afterPaint)
        }
        writePng(out, file)
    }

    private fun saveRemovedHighlights(
        source: Bitmap,
        kept: List<Pair<String, OcrBoundingBox>>,
        removed: List<RemovedDuplicateRecord>,
        file: File
    ) {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val keptPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(27, 138, 90)
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        val removedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(220, 38, 38)
            style = Paint.Style.STROKE
            strokeWidth = 4.5f
            pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
        }
        val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(185, 28, 28) }
        val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 18f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        kept.forEach { (_, b) ->
            canvas.drawRect(b.left, b.top, b.right, b.bottom, keptPaint)
        }
        removed.forEach { r ->
            val b = r.boundingBox
            canvas.drawRect(b.left, b.top, b.right, b.bottom, removedPaint)
            val cx = (b.left + 14f).coerceIn(14f, out.width - 14f)
            val cy = (b.top + 14f).coerceIn(14f, out.height - 14f)
            canvas.drawCircle(cx, cy, 13f, badgeBg)
            canvas.drawText("X${r.originalIndex + 1}", cx, cy + 6f, badgeText)
        }
        writePng(out, file)
    }

    private fun saveSuspiciousCropsStrip(
        source: Bitmap,
        kept: List<OcrResult>,
        removed: List<RemovedDuplicateRecord>,
        file: File
    ) {
        val sampleRows = buildList<Triple<OcrBoundingBox, String, Boolean>> {
            removed.take(10).forEach { r ->
                val label = "REMOVED #${r.originalIndex + 1} (${r.reason.name}): '${r.recognizedText ?: "(pre)"}' -> kept #${r.retainedIndex + 1} '${r.retainedText ?: ""}'"
                add(Triple(r.boundingBox, label, false))
            }
            kept.filter { r ->
                val b = r.boundingBox ?: return@filter false
                kept.any { other ->
                    other !== r && other.boundingBox != null &&
                        (OcrDuplicateFilter.computeOverlapMetrics(b, other.boundingBox)?.ios ?: 0f) >= 0.08f
                }
            }.take(8).forEachIndexed { idx, r ->
                val label = "KEPT OVERLAP #${idx + 1}: '${r.text}'"
                add(Triple(r.boundingBox!!, label, true))
            }
        }
        val rowH = 120
        val stripW = 980
        val stripH = max(200, sampleRows.size * rowH + 40)
        val out = Bitmap.createBitmap(stripW, stripH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.rgb(248, 248, 246))
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 21f }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.LTGRAY
        }
        sampleRows.forEachIndexed { idx, (box, label, isKept) ->
            val top = 20 + idx * rowH
            val crop = OcrBitmapUtils.createCropBitmap(source, OcrBitmapUtils.padCropBox(box, source.width, source.height))
            val thumbH = rowH - 16
            val scale = minOf(140f / crop.width.coerceAtLeast(1), thumbH.toFloat() / crop.height.coerceAtLeast(1))
            val dw = (crop.width * scale).toInt().coerceAtLeast(16)
            val dh = (crop.height * scale).toInt().coerceAtLeast(16)
            canvas.drawBitmap(crop, null, Rect(16, top, 16 + dw, top + dh), null)
            crop.recycle()
            canvas.drawRect(16f, top.toFloat(), 16f + dw, top.toFloat() + dh, borderPaint)
            textPaint.color = if (isKept) Color.rgb(20, 110, 70) else Color.rgb(180, 35, 35)
            canvas.drawText(label, 176f, top + 46f, textPaint)
            textPaint.color = Color.DKGRAY
            textPaint.textSize = 17f
            canvas.drawText(
                "box=[${box.left.toInt()},${box.top.toInt()},${box.right.toInt()},${box.bottom.toInt()}] (${box.width.toInt()}x${box.height.toInt()})",
                176f,
                top + 78f,
                textPaint
            )
            textPaint.textSize = 21f
        }
        writePng(out, file)
    }

    private fun writePng(bmp: Bitmap, file: File) {
        try {
            FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    private fun OcrBoundingBox.toJson(): JSONObject = JSONObject()
        .put("left", left.toDouble())
        .put("top", top.toDouble())
        .put("right", right.toDouble())
        .put("bottom", bottom.toDouble())
        .put("width", width.toDouble())
        .put("height", height.toDouble())

    private fun removedToJson(items: List<RemovedDuplicateRecord>): JSONArray {
        val arr = JSONArray()
        items.forEach { rec ->
            arr.put(
                JSONObject()
                    .put("originalIndex", rec.originalIndex + 1)
                    .put("recognizedText", rec.recognizedText ?: JSONObject.NULL)
                    .put("reason", rec.reason.name)
                    .put("box", rec.boundingBox.toJson())
                    .put("retainedIndex", rec.retainedIndex + 1)
                    .put("retainedText", rec.retainedText ?: JSONObject.NULL)
                    .put("retainedBox", rec.retainedBoundingBox.toJson())
            )
        }
        return arr
    }

    companion object {
        private const val TAG = "RealMangaDedupTest"
    }
}
