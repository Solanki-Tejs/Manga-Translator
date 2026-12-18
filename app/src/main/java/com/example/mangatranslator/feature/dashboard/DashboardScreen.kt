package com.example.mangatranslator.feature.dashboard

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mangatranslator.core.common.MangaTranslatorTopBar
import com.example.mangatranslator.core.common.StatusPill
import com.example.mangatranslator.core.common.StatusTone
import com.example.mangatranslator.core.common.plus
import com.example.mangatranslator.core.common.toStatusTone
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.ui.theme.MangaTranslatorTheme

@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    onNavigateToOcrSettings: () -> Unit,
    onNavigateToTranslationSettings: () -> Unit,
    onNavigateToModelManagement: () -> Unit,
    onNavigateToOcrTesting: () -> Unit,
    onNavigateToAppSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    DashboardContent(
        state = state,
        onStartScreenTranslation = viewModel::onStartScreenTranslationClicked,
        onDismissDeferredCaptureDialog = viewModel::onDismissDeferredCaptureDialog,
        onNavigateToOcrSettings = onNavigateToOcrSettings,
        onNavigateToTranslationSettings = onNavigateToTranslationSettings,
        onNavigateToModelManagement = onNavigateToModelManagement,
        onNavigateToOcrTesting = onNavigateToOcrTesting,
        onNavigateToAppSettings = onNavigateToAppSettings,
        modifier = modifier
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardContent(
    state: DashboardUiState,
    onStartScreenTranslation: () -> Unit,
    onDismissDeferredCaptureDialog: () -> Unit,
    onNavigateToOcrSettings: () -> Unit,
    onNavigateToTranslationSettings: () -> Unit,
    onNavigateToModelManagement: () -> Unit,
    onNavigateToOcrTesting: () -> Unit,
    onNavigateToAppSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            MangaTranslatorTopBar(
                title = "MangaTranslator",
                canNavigateBack = false,
                onNavigateBack = {}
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

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .consumeWindowInsets(innerPadding),
            contentPadding = innerPadding.plus(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            state.errorMessage?.let { error ->
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Text(
                            text = error,
                            modifier = Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            item {
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Screen Translation",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Hybrid pipeline combining your selected OCR and translation engines.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onStartScreenTranslation,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PlayArrow,
                                contentDescription = null
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Start Screen Translation")
                        }
                    }
                }
            }

            item {
                OcrSummaryCard(
                    engineName = state.selectedOcrEngine.displayName,
                    statusLabel = state.ocrModelStatus.label,
                    statusTone = state.ocrModelStatus.toStatusTone(),
                    onChangeEngine = onNavigateToOcrSettings
                )
            }

            item {
                TranslationSummaryCard(
                    state = state,
                    onChangeEngine = onNavigateToTranslationSettings
                )
            }

            item {
                Text(
                    text = "Configuration",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NavigationTile(
                        title = "OCR Settings",
                        subtitle = "Choose Manga OCR ONNX or PaddleOCR",
                        icon = Icons.Outlined.DocumentScanner,
                        onClick = onNavigateToOcrSettings
                    )
                    NavigationTile(
                        title = "Translation Settings",
                        subtitle = "Configure Gemini online or ML Kit offline translation",
                        icon = Icons.Outlined.Translate,
                        onClick = onNavigateToTranslationSettings
                    )
                    NavigationTile(
                        title = "Model Management",
                        subtitle = "Download, verify, or remove OCR models",
                        icon = Icons.Outlined.DownloadForOffline,
                        onClick = onNavigateToModelManagement
                    )
                    NavigationTile(
                        title = "OCR Testing",
                        subtitle = "Run and compare Manga OCR and PaddleOCR on an image",
                        icon = Icons.Outlined.Science,
                        onClick = onNavigateToOcrTesting
                    )
                    NavigationTile(
                        title = "App Settings",
                        subtitle = "Languages, honorifics, context, caching, and quality",
                        icon = Icons.Outlined.Settings,
                        onClick = onNavigateToAppSettings
                    )
                }
            }
        }
    }

    if (state.showDeferredCaptureDialog) {
        AlertDialog(
            onDismissRequest = onDismissDeferredCaptureDialog,
            title = { Text("Screen Capture Not Yet Available") },
            text = {
                Text(
                    "Phase 1 establishes the hybrid engine settings and configuration foundation. " +
                        "OCR model integration (Phase 2), translation providers (Phase 3), and " +
                        "MediaProjection screen capture with floating overlay rendering (Phase 5) " +
                        "will be enabled in upcoming phases."
                )
            },
            confirmButton = {
                TextButton(onClick = onDismissDeferredCaptureDialog) {
                    Text("OK")
                }
            }
        )
    }
}

@Composable
private fun OcrSummaryCard(
    engineName: String,
    statusLabel: String,
    statusTone: StatusTone,
    onChangeEngine: () -> Unit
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
                    text = "OCR Engine",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                StatusPill(label = statusLabel, tone = statusTone)
            }
            Text(
                text = engineName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                FilledTonalButton(onClick = onChangeEngine) {
                    Text("Change Engine")
                }
            }
        }
    }
}

@Composable
private fun TranslationSummaryCard(
    state: DashboardUiState,
    onChangeEngine: () -> Unit
) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val statusLabel: String
            val statusTone: StatusTone
            val detailText: String

            when (state.selectedTranslationEngine) {
                TranslationEngineType.ONLINE_GEMINI -> {
                    statusLabel = state.geminiConfigStatus.label
                    statusTone = state.geminiConfigStatus.toStatusTone()
                    detailText = "Provider: Gemini (Online AI)"
                }

                TranslationEngineType.OFFLINE_ML_KIT -> {
                    val allReady =
                        state.mlKitJapaneseStatus.isInstalled && state.mlKitEnglishStatus.isInstalled
                    statusLabel = if (allReady) "Models Installed" else "Models Not Downloaded"
                    statusTone = if (allReady) StatusTone.POSITIVE else StatusTone.NEUTRAL
                    detailText = "Japanese: ${state.mlKitJapaneseStatus.label} • English: ${state.mlKitEnglishStatus.label}"
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Translation Engine",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                StatusPill(label = statusLabel, tone = statusTone)
            }
            Text(
                text = state.selectedTranslationEngine.displayName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = detailText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                FilledTonalButton(onClick = onChangeEngine) {
                    Text("Change Engine")
                }
            }
        }
    }
}

@Composable
private fun NavigationTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    OutlinedCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun DashboardContentPreview() {
    MangaTranslatorTheme(dynamicColor = false) {
        DashboardContent(
            state = DashboardUiState(isLoading = false),
            onStartScreenTranslation = {},
            onDismissDeferredCaptureDialog = {},
            onNavigateToOcrSettings = {},
            onNavigateToTranslationSettings = {},
            onNavigateToModelManagement = {},
            onNavigateToOcrTesting = {},
            onNavigateToAppSettings = {}
        )
    }
}
