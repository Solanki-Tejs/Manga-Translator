package com.example.mangatranslator.feature.ocrtesting

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mangatranslator.core.common.StatusPill
import com.example.mangatranslator.core.common.StatusTone
import com.example.mangatranslator.domain.model.AssociationStatus
import com.example.mangatranslator.domain.model.DetectedOcrRegion
import com.example.mangatranslator.domain.model.DialogueGroup
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.PageAnalysisResult
import com.example.mangatranslator.domain.model.TextClassification
import com.example.mangatranslator.domain.model.TranslationEngineType
import java.util.Locale

private val ColorConfirmed = Color(0xFF1B8A5A)
private val ColorPossible = Color(0xFFC77700)
private val ColorUnassigned = Color(0xFFB3261E)
private val ColorNeedsReview = Color(0xFF8E24AA)
private val ColorBubble = Color(0xFF0277BD)
private val ColorPanel = Color(0xFF607D8B)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PageAnalysisControlCard(
    state: OcrTestingUiState,
    onPickImage: () -> Unit,
    onSelectPageOcrEngine: (OcrEngineType) -> Unit,
    onRunPageAnalysis: () -> Unit,
    onCancelPageAnalysis: () -> Unit,
    onUndo: () -> Unit,
    onReset: () -> Unit,
    onSaveSession: () -> Unit,
    onDownloadReport: () -> Unit
) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Manga Page Understanding",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Detects text regions, speech bubbles, dialogue groups, panels, and Japanese reading order.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OcrEngineType.entries.forEach { engineType ->
                    FilterChip(
                        selected = state.pageOcrEngine == engineType,
                        onClick = { onSelectPageOcrEngine(engineType) },
                        label = { Text(engineType.displayName) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onPickImage,
                    enabled = !state.isAnalyzingPage,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (state.previewBitmap == null) "Select Page" else "Change Page")
                }
                if (state.isAnalyzingPage) {
                    OutlinedButton(
                        onClick = onCancelPageAnalysis,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel")
                    }
                } else {
                    Button(
                        onClick = onRunPageAnalysis,
                        enabled = state.previewBitmap != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Analyze Page")
                    }
                }
            }

            if (state.isAnalyzingPage) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            state.pageStatusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            state.pageAnalysis?.let { analysis ->
                HorizontalDivider()
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusPill("${analysis.workingRegions.size} Regions", StatusTone.NEUTRAL)
                    StatusPill("${analysis.bubbleCandidates.size} Bubbles", StatusTone.NEUTRAL)
                    StatusPill("${analysis.dialogueGroups.size} Groups", StatusTone.POSITIVE)
                    StatusPill("${analysis.panels.size} Panels", StatusTone.NEUTRAL)
                    if (analysis.hasUncertainReadingOrder || analysis.hasUncertainPanels) {
                        StatusPill("Review Flagged", StatusTone.WARNING)
                    }
                    if (analysis.isSavedInSession) {
                        StatusPill("Saved in Session", StatusTone.POSITIVE)
                    }
                }
                Text(
                    text = "Timings: image ${analysis.timings.imageAnalysisMs}ms • det ${analysis.timings.textDetectionMs}ms • " +
                        "rec ${analysis.timings.ocrRecognitionMs}ms • bubbles ${analysis.timings.bubbleDetectionMs}ms • " +
                        "panels ${analysis.timings.panelDetectionMs}ms • total ${analysis.timings.totalMs}ms",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onUndo,
                        enabled = state.pageUndoCount > 0
                    ) {
                        Text("Undo (${state.pageUndoCount})")
                    }
                    OutlinedButton(onClick = onReset) {
                        Text("Reset OCR")
                    }
                    Button(onClick = onSaveSession) {
                        Text(if (analysis.isSavedInSession) "Saved" else "Save Session")
                    }
                    OutlinedButton(
                        onClick = onDownloadReport,
                        enabled = !state.isExporting
                    ) {
                        Text(if (state.isExporting) "Saving..." else "Download Info")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PageAnalysisOverlayPreview(
    bitmap: Bitmap,
    analysis: PageAnalysisResult?,
    imageWidth: Int,
    imageHeight: Int,
    selectedRegionId: String?,
    onSelectRegion: (String) -> Unit
) {
    val selectedStrokeColor = MaterialTheme.colorScheme.primary
    val badgeBg = MaterialTheme.colorScheme.inverseSurface
    val badgeFg = MaterialTheme.colorScheme.inverseOnSurface
    val textMeasurer = rememberTextMeasurer()
    val latestRegions by rememberUpdatedState(analysis?.workingRegions.orEmpty())

    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = if (analysis != null) {
                    "Page Visualization (${imageWidth}x${imageHeight}) • Tap region to inspect or edit"
                } else {
                    "Page Preview (${imageWidth}x${imageHeight})"
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(imageWidth.toFloat() / imageHeight.toFloat())
                    .then(
                        if (analysis != null) {
                            Modifier.pointerInput(analysis.workingRegions.size) {
                                detectTapGestures { tap ->
                                    val scaleX = imageWidth.toFloat() / size.width.toFloat().coerceAtLeast(1f)
                                    val scaleY = imageHeight.toFloat() / size.height.toFloat().coerceAtLeast(1f)
                                    val imgX = tap.x * scaleX
                                    val imgY = tap.y * scaleY
                                    val hit = latestRegions
                                        .filter {
                                            val b = it.boundingBox
                                            imgX in (b.left - 16f)..(b.right + 16f) &&
                                                imgY in (b.top - 16f)..(b.bottom + 16f)
                                        }
                                        .minByOrNull { it.boundingBox.width * it.boundingBox.height }
                                    if (hit != null) {
                                        onSelectRegion(hit.regionId)
                                    }
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Manga page analysis visualization",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
                if (analysis != null) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val scaleX = size.width / imageWidth.toFloat()
                        val scaleY = size.height / imageHeight.toFloat()
                        val thinStroke = 1.5.dp.toPx()
                        val regionStroke = 2.dp.toPx()
                        val selectedStroke = 3.dp.toPx()
                        val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)

                        // 1. Panels
                        analysis.panels.forEach { panel ->
                            val b = panel.boundingBox
                            drawRect(
                                color = ColorPanel.copy(alpha = 0.75f),
                                topLeft = Offset(b.left * scaleX, b.top * scaleY),
                                size = Size(b.width * scaleX, b.height * scaleY),
                                style = Stroke(width = thinStroke, pathEffect = dash)
                            )
                        }

                        // 2. Speech bubble candidates
                        analysis.bubbleCandidates.forEach { bubble ->
                            val b = bubble.boundingBox
                            drawRect(
                                color = ColorBubble.copy(alpha = 0.85f),
                                topLeft = Offset(b.left * scaleX, b.top * scaleY),
                                size = Size(b.width * scaleX, b.height * scaleY),
                                style = Stroke(width = thinStroke)
                            )
                        }

                        // 3. OCR Text regions colored by status + selection
                        analysis.workingRegions.forEach { region ->
                            val b = region.boundingBox
                            val isSelected = region.regionId == selectedRegionId
                            val statusColor = when (region.associationStatus) {
                                AssociationStatus.CONFIRMED -> ColorConfirmed
                                AssociationStatus.POSSIBLE -> ColorPossible
                                AssociationStatus.UNASSIGNED -> ColorUnassigned
                                AssociationStatus.NEEDS_REVIEW -> ColorNeedsReview
                            }
                            if (isSelected) {
                                drawRect(
                                    color = selectedStrokeColor.copy(alpha = 0.16f),
                                    topLeft = Offset(b.left * scaleX, b.top * scaleY),
                                    size = Size(b.width * scaleX, b.height * scaleY)
                                )
                            }
                            drawRect(
                                color = if (isSelected) selectedStrokeColor else statusColor,
                                topLeft = Offset(b.left * scaleX, b.top * scaleY),
                                size = Size(b.width * scaleX, b.height * scaleY),
                                style = Stroke(width = if (isSelected) selectedStroke else regionStroke)
                            )
                        }

                        // 4. Reading-order numbered badges per dialogue group
                        analysis.orderedDialogueGroups().forEach { grp ->
                            val b = grp.boundingBox
                            val badgeCenterX = (b.right * scaleX - 10.dp.toPx()).coerceIn(10.dp.toPx(), size.width - 10.dp.toPx())
                            val badgeCenterY = (b.top * scaleY + 10.dp.toPx()).coerceIn(10.dp.toPx(), size.height - 10.dp.toPx())
                            drawCircle(
                                color = badgeBg,
                                radius = 9.dp.toPx(),
                                center = Offset(badgeCenterX, badgeCenterY)
                            )
                            val labelLayout = textMeasurer.measure(
                                text = grp.dialogueOrder.toString(),
                                style = TextStyle(color = badgeFg, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            )
                            drawText(
                                textLayoutResult = labelLayout,
                                topLeft = Offset(
                                    badgeCenterX - labelLayout.size.width / 2f,
                                    badgeCenterY - labelLayout.size.height / 2f
                                )
                            )
                        }
                    }
                }
            }

            if (analysis != null) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    LegendDot("Confirmed", ColorConfirmed)
                    LegendDot("Possible", ColorPossible)
                    LegendDot("Unassigned", ColorUnassigned)
                    LegendDot("Needs Review", ColorNeedsReview)
                    LegendDot("Bubble", ColorBubble)
                    LegendDot("Panel", ColorPanel)
                }
            }
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color = color, shape = CircleShape)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SelectedRegionInspectorCard(
    analysis: PageAnalysisResult,
    selectedRegionId: String?,
    onSelectRegion: (String) -> Unit,
    onAssignBubble: (String?) -> Unit,
    onUpdateRegionText: (String) -> Unit,
    onUpdateClassification: (TextClassification) -> Unit
) {
    val region = analysis.workingRegions.firstOrNull { it.regionId == selectedRegionId }
        ?: analysis.workingRegions.firstOrNull()
        ?: return
    val originalRegion = analysis.originalOcrRegions.firstOrNull { it.regionId == region.regionId }

    var draftText by rememberSaveable(region.regionId, region.text) {
        mutableStateOf(region.text)
    }

    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Region Inspector (${region.regionId})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                StatusPill(
                    label = region.associationStatus.label,
                    tone = when (region.associationStatus) {
                        AssociationStatus.CONFIRMED -> StatusTone.POSITIVE
                        AssociationStatus.POSSIBLE, AssociationStatus.NEEDS_REVIEW -> StatusTone.WARNING
                        AssociationStatus.UNASSIGNED -> StatusTone.ERROR
                    }
                )
            }

            if (analysis.workingRegions.size > 1) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    analysis.workingRegions.forEach { r ->
                        FilterChip(
                            selected = r.regionId == region.regionId,
                            onClick = { onSelectRegion(r.regionId) },
                            label = { Text(r.regionId) }
                        )
                    }
                }
            }

            originalRegion?.let { orig ->
                Text(
                    text = "Original OCR (immutable): ${orig.text}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            OutlinedTextField(
                value = draftText,
                onValueChange = { draftText = it },
                label = { Text("Corrected Japanese Text") },
                singleLine = false,
                minLines = 1,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Button(
                    onClick = { onUpdateRegionText(draftText) },
                    enabled = draftText.trim() != region.text && draftText.isNotBlank()
                ) {
                    Text("Apply Text Edit")
                }
            }

            Text(
                text = "Text Classification",
                style = MaterialTheme.typography.labelLarge
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TextClassification.entries.forEach { cls ->
                    FilterChip(
                        selected = region.classification == cls,
                        onClick = { onUpdateClassification(cls) },
                        label = { Text(cls.label) }
                    )
                }
            }

            Text(
                text = "Speech Bubble Association",
                style = MaterialTheme.typography.labelLarge
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = region.associatedBubbleId == null,
                    onClick = { onAssignBubble(null) },
                    label = { Text("Unassigned") }
                )
                analysis.bubbleCandidates.forEach { bubble ->
                    val encPct = String.format(Locale.US, "%.0f%%", bubble.geometryMetrics.enclosureRatio * 100f)
                    FilterChip(
                        selected = region.associatedBubbleId == bubble.bubbleId,
                        onClick = { onAssignBubble(bubble.bubbleId) },
                        label = { Text("${bubble.bubbleId} (${bubble.bubbleType.label}, enc $encPct)") }
                    )
                }
            }
        }
    }
}

