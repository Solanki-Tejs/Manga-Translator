package com.example.mangatranslator.engine.page

import com.example.mangatranslator.domain.model.MangaPanel
import com.example.mangatranslator.domain.model.OcrBoundingBox
import kotlin.math.max
import kotlin.math.min

data class PanelDetectionStageResult(
    val panels: List<MangaPanel>,
    val hasUncertainPanels: Boolean
)

/**
 * Detects rectangular/gutter-separated manga panels using recursive longest-span X-Y gutter
 * cuts ordered top-to-bottom and right-to-left (standard Japanese manga layout).
 *
 * When a page has no clear panel gutters (e.g. splash page, overlapping artwork, irregular
 * diagonal framing), marks [PanelDetectionStageResult.hasUncertainPanels] = true instead of
 * forcing an unreliable panel partition.
 */
class PanelDetector {

    private data class GridRegion(val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
        val width: Int get() = x1 - x0 + 1
        val height: Int get() = y1 - y0 + 1
    }

    fun detect(grid: PageAnalysisGrid): PanelDetectionStageResult {
        val w = grid.gridWidth
        val h = grid.gridHeight
        val contentBox = trimOuterWhiteMargins(grid, w, h)
        if (contentBox.width < max(32, w / 5) || contentBox.height < max(32, h / 5)) {
            return PanelDetectionStageResult(
                panels = listOf(
                    MangaPanel(
                        panelId = "pnl_1",
                        panelOrder = 1,
                        boundingBox = OcrBoundingBox(0f, 0f, grid.sourceWidth.toFloat(), grid.sourceHeight.toFloat()),
                        isUncertain = true
                    )
                ),
                hasUncertainPanels = true
            )
        }

        val minPanelW = max(24, (w * MIN_PANEL_AXIS_RATIO).toInt())
        val minPanelH = max(24, (h * MIN_PANEL_AXIS_RATIO).toInt())
        val minGutterPx = max(3, min(w, h) / 140)

        val leaves = mutableListOf<GridRegion>()
        partitionRecursively(
            grid = grid,
            region = contentBox,
            minPanelW = minPanelW,
            minPanelH = minPanelH,
            minGutterPx = minGutterPx,
            depth = 0,
            outLeaves = leaves
        )

        val uncertain = leaves.size <= 1
        val panels = leaves.mapIndexed { idx, reg ->
            MangaPanel(
                panelId = "pnl_${idx + 1}",
                panelOrder = idx + 1,
                boundingBox = grid.toSourceBoundingBox(reg.x0, reg.y0, reg.x1, reg.y1),
                isUncertain = uncertain
            )
        }
        return PanelDetectionStageResult(
            panels = panels,
            hasUncertainPanels = uncertain
        )
    }

    private fun trimOuterWhiteMargins(grid: PageAnalysisGrid, w: Int, h: Int): GridRegion {
        var x0 = 0
        var x1 = w - 1
        var y0 = 0
        var y1 = h - 1

        while (y0 < y1 && rowInkDensity(grid, y0, x0, x1) < 0.005f) y0++
        while (y1 > y0 && rowInkDensity(grid, y1, x0, x1) < 0.005f) y1--
        while (x0 < x1 && colInkDensity(grid, x0, y0, y1) < 0.005f) x0++
        while (x1 > x0 && colInkDensity(grid, x1, y0, y1) < 0.005f) x1--

        return GridRegion(x0, y0, x1, y1)
    }

