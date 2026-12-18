package com.example.mangatranslator.feature.ocrsettings

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mangatranslator.core.common.MangaTranslatorTopBar
import com.example.mangatranslator.core.common.StatusPill
import com.example.mangatranslator.core.common.formatByteSize
import com.example.mangatranslator.core.common.plus
import com.example.mangatranslator.core.common.toStatusTone
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelInfo
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.ui.theme.MangaTranslatorTheme

@Composable
fun OcrSettingsScreen(
    viewModel: OcrSettingsViewModel,
    onNavigateToModelManagement: () -> Unit,
    onNavigateToOcrTesting: () -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    OcrSettingsContent(
        state = state,
        onSelectEngine = viewModel::selectOcrEngine,
        onNavigateToModelManagement = onNavigateToModelManagement,
        onNavigateToOcrTesting = onNavigateToOcrTesting,
        onNavigateBack = onNavigateBack,
        modifier = modifier
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OcrSettingsContent(
    state: OcrSettingsUiState,
    onSelectEngine: (OcrEngineType) -> Unit,
    onNavigateToModelManagement: () -> Unit,
    onNavigateToOcrTesting: () -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            MangaTranslatorTopBar(
                title = "OCR Settings",
                canNavigateBack = true,
                onNavigateBack = onNavigateBack
            )
        }
    ) { innerPadding ->
        if (state.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        val selectedCard = state.engines.firstOrNull { it.isSelected }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .consumeWindowInsets(innerPadding)
                .selectableGroup(),
            contentPadding = innerPadding.plus(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (selectedCard != null && !selectedCard.modelInfo.status.isInstalled) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "${selectedCard.engineType.displayName} requires downloading its model " +
                                    "(${formatByteSize(selectedCard.modelInfo.expectedDownloadBytes)}) before running OCR.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            selectedCard.modelInfo.errorMessage?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            FilledTonalButton(onClick = onNavigateToModelManagement) {
                                Text("Open Model Management")
                            }
                        }
                    }
                }
            }

            state.errorMessage?.let { error ->
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Text(
                            text = error,
                            modifier = Modifier.padding(14.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            items(state.engines, key = { it.engineType.id }) { card ->
                OcrEngineCard(
                    card = card,
                    onSelect = { onSelectEngine(card.engineType) },
                    onOpenModelManagement = onNavigateToModelManagement
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onNavigateToModelManagement,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Model Management")
                    }
                    FilledTonalButton(
                        onClick = onNavigateToOcrTesting,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Test OCR")
                    }
                }
            }
        }
    }
}

@Composable
private fun OcrEngineCard(
    card: OcrEngineCardUi,
    onSelect: () -> Unit,
    onOpenModelManagement: () -> Unit
) {
    val border = if (card.isSelected) {
        BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }

    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = card.isSelected,
                onClick = onSelect,
                role = Role.RadioButton
            ),
        border = border
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    RadioButton(
                        selected = card.isSelected,
                        onClick = null
                    )
                    Text(
                        text = card.engineType.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                StatusPill(
                    label = card.modelInfo.status.label,
                    tone = card.modelInfo.status.toStatusTone()
                )
            }

            Text(
                text = card.engineType.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val sizeLabel = when {
                card.modelInfo.verifiedSizeBytes != null ->
                    "Verified size: ${formatByteSize(card.modelInfo.verifiedSizeBytes)}"
                card.modelInfo.expectedDownloadBytes != null ->
                    "Download size: ${formatByteSize(card.modelInfo.expectedDownloadBytes)}"
                else -> "Model size: Not verified"
            }
            Text(
                text = sizeLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        card.isSelected && card.modelInfo.status.isInstalled -> "Selected • Ready"
                        card.isSelected -> "Selected • Model missing"
                        card.modelInfo.status.isInstalled -> "Tap to select • Installed"
                        else -> "Tap to select"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (card.isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                if (!card.modelInfo.status.isInstalled) {
                    OutlinedButton(onClick = onOpenModelManagement) {
                        Text("Download")
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun OcrSettingsContentPreview() {
    MangaTranslatorTheme(dynamicColor = false) {
        OcrSettingsContent(
            state = OcrSettingsUiState(
                isLoading = false,
                engines = listOf(
                    OcrEngineCardUi(
                        engineType = OcrEngineType.MANGA_OCR_ONNX,
                        isSelected = true,
                        modelInfo = ModelInfo(
                            modelId = ModelId.MANGA_OCR_ONNX,
                            status = ModelStatus.NOT_DOWNLOADED,
                            expectedDownloadBytes = 116_543_105L
                        )
                    ),
                    OcrEngineCardUi(
                        engineType = OcrEngineType.PADDLE_OCR,
                        isSelected = false,
                        modelInfo = ModelInfo(
                            modelId = ModelId.PADDLE_OCR,
                            status = ModelStatus.DOWNLOADED,
                            verifiedSizeBytes = 14_516_184L
                        )
                    )
                )
            ),
            onSelectEngine = {},
            onNavigateToModelManagement = {},
            onNavigateToOcrTesting = {},
            onNavigateBack = {}
        )
    }
}