@Composable
fun DialogueGroupReviewCard(
    group: DialogueGroup,
    isCheckedForMerge: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    onToggleMergeSelection: (String) -> Unit,
    onSplitGroup: (String) -> Unit,
    onMoveEarlier: (String) -> Unit,
    onMoveLater: (String) -> Unit
) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = isCheckedForMerge,
                        onCheckedChange = { onToggleMergeSelection(group.groupId) }
                    )
                    Text(
                        text = "#${group.dialogueOrder} • ${group.groupId}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                StatusPill(
                    label = group.reviewStatus.label,
                    tone = when (group.reviewStatus) {
                        AssociationStatus.CONFIRMED -> StatusTone.POSITIVE
                        AssociationStatus.POSSIBLE, AssociationStatus.NEEDS_REVIEW -> StatusTone.WARNING
                        AssociationStatus.UNASSIGNED -> StatusTone.ERROR
                    }
                )
            }

            Text(
                text = group.combinedJapaneseText,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "Regions: ${group.orderedRegionIds.joinToString(", ")} • " +
                    "Bubble: ${group.associatedBubbleId ?: "None"} • " +
                    "Panel: ${group.panelId ?: "Uncertain"} • ${group.classification.label}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { onMoveEarlier(group.groupId) },
                    enabled = !isFirst
                ) {
                    Text("Order ↑")
                }
                OutlinedButton(
                    onClick = { onMoveLater(group.groupId) },
                    enabled = !isLast
                ) {
                    Text("Order ↓")
                }
                if (group.orderedRegionIds.size > 1) {
                    TextButton(onClick = { onSplitGroup(group.groupId) }) {
                        Text("Split")
                    }
                }
            }
        }
    }
}

