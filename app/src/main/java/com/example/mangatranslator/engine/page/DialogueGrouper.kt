package com.example.mangatranslator.engine.page

import com.example.mangatranslator.domain.model.AssociationStatus
import com.example.mangatranslator.domain.model.DetectedOcrRegion
import com.example.mangatranslator.domain.model.DialogueGroup
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.OcrTextOrientation
import com.example.mangatranslator.domain.model.SpeechBubbleCandidate
import com.example.mangatranslator.domain.model.TextClassification
import kotlin.math.abs

/**
 * Combines OCR regions sharing the same confirmed/possible speech bubble into a single
 * ordered [DialogueGroup] while keeping separate bubbles and unassigned text separate.
 *
 * Original OCR regions are never mutated.
 */
class DialogueGrouper {

    fun group(
        regions: List<DetectedOcrRegion>,
        bubbles: List<SpeechBubbleCandidate>
    ): List<DialogueGroup> {
        if (regions.isEmpty()) return emptyList()

        val bubbleById = bubbles.associateBy { it.bubbleId }
        val groups = mutableListOf<DialogueGroup>()
        var nextIndex = 1

        val bubbleGrouped = linkedMapOf<String, MutableList<DetectedOcrRegion>>()
        val singletons = mutableListOf<DetectedOcrRegion>()

        for (region in regions) {
            val bubbleId = region.associatedBubbleId
            val isGroupable = bubbleId != null && (
                region.associationStatus == AssociationStatus.CONFIRMED ||
                    region.associationStatus == AssociationStatus.POSSIBLE
                )
            if (isGroupable) {
                bubbleGrouped.getOrPut(bubbleId!!) { mutableListOf() }.add(region)
            } else {
                singletons += region
            }
        }

        for ((bubbleId, members) in bubbleGrouped) {
            val orderedMembers = orderRegionsWithinBubble(members)
            val aggregateStatus = computeGroupAssociationStatus(orderedMembers)
            val reviewStatus = if (aggregateStatus == AssociationStatus.CONFIRMED) {
                AssociationStatus.CONFIRMED
            } else {
                AssociationStatus.NEEDS_REVIEW
            }
            val classification = chooseGroupClassification(orderedMembers, bubbleById[bubbleId])
            groups += buildDialogueGroup(
                groupId = "grp_${nextIndex++}",
                associatedBubbleId = bubbleId,
                orderedRegions = orderedMembers,
                associationStatus = aggregateStatus,
                reviewStatus = reviewStatus,
                classification = classification,
                bubbleBox = bubbleById[bubbleId]?.boundingBox
            )
        }

        for (orphan in singletons) {
            groups += buildDialogueGroup(
                groupId = "grp_${nextIndex++}",
                associatedBubbleId = orphan.associatedBubbleId,
                orderedRegions = listOf(orphan),
                associationStatus = orphan.associationStatus,
                reviewStatus = orphan.associationStatus,
                classification = orphan.classification,
                bubbleBox = null
            )
        }

        return groups
    }

    /**
     * Incrementally rebuilds dialogue groups around existing manual structure where possible:
     * preserves user-merged groups and updates combined text/bounding box/classification.
     */
    fun rebuildAfterRegionEdit(
        updatedRegions: List<DetectedOcrRegion>,
        existingGroups: List<DialogueGroup>,
        bubbles: List<SpeechBubbleCandidate>,
        associationChanged: Boolean
    ): List<DialogueGroup> {
        if (associationChanged) {
            return group(updatedRegions, bubbles)
        }

        val regionById = updatedRegions.associateBy { it.regionId }
        val bubbleById = bubbles.associateBy { it.bubbleId }
        val rebuilt = existingGroups.mapNotNull { group ->
            val members = group.orderedRegionIds.mapNotNull { regionById[it] }
            if (members.isEmpty()) return@mapNotNull null
            buildDialogueGroup(
                groupId = group.groupId,
                associatedBubbleId = group.associatedBubbleId,
                orderedRegions = members,
                associationStatus = computeGroupAssociationStatus(members),
                reviewStatus = group.reviewStatus,
                classification = members.first().classification,
                bubbleBox = group.associatedBubbleId?.let { bubbleById[it]?.boundingBox },
                dialogueOrder = group.dialogueOrder,
                panelId = group.panelId
            )
        }
        return rebuilt
    }