    private fun partitionRecursively(
        grid: PageAnalysisGrid,
        region: GridRegion,
        minPanelW: Int,
        minPanelH: Int,
        minGutterPx: Int,
        depth: Int,
        outLeaves: MutableList<GridRegion>
    ) {
        if (depth >= MAX_RECURSION_DEPTH || (region.width < minPanelW * 2 && region.height < minPanelH * 2)) {
            outLeaves += region
            return
        }

        val hCut = if (region.height >= minPanelH * 2) {
            findBestHorizontalGutter(grid, region, minPanelH, minGutterPx)
        } else {
            null
        }
        val vCut = if (region.width >= minPanelW * 2) {
            findBestVerticalGutter(grid, region, minPanelW, minGutterPx)
        } else {
            null
        }

        when {
            hCut == null && vCut == null -> {
                outLeaves += region
            }
            // Prefer cutting along the clearer/longer clean gutter first so T-splits & grids resolve accurately.
            hCut != null && (vCut == null || hCut.second >= vCut.second) -> {
                val (splitStart, splitEnd) = hCut.first
                val topRegion = GridRegion(region.x0, region.y0, region.x1, splitStart - 1)
                val bottomRegion = GridRegion(region.x0, splitEnd + 1, region.x1, region.y1)
                if (topRegion.height >= minPanelH && bottomRegion.height >= minPanelH) {
                    // Manga panels progress top-to-bottom across tiers.
                    partitionRecursively(grid, topRegion, minPanelW, minPanelH, minGutterPx, depth + 1, outLeaves)
                    partitionRecursively(grid, bottomRegion, minPanelW, minPanelH, minGutterPx, depth + 1, outLeaves)
                } else {
                    outLeaves += region
                }
            }
            else -> {
                val (splitStart, splitEnd) = vCut!!.first
                val leftRegion = GridRegion(region.x0, region.y0, splitStart - 1, region.y1)
                val rightRegion = GridRegion(splitEnd + 1, region.y0, region.x1, region.y1)
                if (leftRegion.width >= minPanelW && rightRegion.width >= minPanelW) {
                    // Japanese manga panels within a horizontal tier progress RIGHT to LEFT.
                    partitionRecursively(grid, rightRegion, minPanelW, minPanelH, minGutterPx, depth + 1, outLeaves)
                    partitionRecursively(grid, leftRegion, minPanelW, minPanelH, minGutterPx, depth + 1, outLeaves)
                } else {
                    outLeaves += region
                }
            }
        }
    }

    private fun findBestHorizontalGutter(
        grid: PageAnalysisGrid,
        region: GridRegion,
        minPanelH: Int,
        minGutterPx: Int
    ): Pair<Pair<Int, Int>, Int>? {
        val searchY0 = region.y0 + minPanelH
        val searchY1 = region.y1 - minPanelH
        if (searchY0 > searchY1) return null

        var bestBand: Pair<Int, Int>? = null
        var bestScore = -1
        var runStart = -1

        for (y in searchY0..searchY1) {
            val isGutterRow = rowInkDensity(grid, y, region.x0, region.x1) <= MAX_GUTTER_INK_DENSITY
            if (isGutterRow) {
                if (runStart == -1) runStart = y
            } else if (runStart != -1) {
                val runLen = y - runStart
                if (runLen >= minGutterPx &&
                    hasPanelEvidence(grid, GridRegion(region.x0, region.y0, region.x1, runStart - 1), edgeRowY = runStart - 1) &&
                    hasPanelEvidence(grid, GridRegion(region.x0, y, region.x1, region.y1), edgeRowY = y)
                ) {
                    val score = region.width + runLen
                    if (score > bestScore) {
                        bestScore = score
                        bestBand = runStart to (y - 1)
                    }
                }
                runStart = -1
            }
        }
        if (runStart != -1) {
            val runLen = (searchY1 + 1) - runStart
            if (runLen >= minGutterPx &&
                hasPanelEvidence(grid, GridRegion(region.x0, region.y0, region.x1, runStart - 1), edgeRowY = runStart - 1) &&
                hasPanelEvidence(grid, GridRegion(region.x0, searchY1 + 1, region.x1, region.y1), edgeRowY = searchY1 + 1)
            ) {
                val score = region.width + runLen
                if (score > bestScore) {
                    bestScore = score
                    bestBand = runStart to searchY1
                }
            }
        }
        return bestBand?.let { it to bestScore }
    }

