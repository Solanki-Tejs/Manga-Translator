package com.example.mangatranslator.feature.ocrtesting

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.mangatranslator.domain.model.AssociationStatus
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.PageAnalysisResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class OcrExportResult(
    val locationLabel: String,
    val reportFileName: String,
    val overlayFileName: String?
)

/**
 * Serializes all detected OCR, speech-bubble, panel, grouping, reading-order, and translation
 * metadata into a structured JSON report plus an annotated PNG overlay and saves them to the
 * device's `Downloads/MangaTranslator` folder.
 */
object OcrTestingExporter {

    fun exportToDownloads(
        context: Context,
        state: OcrTestingUiState
    ): Result<OcrExportResult> = runCatching {
        val hasAnyData = state.reports.isNotEmpty() ||
            state.translationReports.isNotEmpty() ||
            state.pageAnalysis != null ||
            state.pageTranslationReport != null
        require(hasAnyData) { "Run OCR, Page Understanding, or Translation before downloading." }

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).apply {
            timeZone = TimeZone.getDefault()
        }.format(Date())

        val reportFileName = "manga_ocr_report_$stamp.json"
        val jsonText = buildReportJson(state)
        val jsonBytes = jsonText.toByteArray(Charsets.UTF_8)

        val locationLabel = saveBytesToDownloads(
            context = context,
            fileName = reportFileName,
            mimeType = "application/json",
            bytes = jsonBytes
        )

        var overlayFileName: String? = null
        val bmp = state.previewBitmap
        if (bmp != null && !bmp.isRecycled) {
            val annotated = renderAnnotatedBitmap(
                source = bmp,
                pageAnalysis = state.pageAnalysis,
                quickReports = state.reports
            )
            try {
                val pngOut = ByteArrayOutputStream()
                annotated.compress(Bitmap.CompressFormat.PNG, 100, pngOut)
                val pngFileName = "manga_ocr_overlay_$stamp.png"
                saveBytesToDownloads(
                    context = context,
                    fileName = pngFileName,
                    mimeType = "image/png",
                    bytes = pngOut.toByteArray()
                )
                overlayFileName = pngFileName
            } finally {
                if (annotated !== bmp && !annotated.isRecycled) {
                    annotated.recycle()
                }
            }
        }