    fun mergeGroups(
        groupIds: List<String>,
        currentGroups: List<DialogueGroup>,
        allRegions: List<DetectedOcrRegion>
    ): List<DialogueGroup> {
        val targetSet = groupIds.toSet()
        if (targetSet.size < 2) return currentGroups
        val targets = currentGroups.filter { it.groupId in targetSet }
        if (targets.size < 2) return currentGroups

        val regionById = allRegions.associateBy { it.regionId }
        val combinedMembers = targets.flatMap { g -> g.orderedRegionIds.mapNotNull { regionById[it] } }
        if (combinedMembers.isEmpty()) return currentGroups

        val orderedMembers = orderRegionsWithinBubble(combinedMembers)
        val firstTarget = targets.first()
        val distinctBubbles = targets.mapNotNull { it.associatedBubbleId }.distinct()
        val mergedBubbleId = distinctBubbles.singleOrNull()

        val mergedGroup = buildDialogueGroup(
            groupId = firstTarget.groupId,
            associatedBubbleId = mergedBubbleId,
            orderedRegions = orderedMembers,
            associationStatus = computeGroupAssociationStatus(orderedMembers),
            reviewStatus = AssociationStatus.CONFIRMED,
            classification = firstTarget.classification,
            bubbleBox = null,
            dialogueOrder = firstTarget.dialogueOrder,
            panelId = firstTarget.panelId
        )

        var inserted = false
        val result = mutableListOf<DialogueGroup>()
        for (group in currentGroups) {
            if (group.groupId in targetSet) {
                if (!inserted) {
                    result += mergedGroup
                    inserted = true
                }
            } else {
                result += group
            }
        }
        return result
    }

    fun splitGroup(
        groupId: String,
        currentGroups: List<DialogueGroup>,
        allRegions: List<DetectedOcrRegion>
    ): List<DialogueGroup> {
        val target = currentGroups.firstOrNull { it.groupId == groupId } ?: return currentGroups
        if (target.orderedRegionIds.size <= 1) return currentGroups

        val regionById = allRegions.associateBy { it.regionId }
        val members = target.orderedRegionIds.mapNotNull { regionById[it] }
        if (members.size <= 1) return currentGroups

        val usedIds = currentGroups.map { it.groupId }.toMutableSet()
        val splitItems = members.mapIndexed { idx, region ->
            val newId = if (idx == 0) {
                target.groupId
            } else {
                var suffix = idx + 1
                var candidate = "${target.groupId}_s$suffix"
                while (candidate in usedIds) {
                    suffix++
                    candidate = "${target.groupId}_s$suffix"
                }
                usedIds += candidate
                candidate
            }
            buildDialogueGroup(
                groupId = newId,
                associatedBubbleId = region.associatedBubbleId,
                orderedRegions = listOf(region),
                associationStatus = region.associationStatus,
                reviewStatus = AssociationStatus.NEEDS_REVIEW,
                classification = region.classification,
                bubbleBox = null,
                dialogueOrder = target.dialogueOrder,
                panelId = target.panelId
            )
        }

        val result = mutableListOf<DialogueGroup>()
        for (group in currentGroups) {
            if (group.groupId == groupId) {
                result.addAll(splitItems)
            } else {
                result += group
            }
        }
        return result
    }

    internal fun orderRegionsWithinBubble(regions: List<DetectedOcrRegion>): List<DetectedOcrRegion> {
        if (regions.size <= 1) return regions

        val verticalVotes = regions.count {
            it.orientation == OcrTextOrientation.VERTICAL ||
                it.boundingBox.height >= it.boundingBox.width * 1.15f
        }
        val isVerticalFlow = verticalVotes * 2 >= regions.size

        return if (isVerticalFlow) {
            // Multiple vertical columns inside one bubble: right-to-left columns, top-to-bottom within a column.
            val sortedByRight = regions.sortedByDescending { (it.boundingBox.left + it.boundingBox.right) * 0.5f }
            val columns = mutableListOf<MutableList<DetectedOcrRegion>>()
            for (region in sortedByRight) {
                val rCx = (region.boundingBox.left + region.boundingBox.right) * 0.5f
                val matchingCol = columns.firstOrNull { col ->
                    val colRep = col.first().boundingBox
                    val colCx = (colRep.left + colRep.right) * 0.5f
                    val colTol = maxOf(colRep.width, region.boundingBox.width) * 0.6f
                    abs(rCx - colCx) <= colTol
                }
                if (matchingCol != null) {
                    matchingCol.add(region)
                } else {
                    columns.add(mutableListOf(region))
                }
            }
            columns.flatMap { col -> col.sortedBy { it.boundingBox.top } }
        } else {
            // Horizontal text inside one bubble/narration box: top-to-bottom, left-to-right within same line.
            regions.sortedWith(
                Comparator { a, b ->
                    val ay = (a.boundingBox.top + a.boundingBox.bottom) * 0.5f
                    val by = (b.boundingBox.top + b.boundingBox.bottom) * 0.5f
                    val rowTol = minOf(a.boundingBox.height, b.boundingBox.height) * 0.55f
                    if (abs(ay - by) <= rowTol) {
                        a.boundingBox.left.compareTo(b.boundingBox.left)
                    } else {
                        ay.compareTo(by)
                    }
                }
            )
        }
    }