    private fun findBestVerticalGutter(
        grid: PageAnalysisGrid,
        region: GridRegion,
        minPanelW: Int,
        minGutterPx: Int
    ): Pair<Pair<Int, Int>, Int>? {
        val searchX0 = region.x0 + minPanelW
        val searchX1 = region.x1 - minPanelW
        if (searchX0 > searchX1) return null

        var bestBand: Pair<Int, Int>? = null
        var bestScore = -1
        var runStart = -1

        for (x in searchX0..searchX1) {
            val isGutterCol = colInkDensity(grid, x, region.y0, region.y1) <= MAX_GUTTER_INK_DENSITY
            if (isGutterCol) {
                if (runStart == -1) runStart = x
            } else if (runStart != -1) {
                val runLen = x - runStart
                if (runLen >= minGutterPx &&
                    hasPanelEvidence(grid, GridRegion(region.x0, region.y0, runStart - 1, region.y1), edgeColX = runStart - 1) &&
                    hasPanelEvidence(grid, GridRegion(x, region.y0, region.x1, region.y1), edgeColX = x)
                ) {
                    val score = region.height + runLen
                    if (score > bestScore) {
                        bestScore = score
                        bestBand = runStart to (x - 1)
                    }
                }
                runStart = -1
            }
        }
        if (runStart != -1) {
            val runLen = (searchX1 + 1) - runStart
            if (runLen >= minGutterPx &&
                hasPanelEvidence(grid, GridRegion(region.x0, region.y0, runStart - 1, region.y1), edgeColX = runStart - 1) &&
                hasPanelEvidence(grid, GridRegion(searchX1 + 1, region.y0, region.x1, region.y1), edgeColX = searchX1 + 1)
            ) {
                val score = region.height + runLen
                if (score > bestScore) {
                    bestScore = score
                    bestBand = runStart to searchX1
                }
            }
        }
        return bestBand?.let { it to bestScore }
    }

    private fun hasPanelEvidence(
        grid: PageAnalysisGrid,
        region: GridRegion,
        edgeRowY: Int? = null,
        edgeColX: Int? = null
    ): Boolean {
        val w = grid.gridWidth
        val total = region.width * region.height
        if (total <= 0) return false

        // Check if a drawn panel border line runs near the cut boundary.
        val hasEdgeFrame = when {
            edgeRowY != null -> {
                val yMin = max(region.y0, edgeRowY - 6)
                val yMax = min(region.y1, edgeRowY + 6)
                (yMin..yMax).any { y -> rowInkDensity(grid, y, region.x0, region.x1) >= MIN_FRAME_LINE_DENSITY }
            }
            edgeColX != null -> {
                val xMin = max(region.x0, edgeColX - 6)
                val xMax = min(region.x1, edgeColX + 6)
                (xMin..xMax).any { x -> colInkDensity(grid, x, region.y0, region.y1) >= MIN_FRAME_LINE_DENSITY }
            }
            else -> false
        }
        if (hasEdgeFrame) return true

        // Fallback for borderless panels with dense artwork inside rather than sparse floating bubbles.
        var inkCount = 0
        val step = if (total > 20_000) 2 else 1
        var sampled = 0
        var y = region.y0
        while (y <= region.y1) {
            val row = y * w
            var x = region.x0
            while (x <= region.x1) {
                sampled++
                if (grid.inkMask[row + x] || grid.darkMask[row + x]) inkCount++
                x += step
            }
            y += step
        }
        return inkCount.toFloat() / sampled.coerceAtLeast(1).toFloat() >= MIN_ARTWORK_PANEL_DENSITY
    }

    private fun rowInkDensity(grid: PageAnalysisGrid, y: Int, x0: Int, x1: Int): Float {
        val row = y * grid.gridWidth
        var ink = 0
        for (x in x0..x1) {
            if (grid.inkMask[row + x] || grid.darkMask[row + x]) ink++
        }
        return ink.toFloat() / (x1 - x0 + 1).coerceAtLeast(1).toFloat()
    }

    private fun colInkDensity(grid: PageAnalysisGrid, x: Int, y0: Int, y1: Int): Float {
        val w = grid.gridWidth
        var ink = 0
        for (y in y0..y1) {
            val idx = y * w + x
            if (grid.inkMask[idx] || grid.darkMask[idx]) ink++
        }
        return ink.toFloat() / (y1 - y0 + 1).coerceAtLeast(1).toFloat()
    }

    companion object {
        private const val MIN_PANEL_AXIS_RATIO = 0.14f
        private const val MAX_GUTTER_INK_DENSITY = 0.025f
        private const val MIN_FRAME_LINE_DENSITY = 0.35f
        private const val MIN_ARTWORK_PANEL_DENSITY = 0.08f
        private const val MAX_RECURSION_DEPTH = 4
    }
}
