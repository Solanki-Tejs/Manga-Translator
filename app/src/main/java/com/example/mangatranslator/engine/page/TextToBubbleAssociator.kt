package com.example.mangatranslator.engine.page

import com.example.mangatranslator.domain.model.AssociationStatus
import com.example.mangatranslator.domain.model.BubbleType
import com.example.mangatranslator.domain.model.DetectedOcrRegion
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.SpeechBubbleCandidate
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class AssociationStageResult(
    val regions: List<DetectedOcrRegion>,
    val bubbles: List<SpeechBubbleCandidate>
)

/**
 * Evaluates center containment, area overlap, boundary proximity, and ambiguity across
 * candidate speech bubbles before assigning [AssociationStatus].
 * Borderless text outside bubble boundaries remains [AssociationStatus.UNASSIGNED].
 */
class TextToBubbleAssociator {

    private data class CandidateMatch(
        val bubble: SpeechBubbleCandidate,
        val overlapRatio: Float,
        val centerInside: Boolean,
        val normalizedBoundaryDistance: Float,
        val score: Float
    )

    fun associate(
        regions: List<DetectedOcrRegion>,
        bubbles: List<SpeechBubbleCandidate>
    ): AssociationStageResult {
        if (regions.isEmpty()) {
            val resetBubbles = bubbles.map {
                it.copy(associatedRegionIds = emptyList(), associationStatus = AssociationStatus.UNASSIGNED)
            }
            return AssociationStageResult(regions = emptyList(), bubbles = resetBubbles)
        }
        if (bubbles.isEmpty()) {
            return AssociationStageResult(
                regions = regions.map {
                    it.copy(associatedBubbleId = null, associationStatus = AssociationStatus.UNASSIGNED)
                },
                bubbles = emptyList()
            )
        }

        val updatedRegions = regions.map { region ->
            val ranked = rankCandidates(region.boundingBox, bubbles)
            if (ranked.isEmpty()) {
                region.copy(
                    associatedBubbleId = null,
                    associationStatus = AssociationStatus.UNASSIGNED
                )
            } else {
                val best = ranked[0]
                val second = ranked.getOrNull(1)
                val isAmbiguousTie = second != null &&
                    (best.score - second.score) < AMBIGUOUS_SCORE_MARGIN &&
                    second.overlapRatio >= MIN_AMBIGUOUS_SECOND_OVERLAP

                when {
                    isAmbiguousTie -> region.copy(
                        associatedBubbleId = null,
                        associationStatus = AssociationStatus.NEEDS_REVIEW
                    )
                    best.centerInside && best.overlapRatio >= CONFIRMED_OVERLAP_THRESHOLD -> region.copy(
                        associatedBubbleId = best.bubble.bubbleId,
                        associationStatus = AssociationStatus.CONFIRMED
                    )
                    best.overlapRatio >= POSSIBLE_OVERLAP_THRESHOLD ||
                        (best.centerInside && best.overlapRatio >= MIN_CENTER_OVERLAP) ||
                        (best.overlapRatio >= 0.15f && best.normalizedBoundaryDistance <= MAX_BOUNDARY_PROXIMITY) -> region.copy(
                        associatedBubbleId = best.bubble.bubbleId,
                        associationStatus = AssociationStatus.POSSIBLE
                    )
                    best.overlapRatio > 0f && best.normalizedBoundaryDistance <= MAX_BOUNDARY_PROXIMITY -> region.copy(
                        associatedBubbleId = null,
                        associationStatus = AssociationStatus.NEEDS_REVIEW
                    )
                    else -> region.copy(
                        associatedBubbleId = null,
                        associationStatus = AssociationStatus.UNASSIGNED
                    )
                }
            }
        }

        val regionsByBubble = updatedRegions
            .filter { it.associatedBubbleId != null }
            .groupBy { it.associatedBubbleId!! }

        val updatedBubbles = bubbles.map { bubble ->
            val linked = regionsByBubble[bubble.bubbleId].orEmpty()
            val aggStatus = when {
                linked.isEmpty() -> AssociationStatus.UNASSIGNED
                linked.any { it.associationStatus == AssociationStatus.NEEDS_REVIEW } -> AssociationStatus.NEEDS_REVIEW
                linked.all { it.associationStatus == AssociationStatus.CONFIRMED } -> AssociationStatus.CONFIRMED
                else -> AssociationStatus.POSSIBLE
            }
            bubble.copy(
                associatedRegionIds = linked.map { it.regionId },
                associationStatus = aggStatus
            )
        }

        return AssociationStageResult(regions = updatedRegions, bubbles = updatedBubbles)
    }