    internal fun combineJapaneseDialogue(orderedRegions: List<DetectedOcrRegion>): String {
        if (orderedRegions.isEmpty()) return ""
        val sb = StringBuilder()
        val sentenceEnds = setOf('。', '？', '?', '！', '!', '…')
        for ((index, region) in orderedRegions.withIndex()) {
            val part = region.text.trim()
            if (part.isEmpty()) continue
            if (sb.isNotEmpty()) {
                val prevLast = sb.last()
                val nextFirst = part.first()
                when {
                    prevLast in sentenceEnds -> sb.append('\n')
                    prevLast.isAsciiWordChar() && nextFirst.isAsciiWordChar() -> sb.append(' ')
                    index > 0 -> Unit // Concatenate broken vertical Japanese sentence columns naturally.
                }
            }
            sb.append(part)
        }
        return sb.toString()
    }

    private fun Char.isAsciiWordChar(): Boolean =
        this in '0'..'9' || this in 'a'..'z' || this in 'A'..'Z'

    private fun buildDialogueGroup(
        groupId: String,
        associatedBubbleId: String?,
        orderedRegions: List<DetectedOcrRegion>,
        associationStatus: AssociationStatus,
        reviewStatus: AssociationStatus,
        classification: TextClassification,
        bubbleBox: OcrBoundingBox?,
        dialogueOrder: Int = 0,
        panelId: String? = null
    ): DialogueGroup {
        val unionBox = mergeBoundingBoxes(orderedRegions.map { it.boundingBox })
        return DialogueGroup(
            groupId = groupId,
            associatedBubbleId = associatedBubbleId,
            orderedRegionIds = orderedRegions.map { it.regionId },
            combinedJapaneseText = combineJapaneseDialogue(orderedRegions),
            associationStatus = associationStatus,
            reviewStatus = reviewStatus,
            classification = classification,
            boundingBox = bubbleBox ?: unionBox,
            dialogueOrder = dialogueOrder,
            panelId = panelId
        )
    }

    private fun chooseGroupClassification(
        members: List<DetectedOcrRegion>,
        bubble: SpeechBubbleCandidate?
    ): TextClassification {
        if (bubble?.bubbleType == com.example.mangatranslator.domain.model.BubbleType.RECTANGULAR_NARRATION) {
            return TextClassification.NARRATION
        }
        return members
            .groupingBy { it.classification }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
            ?: TextClassification.DIALOGUE
    }

    private fun computeGroupAssociationStatus(members: List<DetectedOcrRegion>): AssociationStatus {
        return when {
            members.any { it.associationStatus == AssociationStatus.NEEDS_REVIEW } -> AssociationStatus.NEEDS_REVIEW
            members.all { it.associationStatus == AssociationStatus.CONFIRMED } -> AssociationStatus.CONFIRMED
            members.any { it.associationStatus == AssociationStatus.POSSIBLE } -> AssociationStatus.POSSIBLE
            else -> AssociationStatus.UNASSIGNED
        }
    }

    private fun mergeBoundingBoxes(boxes: List<OcrBoundingBox>): OcrBoundingBox {
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = 0f
        var bottom = 0f
        for (b in boxes) {
            if (b.left < left) left = b.left
            if (b.top < top) top = b.top
            if (b.right > right) right = b.right
            if (b.bottom > bottom) bottom = b.bottom
        }
        return if (left == Float.MAX_VALUE) {
            OcrBoundingBox(0f, 0f, 0f, 0f)
        } else {
            OcrBoundingBox(left, top, right, bottom)
        }
    }
}
