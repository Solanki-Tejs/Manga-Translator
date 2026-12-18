package com.example.mangatranslator.engine.page

import com.example.mangatranslator.domain.model.AssociationStatus
import com.example.mangatranslator.domain.model.DialogueGroup
import com.example.mangatranslator.domain.model.MangaPanel
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.ReadingOrderEntry
import kotlin.math.max
import kotlin.math.min

data class ReadingOrderResult(
    val orderedGroups: List<DialogueGroup>,
    val entries: List<ReadingOrderEntry>,
    val hasUncertainOrder: Boolean
)

/**
 * Reconstructs Japanese manga dialogue reading order:
 * 1. Follows detected [MangaPanel] order (top-to-bottom tiers, right-to-left within a tier).
 * 2. Within each panel (or on borderless/uncertain pages using RTL tier-band fallback), sorts
 *    dialogue groups top-to-bottom across non-overlapping horizontal tiers and right-to-left
 *    within each vertical tier.
 * 3. Flags overlapping/unassigned panel placements as uncertain instead of forcing wrong panels.
 */
class MangaReadingOrderReconstructor {

    fun reconstruct(
        groups: List<DialogueGroup>,
        panels: List<MangaPanel>,
        hasUncertainPanels: Boolean
    ): ReadingOrderResult {
        if (groups.isEmpty()) {
            return ReadingOrderResult(
                orderedGroups = emptyList(),
                entries = emptyList(),
                hasUncertainOrder = false
            )
        }

        val orderedPanels = panels.sortedBy { it.panelOrder }
        if (orderedPanels.isEmpty() || hasUncertainPanels) {
            val ordered = orderWithinTieredSpace(groups)
            return buildFinalEntries(
                orderedPairs = ordered.map { it to null },
                panelsById = emptyMap(),
                forceUncertain = true
            )
        }

        val panelAssignments = groups.associate { g ->
            g.groupId to findConfidentPanel(g.boundingBox, orderedPanels)
        }

        val assignedByPanel = linkedMapOf<String, MutableList<DialogueGroup>>()
        val unassignedToPanel = mutableListOf<DialogueGroup>()

        for (group in groups) {
            val panel = panelAssignments[group.groupId]
            if (panel != null) {
                assignedByPanel.getOrPut(panel.panelId) { mutableListOf() }.add(group)
            } else {
                unassignedToPanel += group
            }
        }

        val panelsById = orderedPanels.associateBy { it.panelId }
        val orderedPairs = mutableListOf<Pair<DialogueGroup, MangaPanel?>>()

        for (panel in orderedPanels) {
            val members = assignedByPanel[panel.panelId].orEmpty()
            if (members.isNotEmpty()) {
                for (sorted in orderWithinTieredSpace(members)) {
                    orderedPairs += sorted to panel
                }
            }
        }

        // Insert unpanelled/straddling groups near their spatial tier order, explicitly flagged uncertain.
        if (unassignedToPanel.isNotEmpty()) {
            val sortedOrphans = orderWithinTieredSpace(unassignedToPanel)
            for (orphan in sortedOrphans) {
                val insertIndex = findSpatialInsertionIndex(orphan, orderedPairs)
                orderedPairs.add(insertIndex, orphan to null)
            }
        }

        return buildFinalEntries(
            orderedPairs = orderedPairs,
            panelsById = panelsById,
            forceUncertain = false
        )
    }

    /**
     * Re-computes sequential [ReadingOrderEntry] after manual group merge, split, or move.
     */
    fun reorderExisting(
        currentOrder: List<ReadingOrderEntry>,
        updatedGroups: List<DialogueGroup>,
        panels: List<MangaPanel>
    ): ReadingOrderResult {
        val groupById = updatedGroups.associateBy { it.groupId }
        val panelById = panels.associateBy { it.panelId }
        val orderedSeenIds = linkedSetOf<String>()
        val orderedPairs = mutableListOf<Pair<DialogueGroup, MangaPanel?>>()

        for (entry in currentOrder.sortedBy { it.dialogueOrder }) {
            val group = groupById[entry.dialogueGroupId] ?: continue
            orderedSeenIds += group.groupId
            val panel = (group.panelId ?: entry.panelId)?.let { panelById[it] }
            orderedPairs += group to panel
        }

        // Append any newly created groups (e.g. from split) right after their siblings or in RTL spatial order.
        val missing = updatedGroups.filter { it.groupId !in orderedSeenIds }
        for (item in orderWithinTieredSpace(missing)) {
            val panel = item.panelId?.let { panelById[it] } ?: findConfidentPanel(item.boundingBox, panels)
            val idx = findSpatialInsertionIndex(item, orderedPairs)
            orderedPairs.add(idx, item to panel)
        }

        return buildFinalEntries(
            orderedPairs = orderedPairs,
            panelsById = panelById,
            forceUncertain = false
        )
    }