    private fun rankCandidates(
        regionBox: OcrBoundingBox,
        bubbles: List<SpeechBubbleCandidate>
    ): List<CandidateMatch> {
        val regionArea = (regionBox.width * regionBox.height).coerceAtLeast(1f)
        val regionCx = (regionBox.left + regionBox.right) * 0.5f
        val regionCy = (regionBox.top + regionBox.bottom) * 0.5f
        val normScale = max(min(regionBox.width, regionBox.height), 24f)

        val matches = mutableListOf<CandidateMatch>()
        for (bubble in bubbles) {
            val bBox = bubble.boundingBox
            val interW = (min(regionBox.right, bBox.right) - max(regionBox.left, bBox.left)).coerceAtLeast(0f)
            val interH = (min(regionBox.bottom, bBox.bottom) - max(regionBox.top, bBox.top)).coerceAtLeast(0f)
            val overlapRatio = (interW * interH) / regionArea

            val centerInsideBox = regionCx in bBox.left..bBox.right && regionCy in bBox.top..bBox.bottom
            val centerInsideShape = if (!centerInsideBox) {
                false
            } else if (bubble.bubbleType == BubbleType.ROUND || bubble.bubbleType == BubbleType.OVAL) {
                val bCx = (bBox.left + bBox.right) * 0.5f
                val bCy = (bBox.top + bBox.bottom) * 0.5f
                val rx = (bBox.width * 0.5f).coerceAtLeast(1f)
                val ry = (bBox.height * 0.5f).coerceAtLeast(1f)
                val normR = ((regionCx - bCx) / rx).let { it * it } +
                    ((regionCy - bCy) / ry).let { it * it }
                // Allow slightly generous ellipse interior tolerance for corners/curved tails
                normR <= 1.15f
            } else {
                true
            }

            val dx = when {
                regionBox.right < bBox.left -> bBox.left - regionBox.right
                regionBox.left > bBox.right -> regionBox.left - bBox.right
                else -> 0f
            }
            val dy = when {
                regionBox.bottom < bBox.top -> bBox.top - regionBox.bottom
                regionBox.top > bBox.bottom -> regionBox.top - bBox.bottom
                else -> 0f
            }
            val boundaryDistNorm = hypot(dx, dy) / normScale

            if (overlapRatio > 0f || boundaryDistNorm <= MAX_CANDIDATE_DIST_NORM) {
                val score = (overlapRatio * 0.72f) +
                    (if (centerInsideShape) 0.28f else 0f) -
                    (boundaryDistNorm * 0.35f)
                matches += CandidateMatch(
                    bubble = bubble,
                    overlapRatio = overlapRatio,
                    centerInside = centerInsideShape,
                    normalizedBoundaryDistance = boundaryDistNorm,
                    score = score
                )
            }
        }

        return matches.sortedByDescending { it.score }
    }

    companion object {
        private const val CONFIRMED_OVERLAP_THRESHOLD = 0.70f
        private const val POSSIBLE_OVERLAP_THRESHOLD = 0.32f
        private const val MIN_CENTER_OVERLAP = 0.20f
        private const val AMBIGUOUS_SCORE_MARGIN = 0.22f
        private const val MIN_AMBIGUOUS_SECOND_OVERLAP = 0.20f
        private const val MAX_BOUNDARY_PROXIMITY = 0.35f
        private const val MAX_CANDIDATE_DIST_NORM = 0.60f
    }
}
