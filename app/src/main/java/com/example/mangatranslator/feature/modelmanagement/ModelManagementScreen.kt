package com.example.mangatranslator.feature.modelmanagement

import android.content.res.Configuration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.example.mangatranslator.ui.theme.MangaTranslatorTheme

@Composable
fun ModelManagementScreen(
    viewModel: ModelManagementViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val backupTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.backupModelsToFolder(uri)
        }
    }
    val restoreTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.restoreModelsFromFolder(uri)
        }
    }

    ModelManagementContent(
        state = state,
        onDownloadModel = viewModel::downloadModel,
        onCancelDownload = viewModel::cancelDownload,
        onDeleteModel = viewModel::deleteModel,
        onBackupModelsToFolder = { backupTreeLauncher.launch(null) },
        onRestoreModelsFromFolder = { restoreTreeLauncher.launch(null) },
        onClearMessages = viewModel::clearMessages,
        onNavigateBack = onNavigateBack,
        modifier = modifier
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelManagementContent(
    state: ModelManagementUiState,
    onDownloadModel: (ModelId) -> Unit,
    onCancelDownload: (ModelId) -> Unit,
    onDeleteModel: (ModelId) -> Unit,
    onClearMessages: () -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    onBackupModelsToFolder: () -> Unit = {},
    onRestoreModelsFromFolder: () -> Unit = {}
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            MangaTranslatorTopBar(
                title = "Model Management",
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

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .consumeWindowInsets(innerPadding),
            contentPadding = innerPadding.plus(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Text(
                        text = "OCR models are downloaded explicitly on demand, verified via SHA-256, " +
                            "and stored in app-private storage. Offline ML Kit translation models are managed explicitly via Google ML Kit.",
                        modifier = Modifier.padding(14.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }

            state.actionMessage?.let { msg ->
                item {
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
                                text = msg,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            TextButton(onClick = onClearMessages) {
                                Text("Dismiss")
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
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = error,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            TextButton(onClick = onClearMessages) {
                                Text("Dismiss")
                            }
                        }
                    }
                }
            }

            items(state.models, key = { it.modelId.name }) { modelInfo ->
                ModelStatusCard(
                    modelInfo = modelInfo,
                    onDownload = { onDownloadModel(modelInfo.modelId) },
                    onCancel = { onCancelDownload(modelInfo.modelId) },
                    onDelete = { onDeleteModel(modelInfo.modelId) }
                )
            }

            if (state.supportsFolderBackup) {
                item {
                    OutlinedCard(
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Local Backup & Offline Restore",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Save verified OCR models to a folder (e.g. Downloads) so future reinstalls restore offline with SHA-256 verification without re-downloading.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (state.isTransferringBackup) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onBackupModelsToFolder,
                                    enabled = !state.isTransferringBackup,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Backup to Folder")
                                }
                                Button(
                                    onClick = onRestoreModelsFromFolder,
                                    enabled = !state.isTransferringBackup,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Restore Offline")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelStatusCard(
    modelInfo: ModelInfo,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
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
                    text = modelInfo.modelId.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                StatusPill(
                    label = modelInfo.status.label,
                    tone = modelInfo.status.toStatusTone()
                )
            }

            if (modelInfo.statusNote.isNotBlank()) {
                Text(
                    text = modelInfo.statusNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (modelInfo.status == ModelStatus.DOWNLOADING) {
                val progress = modelInfo.downloadProgress
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (progress != null) {
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    val total = modelInfo.expectedDownloadBytes
                    val progressText = if (total != null) {
                        "${formatByteSize(modelInfo.downloadedBytes)} / ${formatByteSize(total)}"
                    } else {
                        formatByteSize(modelInfo.downloadedBytes)
                    }
                    Text(
                        text = progressText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider()

            MetadataRow(
                label = "Version",
                value = modelInfo.version ?: "Not installed"
            )
            MetadataRow(
                label = "Size",
                value = when {
                    modelInfo.verifiedSizeBytes != null -> "${formatByteSize(modelInfo.verifiedSizeBytes)} (Verified)"
                    modelInfo.expectedDownloadBytes != null -> "${formatByteSize(modelInfo.expectedDownloadBytes)} (Download)"
                    else -> "Not verified"
                }
            )
            modelInfo.license?.let { license ->
                MetadataRow(label = "License", value = license)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) {
                if (modelInfo.status == ModelStatus.DOWNLOADING) {
                    OutlinedButton(onClick = onCancel) {
                        Text("Cancel")
                    }
                } else {
                    if (modelInfo.deleteAvailable) {
                        OutlinedButton(onClick = onDelete) {
                            Text("Delete")
                        }
                    }
                    if (modelInfo.downloadAvailable) {
                        Button(onClick = onDownload) {
                            val label = when (modelInfo.status) {
                                ModelStatus.FAILED -> "Retry Download"
                                ModelStatus.UPDATE_AVAILABLE -> "Update"
                                else -> "Download"
                            }
                            Text(label)
                        }
                    } else if (!modelInfo.status.isInstalled) {
                        OutlinedButton(onClick = {}, enabled = false) {
                            Text("Available in ${modelInfo.modelId.targetPhase}")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetadataRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
    }
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ModelManagementContentPreview() {
    MangaTranslatorTheme(dynamicColor = false) {
        ModelManagementContent(
            state = ModelManagementUiState(
                isLoading = false,
                models = listOf(
                    ModelInfo(
                        modelId = ModelId.MANGA_OCR_ONNX,
                        status = ModelStatus.NOT_DOWNLOADED,
                        version = "1.0.0-int8-kv",
                        expectedDownloadBytes = 116_543_105L,
                        license = "Apache-2.0",
                        downloadAvailable = true
                    ),
                    ModelInfo(
                        modelId = ModelId.PADDLE_OCR,
                        status = ModelStatus.DOWNLOADED,
                        version = "PP-OCRv4-japan-3.9.2",
                        expectedDownloadBytes = 14_516_184L,
                        verifiedSizeBytes = 14_516_184L,
                        license = "Apache-2.0",
                        deleteAvailable = true
                    )
                )
            ),
            onDownloadModel = {},
            onCancelDownload = {},
            onDeleteModel = {},
            onClearMessages = {},
            onNavigateBack = {}
        )
    }
}
