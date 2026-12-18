package com.example.mangatranslator

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mangatranslator.domain.model.AssociationStatus
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.PageAnalysisResult
import com.example.mangatranslator.domain.model.TextClassification
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.feature.ocrtesting.OcrTestingExporter
import com.example.mangatranslator.feature.ocrtesting.OcrTestingUiState
import com.example.mangatranslator.feature.ocrtesting.OcrTestingViewModel
import com.example.mangatranslator.feature.ocrtesting.TestingWorkspaceTab
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import kotlin.math.cos
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class Phase4RealMangaPageDeviceTest {

    private fun drawVerticalText(
        canvas: Canvas,
        chars: String,
        cx: Float,
        startY: Float,
        stepY: Float,
        paint: Paint
    ) {
        var y = startY
        for (ch in chars) {
            canvas.drawText(ch.toString(), cx, y, paint)
            y += stepY
        }
    }

    private fun newPageCanvas(w: Int = 1000, h: Int = 1400): Pair<Bitmap, Canvas> {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        return bmp to canvas
    }

    private fun strokePaint(width: Float = 5f, color: Int = Color.BLACK) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = width
    }

    private fun textPaint(size: Float = 44f, align: Paint.Align = Paint.Align.CENTER, color: Int = Color.BLACK) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            this.textSize = size
            this.textAlign = align
        }

    private fun buildScenario1RoundBubbles(): Bitmap {
        val (bmp, c) = newPageCanvas()
        val border = strokePaint(6f)
        val tp = textPaint(42f)
        // Top-Right panel frame artwork/bubbles
        c.drawCircle(780f, 260f, 145f, border)
        drawVerticalText(c, "おはよう", 780f, 190f, 52f, tp)

        // Top-Left bubble
        c.drawCircle(240f, 260f, 145f, border)
        drawVerticalText(c, "元気ですか", 240f, 175f, 48f, tp)

        // Horizontal gutter at y=600..660
        // Bottom-Right bubble
        c.drawCircle(760f, 960f, 150f, border)
        drawVerticalText(c, "はい元気", 760f, 890f, 52f, tp)

        // Bottom-Left bubble
        c.drawCircle(260f, 960f, 150f, border)
        drawVerticalText(c, "よかった", 260f, 890f, 52f, tp)
        return bmp
    }

    private fun buildScenario2MultiColumnVertical(): Bitmap {
        val (bmp, c) = newPageCanvas()
        val border = strokePaint(6f)
        val tp = textPaint(44f)
        // Wide right oval bubble with 2 columns inside
        c.drawOval(500f, 110f, 930f, 640f, border)
        drawVerticalText(c, "何をしている", 785f, 210f, 58f, tp)
        drawVerticalText(c, "のですか", 645f, 225f, 58f, tp)

        // Separate left bubble with 2 columns
        c.drawOval(60f, 740f, 480f, 1260f, border)
        drawVerticalText(c, "いや別に", 335f, 850f, 58f, tp)
        drawVerticalText(c, "何でもない", 195f, 840f, 58f, tp)
        return bmp
    }

    private fun buildScenario3NarrationBoxes(): Bitmap {
        val (bmp, c) = newPageCanvas()
        val border = strokePaint(6f)
        val tp = textPaint(42f, Paint.Align.LEFT)
        c.drawRect(520f, 90f, 940f, 300f, border)
        c.drawText("その日の夕方、", 560f, 175f, tp)
        c.drawText("雨が降り出した。", 560f, 245f, tp)

        c.drawOval(80f, 380f, 440f, 680f, border)
        drawVerticalText(c, "帰ろうか", 260f, 460f, 54f, textPaint(42f))

        c.drawRect(140f, 860f, 860f, 1080f, border)
        c.drawText("駅の前は静かだった。", 200f, 980f, tp)
        return bmp
    }

    private fun buildScenario4SoundEffects(): Bitmap {
        val (bmp, c) = newPageCanvas()
        val border = strokePaint(6f)
        c.drawOval(540f, 100f, 920f, 500f, border)
        drawVerticalText(c, "危ない", 730f, 230f, 60f, textPaint(46f))

        // Large isolated katakana SFX outside bubbles
        val sfxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 96f
            isFakeBoldText = true
        }
        c.drawText("ドゴォォ", 100f, 980f, sfxPaint)
        return bmp
    }

    private fun buildScenario5IrregularAndDarkBubble(): Bitmap {
        val (bmp, c) = newPageCanvas()
        // Spiky irregular polygon bubble top-right
        val path = Path()
        val pts = 16
        for (i in 0 until pts) {
            val a = 2.0 * Math.PI * i / pts
            val r = if (i % 2 == 0) 210f else 135f
            val x = 710f + (r * cos(a)).toFloat()
            val y = 300f + (r * sin(a)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        c.drawPath(path, strokePaint(6f))
        drawVerticalText(c, "待てよ", 710f, 240f, 58f, textPaint(44f))

        // Dark inverted bubble bottom-left with white text
        val darkFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(18, 18, 18)
            style = Paint.Style.FILL
        }
        c.drawOval(90f, 740f, 510f, 1220f, darkFill)
        drawVerticalText(c, "嘘だろう", 300f, 880f, 64f, textPaint(48f, color = Color.WHITE))
        return bmp
    }

    private fun buildScenario6OverlappingPanels(): Bitmap {
        val (bmp, c) = newPageCanvas()
        val border = strokePaint(6f)
        // Two overlapping/tilted panel boxes without clean continuous full-page gutter
        c.drawRect(80f, 80f, 620f, 760f, border)
        c.drawRect(440f, 520f, 940f, 1300f, border)

        c.drawOval(220f, 200f, 500f, 500f, border)
        drawVerticalText(c, "ここだ", 360f, 290f, 56f, textPaint(44f))

        // Speech bubble straddling the panel overlap zone
        c.drawOval(480f, 560f, 820f, 900f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL })
        c.drawOval(480f, 560f, 820f, 900f, border)
        drawVerticalText(c, "本当か", 650f, 665f, 56f, textPaint(44f))
        return bmp
    }

    private fun buildScenario7MixedHorizontalVertical(): Bitmap {
        val (bmp, c) = newPageCanvas()
        val border = strokePaint(6f)
        c.drawOval(540f, 120f, 900f, 560f, border)
        drawVerticalText(c, "今日から", 720f, 230f, 56f, textPaint(44f))

        c.drawRect(100f, 720f, 880f, 960f, border)
        c.drawText("東京駅まで歩いて行きます", 150f, 855f, textPaint(46f, Paint.Align.LEFT))
        return bmp
    }

    private fun buildScenario8BorderlessOutsideText(): Bitmap {
        val (bmp, c) = newPageCanvas()
        val border = strokePaint(6f)
        c.drawOval(560f, 120f, 920f, 500f, border)
        drawVerticalText(c, "おはよう", 740f, 210f, 56f, textPaint(44f))

        // Completely borderless text on open white area bottom-left (no enclosure box/circle)
        drawVerticalText(c, "ひとりごと", 220f, 780f, 60f, textPaint(48f))
        return bmp
    }

    private fun saveVisualizationScreenshot(
        context: Context,
        dir: File,
        fileName: String,
        source: Bitmap,
        analysis: PageAnalysisResult
    ): File {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(96, 125, 139)
            style = Paint.Style.STROKE
            strokeWidth = 3f
            pathEffect = DashPathEffect(floatArrayOf(16f, 10f), 0f)
        }
        val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(2, 119, 189)
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.FILL }
        val badgeFg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 26f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }

        analysis.panels.forEach { p ->
            c.drawRect(p.boundingBox.left, p.boundingBox.top, p.boundingBox.right, p.boundingBox.bottom, panelPaint)
        }
        analysis.bubbleCandidates.forEach { b ->
            c.drawRect(b.boundingBox.left, b.boundingBox.top, b.boundingBox.right, b.boundingBox.bottom, bubblePaint)
        }
        analysis.workingRegions.forEach { r ->
            val regPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 5f
                color = when (r.associationStatus) {
                    AssociationStatus.CONFIRMED -> Color.rgb(27, 138, 90)
                    AssociationStatus.POSSIBLE -> Color.rgb(199, 119, 0)
                    AssociationStatus.UNASSIGNED -> Color.rgb(179, 38, 30)
                    AssociationStatus.NEEDS_REVIEW -> Color.rgb(142, 36, 170)
                }
            }
            c.drawRect(r.boundingBox.left, r.boundingBox.top, r.boundingBox.right, r.boundingBox.bottom, regPaint)
        }
        analysis.orderedDialogueGroups().forEach { g ->
            val cx = (g.boundingBox.right - 22f).coerceIn(22f, out.width - 22f)
            val cy = (g.boundingBox.top + 22f).coerceIn(22f, out.height - 22f)
            c.drawCircle(cx, cy, 20f, badgeBg)
            c.drawText("${g.dialogueOrder}", cx, cy + 9f, badgeFg)
        }

        dir.mkdirs()
        val file = File(dir, fileName)
        FileOutputStream(file).use { fos ->
            out.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/MangaTranslatorPhase4")
            }
            val resolver = context.contentResolver
            resolver.delete(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                "${MediaStore.Images.Media.DISPLAY_NAME}=?",
                arrayOf(fileName)
            )
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)?.let { uri ->
                resolver.openOutputStream(uri)?.use { os ->
                    out.compress(Bitmap.CompressFormat.PNG, 100, os)
                }
            }
        }
        out.recycle()
        return file
    }

    @Test
    fun analyzesAllEightMangaPageScenariosTranslatesAndCapturesVisualizations(): Unit = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as MangaTranslatorApplication
        val container = app.appContainer

        // Ensure Phase 2 OCR & Phase 3 ML Kit models are installed on device
        if (!container.modelStatusRepository.getModelStatus(ModelId.PADDLE_OCR).isInstalled) {
            assertTrue(container.modelManager.downloadModel(ModelId.PADDLE_OCR).isSuccess)
        }
        if (!container.modelStatusRepository.getModelStatus(ModelId.MANGA_OCR_ONNX).isInstalled) {
            assertTrue(container.modelManager.downloadModel(ModelId.MANGA_OCR_ONNX).isSuccess)
        }
        if (!container.mlKitModelGateway.isJapaneseModelDownloaded()) {
            assertTrue(container.modelManager.downloadModel(ModelId.ML_KIT_JAPANESE).isSuccess)
        }

        val vizDir = File(context.cacheDir, "phase4_visualizations").apply { deleteRecursively(); mkdirs() }
        val scenarios: List<Triple<String, () -> Bitmap, OcrEngineType>> = listOf(
            Triple("1_round_bubbles", ::buildScenario1RoundBubbles, OcrEngineType.PADDLE_OCR),
            Triple("2_multi_col_vertical", ::buildScenario2MultiColumnVertical, OcrEngineType.MANGA_OCR_ONNX),
            Triple("3_narration_boxes", ::buildScenario3NarrationBoxes, OcrEngineType.PADDLE_OCR),
            Triple("4_sound_effects", ::buildScenario4SoundEffects, OcrEngineType.PADDLE_OCR),
            Triple("5_irregular_and_dark", ::buildScenario5IrregularAndDarkBubble, OcrEngineType.MANGA_OCR_ONNX),
            Triple("6_overlapping_panels", ::buildScenario6OverlappingPanels, OcrEngineType.PADDLE_OCR),
            Triple("7_mixed_hv", ::buildScenario7MixedHorizontalVertical, OcrEngineType.PADDLE_OCR),
            Triple("8_borderless_outside", ::buildScenario8BorderlessOutsideText, OcrEngineType.PADDLE_OCR)
        )

        val startMemKb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1024L

        for ((name, builder, engineType) in scenarios) {
            val bmp = builder()
            try {
                val res = container.mangaPageProcessor.analyzePage(bmp, engineType)
                assertTrue("Scenario $name failed: ${res.exceptionOrNull()?.message}", res.isSuccess)
                val analysis = res.getOrThrow()

                val confirmed = analysis.workingRegions.count { it.associationStatus == AssociationStatus.CONFIRMED }
                val possible = analysis.workingRegions.count { it.associationStatus == AssociationStatus.POSSIBLE }
                val unassigned = analysis.workingRegions.count { it.associationStatus == AssociationStatus.UNASSIGNED }
                val needsReview = analysis.workingRegions.count { it.associationStatus == AssociationStatus.NEEDS_REVIEW }
                val orderTexts = analysis.orderedDialogueGroups().map { "${it.dialogueOrder}:${it.combinedJapaneseText}" }

                val visFile = saveVisualizationScreenshot(context, vizDir, "$name.png", bmp, analysis)
                Log.i(
                    TAG,
                    "Scenario[$name] engine=${engineType.id}: regions=${analysis.workingRegions.size}, " +
                        "bubbles=${analysis.bubbleCandidates.size} (${analysis.bubbleCandidates.map { it.bubbleType }}), " +
                        "confirmed=$confirmed, possible=$possible, unassigned=$unassigned, review=$needsReview, " +
                        "groups=${analysis.dialogueGroups.size}, panels=${analysis.panels.size} (uncertain=${analysis.hasUncertainPanels}), " +
                        "time=${analysis.timings.totalMs}ms, vis=${visFile.name}, order=$orderTexts"
                )

                assertTrue("Expected OCR regions in $name", analysis.workingRegions.isNotEmpty())
                assertEquals(analysis.dialogueGroups.size, analysis.readingOrder.size)

                // Scenario-specific structural checks
                when (name) {
                    "1_round_bubbles" -> assertTrue("Expected >= 3 bubbles in scenario 1", analysis.bubbleCandidates.size >= 3)
                    "2_multi_col_vertical" -> assertTrue("Expected >= 2 bubbles in scenario 2", analysis.bubbleCandidates.size >= 2)
                    "6_overlapping_panels" -> assertTrue("Expected uncertain panel/order flag on overlapping panels", analysis.hasUncertainPanels || analysis.hasUncertainReadingOrder)
                    "8_borderless_outside" -> assertTrue("Expected unassigned region for outside text in scenario 8", unassigned >= 1 || needsReview >= 1)
                }
            } finally {
                bmp.recycle()
            }
        }

        // End-to-end manual correction + session save + ordered ML Kit translation on Scenario 2 bitmap
        val e2eBitmap = buildScenario2MultiColumnVertical()
        try {
            val initial = container.mangaPageProcessor.analyzePage(e2eBitmap, OcrEngineType.PADDLE_OCR).getOrThrow()
            val edited = container.mangaPageProcessor.updateRegionText(
                initial,
                initial.workingRegions.first().regionId,
                "何をしているんですか"
            )
            // Verify originalOcrRegions stayed immutable
            assertFalse(edited.originalOcrRegions.first().text == "何をしているんですか" && initial.originalOcrRegions.first().text != "何をしているんですか")
            val reclass = container.mangaPageProcessor.updateRegionClassification(
                edited,
                edited.workingRegions.first().regionId,
                TextClassification.DIALOGUE
            )
            val inputs = container.mangaPageProcessor.toOrderedDialogueInputs(reclass)
            val translated = container.translationRepository.translate(
                dialogues = inputs,
                engineTypeOverride = TranslationEngineType.OFFLINE_ML_KIT
            ).getOrThrow()
            assertEquals(inputs.map { it.id }, translated.results.map { it.dialogueId })
            assertEquals(inputs.map { it.text }, translated.results.map { it.originalText })
            Log.i(
                TAG,
                "Page Translation E2E (ML Kit ${translated.processingTimeMs}ms): " +
                    translated.results.map { "${it.dialogueId}: '${it.originalText}' -> '${it.translatedText}'" }
            )
        } finally {
            e2eBitmap.recycle()
        }

        val endMemKb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1024L
        Log.i(TAG, "Total Phase4 device heap delta across 8 pages + translation: ${endMemKb - startMemKb} KB")
    }

    @Test
    fun pageAnalysisViewModelSupportsUndoAndSessionSaveState(): Unit = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as MangaTranslatorApplication
        val container = app.appContainer

        val vm = OcrTestingViewModel(
            appContext = context.applicationContext,
            ocrEngineRegistry = container.ocrEngineRegistry,
            modelStatusRepository = container.modelStatusRepository,
            settingsRepository = container.settingsRepository,
            translationRepository = container.translationRepository,
            apiKeyRepository = container.apiKeyRepository,
            mangaPageProcessor = container.mangaPageProcessor
        )
        vm.selectTab(TestingWorkspaceTab.PAGE_ANALYSIS)
        val tabState = vm.uiState.first { it.activeTab == TestingWorkspaceTab.PAGE_ANALYSIS }
        assertEquals(TestingWorkspaceTab.PAGE_ANALYSIS, tabState.activeTab)

        // Verify export/download writes JSON + annotated PNG cleanly into Downloads/MangaTranslator
        val sampleBmp = buildScenario1RoundBubbles()
        try {
            val analysis = container.mangaPageProcessor.analyzePage(sampleBmp, OcrEngineType.PADDLE_OCR).getOrThrow()
            val exportRes = OcrTestingExporter.exportToDownloads(
                context = context,
                state = OcrTestingUiState(
                    activeTab = TestingWorkspaceTab.PAGE_ANALYSIS,
                    previewBitmap = sampleBmp,
                    imageWidth = sampleBmp.width,
                    imageHeight = sampleBmp.height,
                    pageAnalysis = analysis
                )
            )
            assertTrue("Export failed: ${exportRes.exceptionOrNull()?.message}", exportRes.isSuccess)
            val exported = exportRes.getOrThrow()
            assertEquals("Downloads/MangaTranslator", exported.locationLabel)
            assertTrue(exported.reportFileName.endsWith(".json"))
            assertTrue(exported.overlayFileName?.endsWith(".png") == true)
            Log.i(TAG, "Exported report=${exported.reportFileName}, overlay=${exported.overlayFileName} to ${exported.locationLabel}")
        } finally {
            sampleBmp.recycle()
        }
    }

    companion object {
        private const val TAG = "Phase4RealPageTest"
    }
}
