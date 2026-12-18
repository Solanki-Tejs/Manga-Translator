package com.example.mangatranslator.domain.model

/**
 * Coarse semantic category of a detected Japanese text region.
 */
enum class TextClassification(val label: String) {
    DIALOGUE("Dialogue"),
    NARRATION("Narration"),
    SOUND_EFFECT("SFX"),
    SIGN("Sign"),
    OTHER("Other"),
    UNKNOWN("Unknown")
}

/**
 * Visual container shape detected around manga text.
 */
enum class BubbleType(val label: String) {
    ROUND("Round Bubble"),
    OVAL("Oval Bubble"),
    RECTANGULAR_NARRATION("Narration Box"),
    IRREGULAR("Irregular Bubble"),
    DARK_BUBBLE("Dark Bubble"),
    THOUGHT("Thought Bubble"),
    BORDERLESS("Borderless"),
    UNKNOWN("Unknown")
}

/**
 * Explicit geometric confidence status linking text regions to bubbles or dialogue groups.
 */
enum class AssociationStatus(val label: String) {
    CONFIRMED("Confirmed"),
    POSSIBLE("Possible"),
    UNASSIGNED("Unassigned"),
    NEEDS_REVIEW("Needs Review")
}

/**
 * Measurable non-probabilistic geometric metrics observed on a candidate bubble contour.
 */
data class BubbleGeometryMetrics(
    val enclosureRatio: Float,
    val solidity: Float,
    val rectangularity: Float,
    val aspectRatio: Float,
    val areaRatio: Float
)

/**
 * Detected OCR text region mapped back to exact original-image pixel coordinates.
 */
data class DetectedOcrRegion(
    val regionId: String,
    val text: String,
    val boundingBox: OcrBoundingBox,
    val orientation: OcrTextOrientation,
    val ocrConfidence: Float? = null,
    val classification: TextClassification = TextClassification.UNKNOWN,
    val associatedBubbleId: String? = null,
    val associationStatus: AssociationStatus = AssociationStatus.UNASSIGNED
)

/**
 * Candidate speech/narration bubble detected independently from text recognition.
 * [detectionConfidence] remains null unless a genuinely calibrated statistical score exists.
 */
data class SpeechBubbleCandidate(
    val bubbleId: String,
    val boundingBox: OcrBoundingBox,
    val bubbleType: BubbleType,
    val detectionConfidence: Float? = null,
    val geometryMetrics: BubbleGeometryMetrics,
    val associatedRegionIds: List<String> = emptyList(),
    val associationStatus: AssociationStatus = AssociationStatus.UNASSIGNED
)

/**
 * Logical dialogue group combining ordered OCR regions that belong together.
 */
data class DialogueGroup(
    val groupId: String,
    val associatedBubbleId: String?,
    val orderedRegionIds: List<String>,
    val combinedJapaneseText: String,
    val associationStatus: AssociationStatus,
    val reviewStatus: AssociationStatus,
    val classification: TextClassification,
    val boundingBox: OcrBoundingBox,
    val dialogueOrder: Int = 0,
    val panelId: String? = null
)

/**
 * Detected manga panel in original-image pixel space.
 */
data class MangaPanel(
    val panelId: String,
    val panelOrder: Int,
    val boundingBox: OcrBoundingBox,
    val isUncertain: Boolean = false
)

/**
 * Explicit reading-order entry preserving panel and dialogue linkage.
 */
data class ReadingOrderEntry(
    val panelId: String?,
    val panelOrder: Int,
    val dialogueGroupId: String,
    val dialogueOrder: Int,
    val sourceRegionIds: List<String>,
    val isUncertain: Boolean = false
)

/**
 * Measured execution timings per page-understanding stage.
 */
data class PageStageTimingsMs(
    val imageAnalysisMs: Long = 0L,
    val textDetectionMs: Long = 0L,
    val ocrRecognitionMs: Long = 0L,
    val bubbleDetectionMs: Long = 0L,
    val associationMs: Long = 0L,
    val groupingMs: Long = 0L,
    val panelDetectionMs: Long = 0L,
    val readingOrderMs: Long = 0L,
    val totalMs: Long = 0L
)

/**
 * Complete page-understanding snapshot holding immutable [originalOcrRegions] alongside editable state.
 */
data class PageAnalysisResult(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val ocrEngineType: OcrEngineType,
    val originalOcrRegions: List<DetectedOcrRegion>,
    val workingRegions: List<DetectedOcrRegion>,
    val bubbleCandidates: List<SpeechBubbleCandidate>,
    val dialogueGroups: List<DialogueGroup>,
    val panels: List<MangaPanel>,
    val readingOrder: List<ReadingOrderEntry>,
    val hasUncertainPanels: Boolean,
    val hasUncertainReadingOrder: Boolean,
    val timings: PageStageTimingsMs,
    val isSavedInSession: Boolean = false
) {
    fun orderedDialogueGroups(): List<DialogueGroup> {
        val groupById = dialogueGroups.associateBy { it.groupId }
        return readingOrder.mapNotNull { entry -> groupById[entry.dialogueGroupId] }
    }
}