        OcrExportResult(
            locationLabel = locationLabel,
            reportFileName = reportFileName,
            overlayFileName = overlayFileName
        )
    }

    internal fun buildReportJson(state: OcrTestingUiState): String {
        val root = JSONObject()
        val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        root.put("exportedAtUtc", isoFormat.format(Date()))
        root.put("activeTab", state.activeTab.name)
        root.put(
            "image",
            JSONObject()
                .put("width", state.imageWidth)
                .put("height", state.imageHeight)
        )

        if (state.reports.isNotEmpty()) {
            val ocrArr = JSONArray()
            state.reports.forEach { rep ->
                val obj = JSONObject()
                    .put("engineId", rep.engineType.id)
                    .put("engineDisplayName", rep.engineType.displayName)
                rep.note?.let { obj.put("note", it) }
                rep.errorMessage?.let { obj.put("errorMessage", it) }
                rep.output?.let { out ->
                    obj.put("modelVersion", out.modelVersion ?: JSONObject.NULL)
                    obj.put("processingTimeMs", out.processingTimeMs)
                    obj.put("memoryDeltaKb", out.memoryDeltaKb ?: JSONObject.NULL)
                    out.deduplicationDiagnostics?.let { diag ->
                        val removedArr = JSONArray()
                        diag.removedDuplicates.forEach { rec ->
                            removedArr.put(
                                JSONObject()
                                    .put("originalIndex", rec.originalIndex + 1)
                                    .put("recognizedText", rec.recognizedText ?: JSONObject.NULL)
                                    .put("reason", rec.reason.name)
                                    .put("boundingBox", rec.boundingBox.toJson())
                                    .put("retainedIndex", rec.retainedIndex + 1)
                                    .put("retainedText", rec.retainedText ?: JSONObject.NULL)
                                    .put("retainedBoundingBox", rec.retainedBoundingBox.toJson())
                            )
                        }
                        obj.put(
                            "deduplicationDiagnostics",
                            JSONObject()
                                .put("rawDetectionCount", diag.rawDetectionCount)
                                .put("preFilteredCount", diag.preFilteredCount)
                                .put("finalResultCount", diag.finalResultCount)
                                .put("preservedOverlappingPairs", diag.preservedOverlappingPairs)
                                .put("removedDuplicates", removedArr)
                        )
                    }
                    val resArr = JSONArray()
                    out.results.forEachIndexed { idx, item ->
                        resArr.put(
                            JSONObject()
                                .put("index", idx + 1)
                                .put("text", item.text)
                                .put("orientation", item.orientation.name)
                                .put("confidence", item.confidence ?: JSONObject.NULL)
                                .put("boundingBox", item.boundingBox?.toJson() ?: JSONObject.NULL)
                        )
                    }
                    obj.put("results", resArr)
                }
                ocrArr.put(obj)
            }
            root.put("quickOcrReports", ocrArr)
        }

        if (state.translationReports.isNotEmpty()) {
            val transArr = JSONArray()
            state.translationReports.forEach { rep ->
                transArr.put(rep.toJson())
            }
            root.put("quickTranslationReports", transArr)
        }

        state.pageAnalysis?.let { page ->
            root.put("pageAnalysis", page.toJson())
        }

        state.pageTranslationReport?.let { pageTrans ->
            root.put("pageTranslationReport", pageTrans.toJson())
        }

        return root.toString(2)
    }

    internal fun renderAnnotatedBitmap(
        source: Bitmap,
        pageAnalysis: PageAnalysisResult?,
        quickReports: List<EngineRunReport>
    ): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }
        val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (out.width / 42f).coerceIn(18f, 34f)
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        val strokeBase = (out.width / 260f).coerceIn(2.5f, 6f)

        if (pageAnalysis != null) {
            val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(96, 125, 139)
                style = Paint.Style.STROKE
                strokeWidth = strokeBase
                pathEffect = DashPathEffect(floatArrayOf(16f, 10f), 0f)
            }
            val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(2, 119, 189)
                style = Paint.Style.STROKE
                strokeWidth = strokeBase * 1.15f
            }

            pageAnalysis.panels.forEach { p ->
                canvas.drawRect(p.boundingBox.left, p.boundingBox.top, p.boundingBox.right, p.boundingBox.bottom, panelPaint)
            }
            pageAnalysis.bubbleCandidates.forEach { b ->
                canvas.drawRect(b.boundingBox.left, b.boundingBox.top, b.boundingBox.right, b.boundingBox.bottom, bubblePaint)
            }
            pageAnalysis.workingRegions.forEach { r ->
                val regPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = strokeBase * 1.3f
                    color = when (r.associationStatus) {
                        AssociationStatus.CONFIRMED -> Color.rgb(27, 138, 90)
                        AssociationStatus.POSSIBLE -> Color.rgb(199, 119, 0)
                        AssociationStatus.UNASSIGNED -> Color.rgb(179, 38, 30)
                        AssociationStatus.NEEDS_REVIEW -> Color.rgb(142, 36, 170)
                    }
                }
                canvas.drawRect(r.boundingBox.left, r.boundingBox.top, r.boundingBox.right, r.boundingBox.bottom, regPaint)
            }
            val radius = (badgeText.textSize * 0.78f).coerceAtLeast(16f)
            pageAnalysis.orderedDialogueGroups().forEach { g ->
                val cx = (g.boundingBox.right - radius).coerceIn(radius, out.width - radius)
                val cy = (g.boundingBox.top + radius).coerceIn(radius, out.height - radius)
                canvas.drawCircle(cx, cy, radius, badgeBg)
                canvas.drawText(g.dialogueOrder.toString(), cx, cy + badgeText.textSize * 0.35f, badgeText)
            }
        } else {
            val radius = (badgeText.textSize * 0.78f).coerceAtLeast(16f)
            var counter = 1
            for (rep in quickReports) {
                val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = strokeBase * 1.3f
                    color = if (rep.engineType == OcrEngineType.PADDLE_OCR) {
                        Color.rgb(2, 119, 189)
                    } else {
                        Color.rgb(27, 138, 90)
                    }
                }
                rep.output?.results.orEmpty().forEach { res ->
                    val box = res.boundingBox ?: return@forEach
                    canvas.drawRect(box.left, box.top, box.right, box.bottom, boxPaint)
                    val cx = (box.right - radius).coerceIn(radius, out.width - radius)
                    val cy = (box.top + radius).coerceIn(radius, out.height - radius)
                    canvas.drawCircle(cx, cy, radius, badgeBg)
                    canvas.drawText(counter.toString(), cx, cy + badgeText.textSize * 0.35f, badgeText)
                    counter++
                }
            }
        }
        return out
    }

    private fun saveBytesToDownloads(
        context: Context,
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relativeDir = "${Environment.DIRECTORY_DOWNLOADS}/MangaTranslator"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, relativeDir)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Unable to create file in Downloads/MangaTranslator.")
            try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: error("Unable to open Downloads output stream.")
                val finalize = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, finalize, null, null)
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
            return "Downloads/MangaTranslator"
        }

        val dir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
            "MangaTranslator"
        ).apply { mkdirs() }
        val file = File(dir, fileName)
        FileOutputStream(file).use { it.write(bytes) }
        return dir.absolutePath
    }

    private fun OcrBoundingBox.toJson(): JSONObject = JSONObject()
        .put("left", left.toDouble())
        .put("top", top.toDouble())
        .put("right", right.toDouble())
        .put("bottom", bottom.toDouble())
        .put("width", width.toDouble())
        .put("height", height.toDouble())

    private fun TranslationRunReport.toJson(): JSONObject {
        val obj = JSONObject()
            .put("engineId", engineType.id)
            .put("engineDisplayName", engineType.displayName)
        errorMessage?.let { obj.put("errorMessage", it) }
        output?.let { out ->
            obj.put("modelIdentifier", out.modelIdentifier ?: JSONObject.NULL)
            obj.put("sourceLanguage", out.sourceLanguage.code)
            obj.put("targetLanguage", out.targetLanguage.code)
            obj.put("processingTimeMs", out.processingTimeMs)
            obj.put("contextAwareUsed", out.contextAwareUsed)
            val resArr = JSONArray()
            out.results.forEach { r ->
                resArr.put(
                    JSONObject()
                        .put("dialogueId", r.dialogueId)
                        .put("originalText", r.originalText)
                        .put("translatedText", r.translatedText)
                        .put("speakerLabel", r.speakerLabel ?: JSONObject.NULL)
                )
            }
            obj.put("results", resArr)
        }
        return obj
    }

    private fun PageAnalysisResult.toJson(): JSONObject {
        val obj = JSONObject()
            .put("sourceWidth", sourceWidth)
            .put("sourceHeight", sourceHeight)
            .put("ocrEngineId", ocrEngineType.id)
            .put("isSavedInSession", isSavedInSession)
            .put("hasUncertainPanels", hasUncertainPanels)
            .put("hasUncertainReadingOrder", hasUncertainReadingOrder)
            .put(
                "timingsMs",
                JSONObject()
                    .put("imageAnalysisMs", timings.imageAnalysisMs)
                    .put("textDetectionMs", timings.textDetectionMs)
                    .put("ocrRecognitionMs", timings.ocrRecognitionMs)
                    .put("bubbleDetectionMs", timings.bubbleDetectionMs)
                    .put("associationMs", timings.associationMs)
                    .put("groupingMs", timings.groupingMs)
                    .put("panelDetectionMs", timings.panelDetectionMs)
                    .put("readingOrderMs", timings.readingOrderMs)
                    .put("totalMs", timings.totalMs)
            )

        val panelArr = JSONArray()
        panels.forEach { p ->
            panelArr.put(
                JSONObject()
                    .put("panelId", p.panelId)
                    .put("panelOrder", p.panelOrder)
                    .put("isUncertain", p.isUncertain)
                    .put("boundingBox", p.boundingBox.toJson())
            )
        }
        obj.put("panels", panelArr)

        val bubbleArr = JSONArray()
        bubbleCandidates.forEach { b ->
            bubbleArr.put(
                JSONObject()
                    .put("bubbleId", b.bubbleId)
                    .put("bubbleType", b.bubbleType.name)
                    .put("detectionConfidence", b.detectionConfidence ?: JSONObject.NULL)
                    .put("associationStatus", b.associationStatus.name)
                    .put("associatedRegionIds", JSONArray(b.associatedRegionIds))
                    .put(
                        "geometryMetrics",
                        JSONObject()
                            .put("enclosureRatio", b.geometryMetrics.enclosureRatio.toDouble())
                            .put("solidity", b.geometryMetrics.solidity.toDouble())
                            .put("rectangularity", b.geometryMetrics.rectangularity.toDouble())
                            .put("aspectRatio", b.geometryMetrics.aspectRatio.toDouble())
                            .put("areaRatio", b.geometryMetrics.areaRatio.toDouble())
                    )
                    .put("boundingBox", b.boundingBox.toJson())
            )
        }
        obj.put("bubbleCandidates", bubbleArr)

        fun List<com.example.mangatranslator.domain.model.DetectedOcrRegion>.toRegionJson(): JSONArray {
            val arr = JSONArray()
            forEach { r ->
                arr.put(
                    JSONObject()
                        .put("regionId", r.regionId)
                        .put("text", r.text)
                        .put("orientation", r.orientation.name)
                        .put("ocrConfidence", r.ocrConfidence ?: JSONObject.NULL)
                        .put("classification", r.classification.name)
                        .put("associatedBubbleId", r.associatedBubbleId ?: JSONObject.NULL)
                        .put("associationStatus", r.associationStatus.name)
                        .put("boundingBox", r.boundingBox.toJson())
                )
            }
            return arr
        }
        obj.put("originalOcrRegions", originalOcrRegions.toRegionJson())
        obj.put("workingRegions", workingRegions.toRegionJson())

        val groupArr = JSONArray()
        orderedDialogueGroups().forEach { g ->
            groupArr.put(
                JSONObject()
                    .put("groupId", g.groupId)
                    .put("dialogueOrder", g.dialogueOrder)
                    .put("panelId", g.panelId ?: JSONObject.NULL)
                    .put("associatedBubbleId", g.associatedBubbleId ?: JSONObject.NULL)
                    .put("orderedRegionIds", JSONArray(g.orderedRegionIds))
                    .put("combinedJapaneseText", g.combinedJapaneseText)
                    .put("associationStatus", g.associationStatus.name)
                    .put("reviewStatus", g.reviewStatus.name)
                    .put("classification", g.classification.name)
                    .put("boundingBox", g.boundingBox.toJson())
            )
        }
        obj.put("dialogueGroups", groupArr)

        val orderArr = JSONArray()
        readingOrder.forEach { o ->
            orderArr.put(
                JSONObject()
                    .put("dialogueOrder", o.dialogueOrder)
                    .put("dialogueGroupId", o.dialogueGroupId)
                    .put("panelId", o.panelId ?: JSONObject.NULL)
                    .put("panelOrder", o.panelOrder)
                    .put("sourceRegionIds", JSONArray(o.sourceRegionIds))
                    .put("isUncertain", o.isUncertain)
            )
        }
        obj.put("readingOrder", orderArr)

        return obj
    }
}