    fun moveGroupOrder(
        currentOrder: List<ReadingOrderEntry>,
        groups: List<DialogueGroup>,
        groupId: String,
        delta: Int
    ): ReadingOrderResult {
        if (delta == 0 || currentOrder.size <= 1) {
            val byId = groups.associateBy { it.groupId }
            val orderedGroups = currentOrder.mapNotNull { byId[it.dialogueGroupId] }
            return ReadingOrderResult(orderedGroups, currentOrder, currentOrder.any { it.isUncertain })
        }
        val mutable = currentOrder.sortedBy { it.dialogueOrder }.toMutableList()
        val idx = mutable.indexOfFirst { it.dialogueGroupId == groupId }
        if (idx == -1) {
            val byId = groups.associateBy { it.groupId }
            return ReadingOrderResult(currentOrder.mapNotNull { byId[it.dialogueGroupId] }, currentOrder, currentOrder.any { it.isUncertain })
        }
        val targetIdx = (idx + delta).coerceIn(0, mutable.lastIndex)
        if (targetIdx == idx) {
            val byId = groups.associateBy { it.groupId }
            return ReadingOrderResult(currentOrder.mapNotNull { byId[it.dialogueGroupId] }, currentOrder, currentOrder.any { it.isUncertain })
        }
        val moved = mutable.removeAt(idx)
        mutable.add(targetIdx, moved)

        val groupById = groups.associateBy { it.groupId }
        val updatedEntries = mutable.mapIndexed { orderIdx, entry ->
            val grp = groupById[entry.dialogueGroupId]
            entry.copy(
                dialogueOrder = orderIdx + 1,
                sourceRegionIds = grp?.orderedRegionIds ?: entry.sourceRegionIds,
                isUncertain = false
            )
        }
        val updatedGroups = updatedEntries.mapNotNull { e ->
            groupById[e.dialogueGroupId]?.copy(dialogueOrder = e.dialogueOrder)
        }
        return ReadingOrderResult(
            orderedGroups = updatedGroups,
            entries = updatedEntries,
            hasUncertainOrder = updatedEntries.any { it.isUncertain }
        )
    }

    internal fun orderWithinTieredSpace(items: List<DialogueGroup>): List<DialogueGroup> {
        if (items.size <= 1) return items
        val sortedByTop = items.sortedBy { it.boundingBox.top }
        val tiers = mutableListOf<MutableList<DialogueGroup>>()

        for (item in sortedByTop) {
            val matchingTier = tiers.lastOrNull()?.takeIf { tier ->
                tier.any { existing -> hasVerticalTierOverlap(existing.boundingBox, item.boundingBox) }
            }
            if (matchingTier != null) {
                matchingTier.add(item)
            } else {
                tiers.add(mutableListOf(item))
            }
        }

        // Within each vertical tier, Japanese manga dialogue flows RIGHT to LEFT.
        return tiers.flatMap { tier ->
            tier.sortedByDescending { (it.boundingBox.left + it.boundingBox.right) * 0.5f }
        }
    }

    private fun hasVerticalTierOverlap(a: OcrBoundingBox, b: OcrBoundingBox): Boolean {
        val overlap = (min(a.bottom, b.bottom) - max(a.top, b.top)).coerceAtLeast(0f)
        val minH = min(a.height, b.height).coerceAtLeast(1f)
        return overlap >= minH * 0.30f
    }

    private fun findConfidentPanel(
        groupBox: OcrBoundingBox,
        panels: List<MangaPanel>
    ): MangaPanel? {
        val area = (groupBox.width * groupBox.height).coerceAtLeast(1f)
        val overlaps = panels.map { panel ->
            val pBox = panel.boundingBox
            val interW = (min(groupBox.right, pBox.right) - max(groupBox.left, pBox.left)).coerceAtLeast(0f)
            val interH = (min(groupBox.bottom, pBox.bottom) - max(groupBox.top, pBox.top)).coerceAtLeast(0f)
            panel to ((interW * interH) / area)
        }.sortedByDescending { it.second }

        val best = overlaps.firstOrNull() ?: return null
        val second = overlaps.getOrNull(1)
        if (best.second < PANEL_CONFIDENT_OVERLAP) return null
        if (second != null && second.second >= PANEL_COMPETING_OVERLAP) return null
        return best.first
    }

    private fun findSpatialInsertionIndex(
        target: DialogueGroup,
        orderedPairs: List<Pair<DialogueGroup, MangaPanel?>>
    ): Int {
        val tCy = (target.boundingBox.top + target.boundingBox.bottom) * 0.5f
        val tCx = (target.boundingBox.left + target.boundingBox.right) * 0.5f
        for ((index, pair) in orderedPairs.withIndex()) {
            val other = pair.first.boundingBox
            val oCy = (other.top + other.bottom) * 0.5f
            val oCx = (other.left + other.right) * 0.5f
            if (hasVerticalTierOverlap(target.boundingBox, other)) {
                if (tCx > oCx) return index
            } else if (tCy < oCy) {
                return index
            }
        }
        return orderedPairs.size
    }

    private fun buildFinalEntries(
        orderedPairs: List<Pair<DialogueGroup, MangaPanel?>>,
        panelsById: Map<String, MangaPanel>,
        forceUncertain: Boolean
    ): ReadingOrderResult {
        val finalGroups = ArrayList<DialogueGroup>(orderedPairs.size)
        val entries = ArrayList<ReadingOrderEntry>(orderedPairs.size)
        var anyUncertain = forceUncertain

        orderedPairs.forEachIndexed { idx, (group, panel) ->
            val order = idx + 1
            val panelObj = panel ?: group.panelId?.let { panelsById[it] }
            val uncertain = forceUncertain ||
                panelObj == null ||
                panelObj.isUncertain ||
                group.reviewStatus == AssociationStatus.NEEDS_REVIEW
            if (uncertain) anyUncertain = true

            val updatedGroup = group.copy(
                dialogueOrder = order,
                panelId = panelObj?.panelId
            )
            finalGroups += updatedGroup
            entries += ReadingOrderEntry(
                panelId = panelObj?.panelId,
                panelOrder = panelObj?.panelOrder ?: 0,
                dialogueGroupId = group.groupId,
                dialogueOrder = order,
                sourceRegionIds = group.orderedRegionIds,
                isUncertain = uncertain
            )
        }

        return ReadingOrderResult(
            orderedGroups = finalGroups,
            entries = entries,
            hasUncertainOrder = anyUncertain
        )
    }

    companion object {
        private const val PANEL_CONFIDENT_OVERLAP = 0.65f
        private const val PANEL_COMPETING_OVERLAP = 0.25f
    }
}
