package com.example.mangatranslator.feature.ocrtesting

import android.content.res.Configuration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.hypot
import com.example.mangatranslator.core.common.MangaTranslatorTopBar
import com.example.mangatranslator.core.common.StatusPill
import com.example.mangatranslator.core.common.StatusTone
import com.example.mangatranslator.core.common.plus
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.OcrOutput
import com.example.mangatranslator.domain.model.OcrResult
import com.example.mangatranslator.domain.model.OcrTextOrientation
import com.example.mangatranslator.domain.model.TextClassification
import com.example.mangatranslator.domain.model.TranslationBatchOutput
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.model.TranslationResult
import com.example.mangatranslator.ui.theme.MangaTranslatorTheme
import java.util.Locale

@Composable
fun OcrTestingScreen(
    viewModel: OcrTestingViewModel,
    onNavigateToModelManagement: () -> Unit,
    onNavigateToTranslationSettings: () -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.onImageSelected(uri)
        }
    }

    OcrTestingContent(
        state = state,
        onPickImage = {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        },
        onSelectTab = viewModel::selectTab,
        onSelectMode = viewModel::selectMode,
        onSelectRegionMode = viewModel::selectRegionMode,
        onUpdateManualCrop = viewModel::updateManualCrop,
        onResetManualCrop = viewModel::resetManualCrop,
        onRunOcr = viewModel::runOcr,
        onCancelOcr = viewModel::cancelOcr,
        onSelectTranslationInputSource = viewModel::selectTranslationInputSource,
        onSelectOcrSourceForTranslation = viewModel::selectOcrSourceForTranslation,
        onSelectTranslationTestMode = viewModel::selectTranslationTestMode,
        onUpdateManualJapaneseText = viewModel::updateManualJapaneseText,
        onUpdateManualPreviousContext = viewModel::updateManualPreviousContext,
        onSetOnlineConsentConfirmed = viewModel::setOnlineConsentConfirmed,
        onRunTranslation = viewModel::runTranslation,
        onCancelTranslation = viewModel::cancelTranslation,
        onSelectPageOcrEngine = viewModel::selectPageOcrEngine,
        onRunPageAnalysis = viewModel::runPageAnalysis,
        onCancelPageAnalysis = viewModel::cancelPageAnalysis,
        onSelectRegion = viewModel::selectRegion,
        onAssignRegionToBubble = viewModel::assignSelectedRegionToBubble,
        onUpdateRegionText = viewModel::updateSelectedRegionText,
        onUpdateRegionClassification = viewModel::updateSelectedRegionClassification,
        onToggleGroupForMerge = viewModel::toggleGroupForMerge,
        onMergeSelectedGroups = viewModel::mergeSelectedGroups,
        onSplitDialogueGroup = viewModel::splitDialogueGroup,
        onMoveGroupOrder = viewModel::moveGroupReadingOrder,
        onUndoPageCorrection = viewModel::undoPageCorrection,
        onResetPageCorrections = viewModel::resetPageCorrections,
        onSavePageSession = viewModel::savePageAnalysisSession,
        onTranslatePage = viewModel::translatePageAnalysis,
        onCancelPageTranslation = viewModel::cancelPageTranslation,
        onDownloadReport = viewModel::downloadDetectionReport,
        onClearExportFeedback = viewModel::clearExportFeedback,
        onOpenModelManagement = onNavigateToModelManagement,
        onOpenTranslationSettings = onNavigateToTranslationSettings,
        onNavigateBack = onNavigateBack,
        modifier = modifier
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OcrTestingContent(
    state: OcrTestingUiState,
    onPickImage: () -> Unit,
    onSelectTab: (TestingWorkspaceTab) -> Unit,
    onSelectMode: (OcrTestMode) -> Unit,
    onSelectRegionMode: (MangaOcrRegionMode) -> Unit,
    onUpdateManualCrop: (NormalizedRect) -> Unit,
    onResetManualCrop: () -> Unit,
    onRunOcr: () -> Unit,
    onCancelOcr: () -> Unit,
    onSelectTranslationInputSource: (TranslationInputSource) -> Unit,
    onSelectOcrSourceForTranslation: (OcrEngineType) -> Unit,
    onSelectTranslationTestMode: (TranslationTestMode) -> Unit,
    onUpdateManualJapaneseText: (String) -> Unit,
    onUpdateManualPreviousContext: (String) -> Unit,
    onSetOnlineConsentConfirmed: (Boolean) -> Unit,
    onRunTranslation: () -> Unit,
    onCancelTranslation: () -> Unit,
    onSelectPageOcrEngine: (OcrEngineType) -> Unit,
    onRunPageAnalysis: () -> Unit,
    onCancelPageAnalysis: () -> Unit,
    onSelectRegion: (String) -> Unit,
    onAssignRegionToBubble: (String?) -> Unit,
    onUpdateRegionText: (String) -> Unit,
    onUpdateRegionClassification: (TextClassification) -> Unit,
    onToggleGroupForMerge: (String) -> Unit,
    onMergeSelectedGroups: () -> Unit,
    onSplitDialogueGroup: (String) -> Unit,
    onMoveGroupOrder: (String, Int) -> Unit,
    onUndoPageCorrection: () -> Unit,
    onResetPageCorrections: () -> Unit,
    onSavePageSession: () -> Unit,
    onTranslatePage: () -> Unit,
    onCancelPageTranslation: () -> Unit,
    onDownloadReport: () -> Unit,
    onClearExportFeedback: () -> Unit,
    onOpenModelManagement: () -> Unit,
    onOpenTranslationSettings: () -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            MangaTranslatorTopBar(
                title = "OCR & Page Testing",
                canNavigateBack = true,
                onNavigateBack = onNavigateBack
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .consumeWindowInsets(innerPadding),
            contentPadding = innerPadding.plus(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "workspace_tabs", contentType = "tabs") {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TestingWorkspaceTab.entries.forEach { tab ->
                        FilterChip(
                            selected = state.activeTab == tab,
                            onClick = { onSelectTab(tab) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }

            state.exportMessage?.let { exportMsg ->
                item(key = "export_success", contentType = "feedback") {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = exportMsg,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            TextButton(onClick = onClearExportFeedback) {
                                Text("Dismiss")
                            }
                        }
                    }
                }
            }

            state.exportErrorMessage?.let { exportErr ->
                item(key = "export_error", contentType = "error") {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = exportErr,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            TextButton(onClick = onClearExportFeedback) {
                                Text("Dismiss")
                            }
                        }
                    }
                }
            }

            if (state.activeTab == TestingWorkspaceTab.QUICK_TEST) {
                item(key = "quick_engine_card", contentType = "quick_controls") {
                    OutlinedCard(
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Engine Selection",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OcrTestMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = state.selectedMode == mode,
                                    onClick = { onSelectMode(mode) },
                                    label = { Text(mode.label) }
                                )
                            }
                        }
                        if (state.selectedMode != OcrTestMode.PADDLE_OCR) {
                            Text(
                                text = "Manga OCR Input Mode",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                MangaOcrRegionMode.entries.forEach { regionMode ->
                                    FilterChip(
                                        selected = state.regionMode == regionMode,
                                        onClick = { onSelectRegionMode(regionMode) },
                                        label = { Text(regionMode.label) }
                                    )
                                }
                            }
                            Text(
                                text = when (state.regionMode) {
                                    MangaOcrRegionMode.AUTO_DETECT_REGIONS ->
                                        "Uses PaddleOCR DBNet to find text boxes on full manga pages, then crops each box for Manga OCR."
                                    MangaOcrRegionMode.MANUAL_CROP ->
                                        "Drag on the preview image to select a single bubble or text line for Manga OCR."
                                    MangaOcrRegionMode.FULL_IMAGE ->
                                        "Sends the entire image directly to Manga OCR (best only for pre-cropped bubbles or lines)."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onPickImage,
                                enabled = !state.isRunning,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(if (state.previewBitmap == null) "Select Image" else "Change Image")
                            }

                            if (state.isRunning) {
                                OutlinedButton(
                                    onClick = onCancelOcr,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Cancel")
                                }
                            } else {
                                Button(
                                    onClick = onRunOcr,
                                    enabled = state.previewBitmap != null,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Run OCR")
                                }
                            }
                        }

                        if (state.reports.isNotEmpty() || state.translationReports.isNotEmpty()) {
                            OutlinedButton(
                                onClick = onDownloadReport,
                                enabled = !state.isExporting,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    if (state.isExporting) {
                                        "Saving Report..."
                                    } else {
                                        "Download Detection Report & Image"
                                    }
                                )
                            }
                        }

                        if (state.isRunning) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = "Status: ${state.processingStatus.label}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            state.errorMessage?.let { err ->
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Text(
                            text = err,
                            modifier = Modifier.padding(14.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            if (state.previewBitmap != null && state.imageWidth > 0 && state.imageHeight > 0) {
                val allBoxes = state.reports
                    .flatMap { it.output?.results.orEmpty() }
                    .mapNotNull { it.boundingBox }
                val isManualCropActive =
                    state.selectedMode != OcrTestMode.PADDLE_OCR &&
                        state.regionMode == MangaOcrRegionMode.MANUAL_CROP

                item {
                    ImagePreviewWithBoxes(
                        bitmap = state.previewBitmap,
                        imageWidth = state.imageWidth,
                        imageHeight = state.imageHeight,
                        boxes = allBoxes,
                        showManualCrop = isManualCropActive,
                        manualCropRect = state.manualCropRect,
                        onUpdateManualCrop = onUpdateManualCrop,
                        onResetManualCrop = onResetManualCrop
                    )
                }
            }

                items(
                    items = state.reports,
                    key = { it.engineType.id },
                    contentType = { "ocr_report" }
                ) { report ->
                    EngineReportCard(
                        report = report,
                        onOpenModelManagement = onOpenModelManagement
                    )
                }

                item(key = "quick_translation_card", contentType = "quick_translation") {
                    TranslationTestingCard(
                        state = state,
                        onSelectInputSource = onSelectTranslationInputSource,
                        onSelectOcrSource = onSelectOcrSourceForTranslation,
                        onSelectMode = onSelectTranslationTestMode,
                        onUpdateManualJapaneseText = onUpdateManualJapaneseText,
                        onUpdateManualPreviousContext = onUpdateManualPreviousContext,
                        onSetOnlineConsentConfirmed = onSetOnlineConsentConfirmed,
                        onRunTranslation = onRunTranslation,
                        onCancelTranslation = onCancelTranslation,
                        onOpenTranslationSettings = onOpenTranslationSettings
                    )
                }

                state.translationErrorMessage?.let { err ->
                    item(key = "quick_trans_err", contentType = "error") {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer
                            )
                        ) {
                            Text(
                                text = err,
                                modifier = Modifier.padding(14.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                items(
                    items = state.translationReports,
                    key = { "tr_${it.engineType.id}" },
                    contentType = { "translation_report" }
                ) { report ->
                    TranslationReportCard(
                        report = report,
                        onOpenTranslationSettings = onOpenTranslationSettings
                    )
                }
            } else {
                item(key = "page_controls", contentType = "page_controls") {
                    PageAnalysisControlCard(
                        state = state,
                        onPickImage = onPickImage,
                        onSelectPageOcrEngine = onSelectPageOcrEngine,
                        onRunPageAnalysis = onRunPageAnalysis,
                        onCancelPageAnalysis = onCancelPageAnalysis,
                        onUndo = onUndoPageCorrection,
                        onReset = onResetPageCorrections,
                        onSaveSession = onSavePageSession,
                        onDownloadReport = onDownloadReport
                    )
                }

                state.pageErrorMessage?.let { err ->
                    item(key = "page_err", contentType = "error") {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer
                            )
                        ) {
                            Text(
                                text = err,
                                modifier = Modifier.padding(14.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                if (state.previewBitmap != null && state.imageWidth > 0 && state.imageHeight > 0) {
                    item(key = "page_overlay_preview", contentType = "page_preview") {
                        PageAnalysisOverlayPreview(
                            bitmap = state.previewBitmap,
                            analysis = state.pageAnalysis,
                            imageWidth = state.imageWidth,
                            imageHeight = state.imageHeight,
                            selectedRegionId = state.selectedRegionId,
                            onSelectRegion = onSelectRegion
                        )
                    }
                }

                state.pageAnalysis?.let { analysis ->
                    item(key = "page_region_inspector", contentType = "inspector") {
                        SelectedRegionInspectorCard(
                            analysis = analysis,
                            selectedRegionId = state.selectedRegionId,
                            onSelectRegion = onSelectRegion,
                            onAssignBubble = onAssignRegionToBubble,
                            onUpdateRegionText = onUpdateRegionText,
                            onUpdateClassification = onUpdateRegionClassification
                        )
                    }

                    if (state.selectedGroupIdsForMerge.size >= 2) {
                        item(key = "merge_action_bar", contentType = "merge_bar") {
                            Button(
                                onClick = onMergeSelectedGroups,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Merge Selected Dialogue Groups (${state.selectedGroupIdsForMerge.size})")
                            }
                        }
                    }

                    val orderedGroups = analysis.orderedDialogueGroups()
                    items(
                        items = orderedGroups,
                        key = { "grp_${it.groupId}" },
                        contentType = { "dialogue_group" }
                    ) { grp ->
                        DialogueGroupReviewCard(
                            group = grp,
                            isCheckedForMerge = grp.groupId in state.selectedGroupIdsForMerge,
                            isFirst = grp.dialogueOrder <= 1,
                            isLast = grp.dialogueOrder >= orderedGroups.size,
                            onToggleMergeSelection = onToggleGroupForMerge,
                            onSplitGroup = onSplitDialogueGroup,
                            onMoveEarlier = { id -> onMoveGroupOrder(id, -1) },
                            onMoveLater = { id -> onMoveGroupOrder(id, 1) }
                        )
                    }

                    item(key = "page_translation_card", contentType = "page_translation") {
                        PageTranslationActionCard(
                            state = state,
                            onSetOnlineConsentConfirmed = onSetOnlineConsentConfirmed,
                            onTranslatePage = onTranslatePage,
                            onCancelPageTranslation = onCancelPageTranslation,
                            onOpenTranslationSettings = onOpenTranslationSettings
                        )
                    }
                }
            }
        }
    }
}

private enum class CropDragHandle {
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    MOVE,
    NEW_RECT
}

@Composable
private fun ImagePreviewWithBoxes(
    bitmap: android.graphics.Bitmap,
    imageWidth: Int,
    imageHeight: Int,
    boxes: List<OcrBoundingBox>,
    showManualCrop: Boolean,
    manualCropRect: NormalizedRect,
    onUpdateManualCrop: (NormalizedRect) -> Unit,
    onResetManualCrop: () -> Unit
) {
    val boxColor = MaterialTheme.colorScheme.primary
    val cropColor = MaterialTheme.colorScheme.tertiary
    val latestCrop by rememberUpdatedState(manualCropRect)
    var dragHandle by remember { mutableStateOf<CropDragHandle?>(null) }
    var dragAnchor by remember { mutableStateOf(Offset.Zero) }

    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (showManualCrop) {
                        "Preview (${imageWidth}x${imageHeight}) • Drag to adjust crop"
                    } else {
                        "Preview (${imageWidth}x${imageHeight})"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (showManualCrop) {
                    TextButton(onClick = onResetManualCrop) {
                        Text("Reset Crop")
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(imageWidth.toFloat() / imageHeight.toFloat())
                    .then(
                        if (showManualCrop) {
                            Modifier.pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val h = size.height.toFloat().coerceAtLeast(1f)
                                        val cur = latestCrop.normalized()
                                        dragAnchor = Offset(
                                            (offset.x / w).coerceIn(0f, 1f),
                                            (offset.y / h).coerceIn(0f, 1f)
                                        )
                                        val hitRadiusPx = 28.dp.toPx()
                                        val tl = Offset(cur.left * w, cur.top * h)
                                        val tr = Offset(cur.right * w, cur.top * h)
                                        val bl = Offset(cur.left * w, cur.bottom * h)
                                        val br = Offset(cur.right * w, cur.bottom * h)
                                        dragHandle = when {
                                            hypot(offset.x - tl.x, offset.y - tl.y) <= hitRadiusPx -> CropDragHandle.TOP_LEFT
                                            hypot(offset.x - tr.x, offset.y - tr.y) <= hitRadiusPx -> CropDragHandle.TOP_RIGHT
                                            hypot(offset.x - bl.x, offset.y - bl.y) <= hitRadiusPx -> CropDragHandle.BOTTOM_LEFT
                                            hypot(offset.x - br.x, offset.y - br.y) <= hitRadiusPx -> CropDragHandle.BOTTOM_RIGHT
                                            dragAnchor.x in cur.left..cur.right && dragAnchor.y in cur.top..cur.bottom -> CropDragHandle.MOVE
                                            else -> CropDragHandle.NEW_RECT
                                        }
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val h = size.height.toFloat().coerceAtLeast(1f)
                                        val posX = (change.position.x / w).coerceIn(0f, 1f)
                                        val posY = (change.position.y / h).coerceIn(0f, 1f)
                                        val minExt = NormalizedRect.MIN_EXTENT
                                        val cur = latestCrop.normalized()
                                        val next = when (dragHandle) {
                                            CropDragHandle.TOP_LEFT -> cur.copy(
                                                left = posX.coerceAtMost(cur.right - minExt),
                                                top = posY.coerceAtMost(cur.bottom - minExt)
                                            )
                                            CropDragHandle.TOP_RIGHT -> cur.copy(
                                                right = posX.coerceAtLeast(cur.left + minExt),
                                                top = posY.coerceAtMost(cur.bottom - minExt)
                                            )
                                            CropDragHandle.BOTTOM_LEFT -> cur.copy(
                                                left = posX.coerceAtMost(cur.right - minExt),
                                                bottom = posY.coerceAtLeast(cur.top + minExt)
                                            )
                                            CropDragHandle.BOTTOM_RIGHT -> cur.copy(
                                                right = posX.coerceAtLeast(cur.left + minExt),
                                                bottom = posY.coerceAtLeast(cur.top + minExt)
                                            )
                                            CropDragHandle.MOVE -> {
                                                val dx = dragAmount.x / w
                                                val dy = dragAmount.y / h
                                                val rectW = cur.right - cur.left
                                                val rectH = cur.bottom - cur.top
                                                val newLeft = (cur.left + dx).coerceIn(0f, 1f - rectW)
                                                val newTop = (cur.top + dy).coerceIn(0f, 1f - rectH)
                                                NormalizedRect(
                                                    left = newLeft,
                                                    top = newTop,
                                                    right = newLeft + rectW,
                                                    bottom = newTop + rectH
                                                )
                                            }
                                            CropDragHandle.NEW_RECT -> NormalizedRect(
                                                left = dragAnchor.x,
                                                top = dragAnchor.y,
                                                right = posX,
                                                bottom = posY
                                            ).normalized()
                                            null -> cur
                                        }
                                        onUpdateManualCrop(next)
                                    },
                                    onDragEnd = { dragHandle = null },
                                    onDragCancel = { dragHandle = null }
                                )
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Selected OCR test image",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
                if (boxes.isNotEmpty() || showManualCrop) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val scaleX = size.width / imageWidth.toFloat()
                        val scaleY = size.height / imageHeight.toFloat()
                        val strokePx = 2.dp.toPx()
                        for (box in boxes) {
                            drawRect(
                                color = boxColor,
                                topLeft = Offset(box.left * scaleX, box.top * scaleY),
                                size = Size(box.width * scaleX, box.height * scaleY),
                                style = Stroke(width = strokePx)
                            )
                        }
                        if (showManualCrop) {
                            val crop = manualCropRect.normalized()
                            val cropLeft = crop.left * size.width
                            val cropTop = crop.top * size.height
                            val cropW = (crop.right - crop.left) * size.width
                            val cropH = (crop.bottom - crop.top) * size.height
                            drawRect(
                                color = cropColor.copy(alpha = 0.14f),
                                topLeft = Offset(cropLeft, cropTop),
                                size = Size(cropW, cropH)
                            )
                            drawRect(
                                color = cropColor,
                                topLeft = Offset(cropLeft, cropTop),
                                size = Size(cropW, cropH),
                                style = Stroke(width = strokePx * 1.25f)
                            )
                            val handleRadius = 5.dp.toPx()
                            listOf(
                                Offset(cropLeft, cropTop),
                                Offset(cropLeft + cropW, cropTop),
                                Offset(cropLeft, cropTop + cropH),
                                Offset(cropLeft + cropW, cropTop + cropH)
                            ).forEach { corner ->
                                drawCircle(color = cropColor, radius = handleRadius, center = corner)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EngineReportCard(
    report: EngineRunReport,
    onOpenModelManagement: () -> Unit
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
                    text = report.engineType.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                when {
                    report.errorMessage != null -> StatusPill("Failed", StatusTone.ERROR)
                    report.output != null -> StatusPill("${report.output.processingTimeMs} ms", StatusTone.POSITIVE)
                }
            }

            report.note?.let { note ->
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (report.errorMessage != null) {
                Text(
                    text = report.errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                OutlinedButton(onClick = onOpenModelManagement) {
                    Text("Open Model Management")
                }
                return@Column
            }

            val output = report.output ?: return@Column
            Text(
                text = buildString {
                    append("Version: ${output.modelVersion ?: "Unknown"}")
                    output.memoryDeltaKb?.let { append(" • Heap delta: ${it} KB") }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider()

            if (output.results.isEmpty()) {
                Text(
                    text = "No Japanese text detected in this image.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                output.results.forEachIndexed { index, item ->
                    RegionResultRow(index = index + 1, result = item)
                    if (index < output.results.lastIndex) {
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun RegionResultRow(
    index: Int,
    result: OcrResult
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = result.text,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium
        )
        val metaParts = buildList {
            add("Region #$index")
            add(result.orientation.name.lowercase().replaceFirstChar { it.uppercase() })
            result.confidence?.let { conf ->
                add(String.format(Locale.US, "Conf: %.1f%%", conf * 100f))
            }
            val box = result.boundingBox
            if (box != null) {
                add(
                    String.format(
                        Locale.US,
                        "Box: [%.0f, %.0f, %.0f, %.0f]",
                        box.left,
                        box.top,
                        box.right,
                        box.bottom
                    )
                )
            } else {
                add("No bounding box")
            }
        }
        Text(
            text = metaParts.joinToString(" • "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun OcrTestingContentPreview() {
    MangaTranslatorTheme(dynamicColor = false) {
        OcrTestingContent(
            state = OcrTestingUiState(
                selectedMode = OcrTestMode.COMPARE_BOTH,
                reports = listOf(
                    EngineRunReport(
                        engineType = OcrEngineType.MANGA_OCR_ONNX,
                        output = OcrOutput(
                            results = listOf(
                                OcrResult(
                                    text = "おはよう",
                                    boundingBox = null,
                                    orientation = OcrTextOrientation.VERTICAL,
                                    confidence = 0.94f
                                )
                            ),
                            processingTimeMs = 420L,
                            engineType = OcrEngineType.MANGA_OCR_ONNX,
                            modelVersion = "1.0.0-int8-kv"
                        )
                    )
                ),
                translationReports = listOf(
                    TranslationRunReport(
                        engineType = TranslationEngineType.OFFLINE_ML_KIT,
                        output = TranslationBatchOutput(
                            results = listOf(
                                TranslationResult(
                                    dialogueId = "manual_1",
                                    originalText = "おはよう",
                                    translatedText = "Good morning"
                                )
                            ),
                            engineType = TranslationEngineType.OFFLINE_ML_KIT,
                            sourceLanguage = com.example.mangatranslator.domain.model.SupportedLanguage.JAPANESE,
                            targetLanguage = com.example.mangatranslator.domain.model.SupportedLanguage.ENGLISH,
                            processingTimeMs = 48L,
                            contextAwareUsed = false,
                            modelIdentifier = "mlkit-translate-17.0.3"
                        )
                    )
                )
            ),
            onPickImage = {},
            onSelectTab = {},
            onSelectMode = {},
            onSelectRegionMode = {},
            onUpdateManualCrop = {},
            onResetManualCrop = {},
            onRunOcr = {},
            onCancelOcr = {},
            onSelectTranslationInputSource = {},
            onSelectOcrSourceForTranslation = {},
            onSelectTranslationTestMode = {},
            onUpdateManualJapaneseText = {},
            onUpdateManualPreviousContext = {},
            onSetOnlineConsentConfirmed = {},
            onRunTranslation = {},
            onCancelTranslation = {},
            onSelectPageOcrEngine = {},
            onRunPageAnalysis = {},
            onCancelPageAnalysis = {},
            onSelectRegion = {},
            onAssignRegionToBubble = {},
            onUpdateRegionText = {},
            onUpdateRegionClassification = {},
            onToggleGroupForMerge = {},
            onMergeSelectedGroups = {},
            onSplitDialogueGroup = {},
            onMoveGroupOrder = { _, _ -> },
            onUndoPageCorrection = {},
            onResetPageCorrections = {},
            onSavePageSession = {},
            onTranslatePage = {},
            onCancelPageTranslation = {},
            onDownloadReport = {},
            onClearExportFeedback = {},
            onOpenModelManagement = {},
            onOpenTranslationSettings = {},
            onNavigateBack = {}
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranslationTestingCard(
    state: OcrTestingUiState,
    onSelectInputSource: (TranslationInputSource) -> Unit,
    onSelectOcrSource: (OcrEngineType) -> Unit,
    onSelectMode: (TranslationTestMode) -> Unit,
    onUpdateManualJapaneseText: (String) -> Unit,
    onUpdateManualPreviousContext: (String) -> Unit,
    onSetOnlineConsentConfirmed: (Boolean) -> Unit,
    onRunTranslation: () -> Unit,
    onCancelTranslation: () -> Unit,
    onOpenTranslationSettings: () -> Unit
) {
    val needsOnlineConsent =
        state.translationTestMode == TranslationTestMode.GEMINI ||
            state.translationTestMode == TranslationTestMode.COMPARE_BOTH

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
                    text = "Translation Testing",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = onOpenTranslationSettings) {
                    Text("Settings")
                }
            }

            Text(
                text = "Dialogue Source",
                style = MaterialTheme.typography.labelLarge
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TranslationInputSource.entries.forEach { src ->
                    FilterChip(
                        selected = state.translationInputSource == src,
                        onClick = { onSelectInputSource(src) },
                        label = { Text(src.label) }
                    )
                }
            }

            if (state.translationInputSource == TranslationInputSource.LATEST_OCR) {
                val availableOcrReports = state.reports.filter { !it.output?.results.isNullOrEmpty() }
                if (availableOcrReports.size > 1) {
                    Text(
                        text = "OCR Engine Output to Translate",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        availableOcrReports.forEach { report ->
                            FilterChip(
                                selected = state.selectedOcrSourceForTranslation == report.engineType,
                                onClick = { onSelectOcrSource(report.engineType) },
                                label = { Text(report.engineType.displayName) }
                            )
                        }
                    }
                } else if (availableOcrReports.isEmpty()) {
                    Text(
                        text = "Run OCR on an image above, or switch to Manual Japanese Text.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                OutlinedTextField(
                    value = state.manualJapaneseText,
                    onValueChange = onUpdateManualJapaneseText,
                    label = { Text("Japanese Dialogue Blocks (1 per line)") },
                    placeholder = { Text("何をしているんだ？\nいや、別に……") },
                    supportingText = {
                        Text("Optional speaker prefix: `Ken: 何をしているんだ？`")
                    },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            OutlinedTextField(
                value = state.manualPreviousContext,
                onValueChange = onUpdateManualPreviousContext,
                label = { Text("Previous Dialogue Context (Gemini only, optional)") },
                placeholder = { Text("さっきまで部屋にいたのか？") },
                minLines = 1,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                text = "Translation Engine",
                style = MaterialTheme.typography.labelLarge
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TranslationTestMode.entries.forEach { mode ->
                    FilterChip(
                        selected = state.translationTestMode == mode,
                        onClick = { onSelectMode(mode) },
                        label = { Text(mode.label) }
                    )
                }
            }

            if (needsOnlineConsent) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = state.onlineConsentConfirmed,
                        onCheckedChange = onSetOnlineConsentConfirmed
                    )
                    Text(
                        text = "Allow sending text above to Google Gemini API (${state.selectedGeminiModelId.ifBlank { "gemini-2.5-flash" }}) — screenshots are never uploaded.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Text(
                    text = "Offline mode uses Google ML Kit on-device (${state.mlKitJapaneseStatus.label}). No text is sent online.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            val hasInput = if (state.translationInputSource == TranslationInputSource.LATEST_OCR) {
                state.reports.any { !it.output?.results.isNullOrEmpty() }
            } else {
                state.manualJapaneseText.isNotBlank()
            }
            val canStart = hasInput && (!needsOnlineConsent || state.onlineConsentConfirmed)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.isTranslating) {
                    LinearProgressIndicator(modifier = Modifier.weight(1f).align(Alignment.CenterVertically))
                    OutlinedButton(onClick = onCancelTranslation) {
                        Text("Cancel")
                    }
                } else {
                    Button(
                        onClick = onRunTranslation,
                        enabled = canStart,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (state.translationTestMode == TranslationTestMode.COMPARE_BOTH) {
                                "Compare Translations"
                            } else {
                                "Translate Dialogue"
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TranslationReportCard(
    report: TranslationRunReport,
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
                    text = report.engineType.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                when {
                    report.errorMessage != null -> StatusPill("Failed", StatusTone.ERROR)
                    report.output != null -> StatusPill("${report.output.processingTimeMs} ms", StatusTone.POSITIVE)
                }
            }

            if (report.errorMessage != null) {
                Text(
                    text = report.errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                OutlinedButton(onClick = onOpenTranslationSettings) {
                    Text("Open Translation Settings")
                }
                return@Column
            }

            val output = report.output ?: return@Column
            val contextLabel = if (output.contextAwareUsed) "Context-aware" else "Block-by-block"
            Text(
                text = "${output.sourceLanguage.displayName} → ${output.targetLanguage.displayName} • " +
                    "${output.modelIdentifier ?: "Unknown model"} • $contextLabel",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider()

            output.results.forEachIndexed { index, item ->
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = buildString {
                            append("[${item.dialogueId}]")
                            if (!item.speakerLabel.isNullOrBlank()) {
                                append(" ${item.speakerLabel}:")
                            }
                            append(" ${item.originalText}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = item.translatedText,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                }
                if (index < output.results.lastIndex) {
                    HorizontalDivider()
                }
            }
        }
    }
}