@Composable
fun PageTranslationActionCard(
    state: OcrTestingUiState,
    onSetOnlineConsentConfirmed: (Boolean) -> Unit,
    onTranslatePage: () -> Unit,
    onCancelPageTranslation: () -> Unit,
    onOpenTranslationSettings: () -> Unit
) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Page Translation (Ordered Groups)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onOpenTranslationSettings) {
                    Text("Settings")
                }
            }

            if (state.geminiConfigStatus != com.example.mangatranslator.domain.model.GeminiConfigStatus.API_KEY_MISSING) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = state.onlineConsentConfirmed,
                        onCheckedChange = onSetOnlineConsentConfirmed
                    )
                    Text(
                        text = "Allow sending ordered page dialogue to Gemini API if Gemini is active (screenshots never uploaded).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (state.isTranslatingPage) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LinearProgressIndicator(modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = onCancelPageTranslation) {
                        Text("Cancel")
                    }
                }
            } else {
                Button(
                    onClick = onTranslatePage,
                    enabled = !state.pageAnalysis?.dialogueGroups.isNullOrEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Translate Ordered Dialogue")
                }
            }

            state.pageTranslationReport?.let { report ->
                HorizontalDivider()
                if (report.errorMessage != null) {
                    Text(
                        text = report.errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    val out = report.output
                    if (out != null) {
                        val ctx = if (out.contextAwareUsed) "Context-aware" else "Block-by-block"
                        Text(
                            text = "${out.engineType.displayName} • ${out.processingTimeMs} ms • $ctx",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        out.results.forEachIndexed { idx, res ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "#${idx + 1} [${res.dialogueId}] ${res.originalText}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = res.translatedText,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            if (idx < out.results.lastIndex) HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}
