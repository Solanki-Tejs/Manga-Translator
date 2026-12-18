package com.example.mangatranslator.feature.ocrtesting

import com.example.mangatranslator.domain.model.AssociationStatus
import com.example.mangatranslator.domain.model.BubbleGeometryMetrics
import com.example.mangatranslator.domain.model.BubbleType
import com.example.mangatranslator.domain.model.DetectedOcrRegion
import com.example.mangatranslator.domain.model.DialogueGroup
import com.example.mangatranslator.domain.model.MangaPanel
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.OcrOutput
import com.example.mangatranslator.domain.model.OcrResult
import com.example.mangatranslator.domain.model.OcrTextOrientation
import com.example.mangatranslator.domain.model.PageAnalysisResult
import com.example.mangatranslator.domain.model.PageStageTimingsMs
import com.example.mangatranslator.domain.model.ReadingOrderEntry
import com.example.mangatranslator.domain.model.SupportedLanguage
import com.example.mangatranslator.domain.model.TextClassification
import com.example.mangatranslator.domain.model.TranslationBatchOutput
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.model.TranslationResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrTestingExporterTest {

    @Test
    fun buildReportJsonIncludesAllQuickAndPageAnalysisFields() {
        val state = OcrTestingUiState(
            imageWidth = 1000,
            imageHeight = 1400,
            reports = listOf(
                EngineRunReport(
                    engineType = OcrEngineType.PADDLE_OCR,
                    output = OcrOutput(
                        results = listOf(
                            OcrResult(
                                text = "おはよう",
                                boundingBox = OcrBoundingBox(600f, 120f, 660f, 340f),
                                orientation = OcrTextOrientation.VERTICAL,
                                confidence = 0.99f
                            )
                        ),
                        processingTimeMs = 520L,
                        engineType = OcrEngineType.PADDLE_OCR,
                        modelVersion = "PP-OCRv4-japan-3.9.2",
                        memoryDeltaKb = 1024L
                    )
                )
            ),
            pageAnalysis = PageAnalysisResult(
                sourceWidth = 1000,
                sourceHeight = 1400,
                ocrEngineType = OcrEngineType.PADDLE_OCR,
                originalOcrRegions = listOf(
                    DetectedOcrRegion(
                        regionId = "reg_1",
                        text = "おはよう",
                        boundingBox = OcrBoundingBox(600f, 120f, 660f, 340f),
                        orientation = OcrTextOrientation.VERTICAL,
                        ocrConfidence = 0.99f,
                        classification = TextClassification.DIALOGUE,
                        associatedBubbleId = "bbl_1",
                        associationStatus = AssociationStatus.CONFIRMED
                    )
                ),
                workingRegions = listOf(
                    DetectedOcrRegion(
                        regionId = "reg_1",
                        text = "おはよう！",
                        boundingBox = OcrBoundingBox(600f, 120f, 660f, 340f),
                        orientation = OcrTextOrientation.VERTICAL,
                        ocrConfidence = 0.99f,
                        classification = TextClassification.DIALOGUE,
                        associatedBubbleId = "bbl_1",
                        associationStatus = AssociationStatus.CONFIRMED
                    )
                ),
                bubbleCandidates = listOf(
                    SpeechBubbleCandidateForTest()
                ),
                dialogueGroups = listOf(
                    DialogueGroup(
                        groupId = "grp_1",
                        associatedBubbleId = "bbl_1",
                        orderedRegionIds = listOf("reg_1"),
                        combinedJapaneseText = "おはよう！",
                        associationStatus = AssociationStatus.CONFIRMED,
                        reviewStatus = AssociationStatus.CONFIRMED,
                        classification = TextClassification.DIALOGUE,
                        boundingBox = OcrBoundingBox(540f, 80f, 720f, 380f),
                        dialogueOrder = 1,
                        panelId = "pnl_1"
                    )
                ),
                panels = listOf(
                    MangaPanel("pnl_1", 1, OcrBoundingBox(0f, 0f, 1000f, 1400f), isUncertain = true)
                ),
                readingOrder = listOf(
                    ReadingOrderEntry("pnl_1", 1, "grp_1", 1, listOf("reg_1"), isUncertain = true)
                ),
                hasUncertainPanels = true,
                hasUncertainReadingOrder = true,
                timings = PageStageTimingsMs(totalMs = 890L),
                isSavedInSession = true
            ),
            pageTranslationReport = TranslationRunReport(
                engineType = TranslationEngineType.OFFLINE_ML_KIT,
                output = TranslationBatchOutput(
                    results = listOf(TranslationResult("grp_1", "おはよう！", "Good morning!")),
                    engineType = TranslationEngineType.OFFLINE_ML_KIT,
                    sourceLanguage = SupportedLanguage.JAPANESE,
                    targetLanguage = SupportedLanguage.ENGLISH,
                    processingTimeMs = 45L,
                    contextAwareUsed = false,
                    modelIdentifier = "mlkit-translate-17.0.3"
                )
            )
        )

        val json = JSONObject(OcrTestingExporter.buildReportJson(state))
        assertEquals(1000, json.getJSONObject("image").getInt("width"))
        assertEquals("おはよう", json.getJSONArray("quickOcrReports").getJSONObject(0).getJSONArray("results").getJSONObject(0).getString("text"))

        val page = json.getJSONObject("pageAnalysis")
        assertTrue(page.getBoolean("isSavedInSession"))
        assertEquals(1, page.getJSONArray("bubbleCandidates").length())
        assertEquals(
            0.91,
            page.getJSONArray("bubbleCandidates").getJSONObject(0).getJSONObject("geometryMetrics").getDouble("enclosureRatio"),
            0.01
        )
        assertEquals("おはよう", page.getJSONArray("originalOcrRegions").getJSONObject(0).getString("text"))
        assertEquals("おはよう！", page.getJSONArray("workingRegions").getJSONObject(0).getString("text"))
        assertEquals("grp_1", page.getJSONArray("dialogueGroups").getJSONObject(0).getString("groupId"))
        assertEquals(
            "Good morning!",
            json.getJSONObject("pageTranslationReport").getJSONArray("results").getJSONObject(0).getString("translatedText")
        )
    }

    @Suppress("FunctionName")
    private fun SpeechBubbleCandidateForTest() = com.example.mangatranslator.domain.model.SpeechBubbleCandidate(
        bubbleId = "bbl_1",
        boundingBox = OcrBoundingBox(540f, 80f, 720f, 380f),
        bubbleType = BubbleType.ROUND,
        detectionConfidence = null,
        geometryMetrics = BubbleGeometryMetrics(0.91f, 0.78f, 0.78f, 0.6f, 0.04f),
        associatedRegionIds = listOf("reg_1"),
        associationStatus = AssociationStatus.CONFIRMED
    )
}
