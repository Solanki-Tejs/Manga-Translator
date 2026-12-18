package com.example.mangatranslator.feature.translationsettings

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mangatranslator.core.common.MangaTranslatorTopBar
import com.example.mangatranslator.core.common.StatusPill
import com.example.mangatranslator.core.common.plus
import com.example.mangatranslator.core.common.toStatusTone
import com.example.mangatranslator.domain.model.GeminiModelCatalog
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.domain.model.SupportedLanguage
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.model.TranslationQuality
import com.example.mangatranslator.ui.theme.MangaTranslatorTheme

@Composable
fun TranslationSettingsScreen(
    viewModel: TranslationSettingsViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    TranslationSettingsContent(
        state = state,
        onSelectEngine = viewModel::selectTranslationEngine,
        onSetSourceLanguage = viewModel::setSourceLanguage,
        onSetTargetLanguage = viewModel::setTargetLanguage,
        onSetPreserveHonorifics = viewModel::setPreserveHonorifics,
        onSetContextAwareTranslation = viewModel::setContextAwareTranslation,
        onSetTranslationQuality = viewModel::setTranslationQuality,
        onSetGeminiModelId = viewModel::setGeminiModelId,
        onSetGlossaryNotes = viewModel::setGlossaryNotes,
        onOpenApiKeyDialog = viewModel::openApiKeyDialog,
        onDismissApiKeyDialog = viewModel::dismissApiKeyDialog,
        onSaveApiKey = viewModel::saveApiKey,
        onDeleteApiKey = viewModel::deleteApiKey,
        onTestConnection = viewModel::testGeminiConnection,
        onDownloadMlKitModel = viewModel::downloadMlKitJapaneseModel,
        onDeleteMlKitModel = viewModel::deleteMlKitJapaneseModel,
        onClearFeedback = viewModel::clearFeedback,
        onNavigateBack = onNavigateBack,
        modifier = modifier
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TranslationSettingsContent(
    state: TranslationSettingsUiState,
    onSelectEngine: (TranslationEngineType) -> Unit,
    onSetSourceLanguage: (SupportedLanguage) -> Unit,
    onSetTargetLanguage: (SupportedLanguage) -> Unit,
    onSetPreserveHonorifics: (Boolean) -> Unit,
    onSetContextAwareTranslation: (Boolean) -> Unit,
    onSetTranslationQuality: (TranslationQuality) -> Unit,
    onSetGeminiModelId: (String) -> Unit,
    onSetGlossaryNotes: (String) -> Unit,
    onOpenApiKeyDialog: () -> Unit,
    onDismissApiKeyDialog: () -> Unit,
    onSaveApiKey: (String) -> Unit,
    onDeleteApiKey: () -> Unit,
    onTestConnection: () -> Unit,
    onDownloadMlKitModel: () -> Unit,
    onDeleteMlKitModel: () -> Unit,
    onClearFeedback: () -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            MangaTranslatorTopBar(
                title = "Translation Settings",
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
                .consumeWindowInsets(innerPadding)
                .selectableGroup(),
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
                        text = "Select either Online AI (Gemini) or Offline ML Kit independently of your OCR engine. " +
                            "No automatic online fallback occurs when offline translation is chosen.",
                        modifier = Modifier.padding(14.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }

            state.feedbackMessage?.let { feedback ->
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
                                text = feedback,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            TextButton(onClick = onClearFeedback) {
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
                            TextButton(onClick = onClearFeedback) {
                                Text("Dismiss")
                            }
                        }
                    }
                }
            }

            item {
                OnlineTranslationCard(
                    isSelected = state.selectedEngine == TranslationEngineType.ONLINE_GEMINI,
                    state = state,
                    onSelect = { onSelectEngine(TranslationEngineType.ONLINE_GEMINI) },
                    onSelectModel = onSetGeminiModelId,
                    onConfigureApiKey = onOpenApiKeyDialog,
                    onTestConnection = onTestConnection
                )
            }

            item {
                OfflineTranslationCard(
                    isSelected = state.selectedEngine == TranslationEngineType.OFFLINE_ML_KIT,
                    state = state,
                    onSelect = { onSelectEngine(TranslationEngineType.OFFLINE_ML_KIT) },
                    onDownloadModel = onDownloadMlKitModel,
                    onDeleteModel = onDeleteMlKitModel
                )
            }

            item {
                TranslationPreferencesCard(
                    state = state,
                    onSetSourceLanguage = onSetSourceLanguage,
                    onSetTargetLanguage = onSetTargetLanguage,
                    onSetPreserveHonorifics = onSetPreserveHonorifics,
                    onSetContextAwareTranslation = onSetContextAwareTranslation,
                    onSetTranslationQuality = onSetTranslationQuality,
                    onSetGlossaryNotes = onSetGlossaryNotes
                )
            }
        }
    }

    if (state.showApiKeyDialog) {
        ApiKeyConfigDialog(
            hasExistingKey = state.hasConfiguredApiKey,
            errorMessage = state.dialogErrorMessage,
            onSave = onSaveApiKey,
            onDelete = onDeleteApiKey,
            onDismiss = onDismissApiKeyDialog
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnlineTranslationCard(
    isSelected: Boolean,
    state: TranslationSettingsUiState,
    onSelect: () -> Unit,
    onSelectModel: (String) -> Unit,
    onConfigureApiKey: () -> Unit,
    onTestConnection: () -> Unit
) {
    val border = if (isSelected) {
        BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }
    var customModelDraft by rememberSaveable(state.geminiModelId) {
        mutableStateOf(state.geminiModelId)
    }

    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        border = border
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = isSelected,
                        onClick = onSelect,
                        role = Role.RadioButton
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = null
                    )
                    Column {
                        Text(
                            text = "Online AI Translation",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Provider: Gemini Developer API",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                StatusPill(
                    label = state.geminiConfigStatus.label,
                    tone = state.geminiConfigStatus.toStatusTone()
                )
            }

            Text(
                text = "Privacy disclosure: OCR dialogue text is sent to Google's Gemini API over HTTPS using your configured API key. " +
                    "Original manga screenshots are never uploaded. Internet connection required.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider()

            Text(
                text = "Gemini Model",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GeminiModelCatalog.presets.forEach { preset ->
                    FilterChip(
                        selected = state.geminiModelId == preset,
                        onClick = { onSelectModel(preset) },
                        label = { Text(preset) }
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = customModelDraft,
                    onValueChange = { customModelDraft = it },
                    label = { Text("Model Identifier") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = { onSelectModel(customModelDraft) },
                    enabled = customModelDraft.isNotBlank() && customModelDraft.trim() != state.geminiModelId
                ) {
                    Text("Apply")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onConfigureApiKey,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (state.hasConfiguredApiKey) "Update API Key" else "Configure API Key")
                }
                OutlinedButton(
                    onClick = onTestConnection,
                    enabled = !state.isTestingConnection,
                    modifier = Modifier.weight(1f)
                ) {
                    if (state.isTestingConnection) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text("Test Connection")
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflineTranslationCard(
    isSelected: Boolean,
    state: TranslationSettingsUiState,
    onSelect: () -> Unit,
    onDownloadModel: () -> Unit,
    onDeleteModel: () -> Unit
) {
    val border = if (isSelected) {
        BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }

    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        border = border
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = isSelected,
                        onClick = onSelect,
                        role = Role.RadioButton
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = null
                    )
                    Column {
                        Text(
                            text = "Offline Translation",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Google ML Kit On-Device Translation",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Text(
                text = "Privacy & limitations: Runs fully on-device with no internet required after model download (~30 MB). " +
                    "Dialogue is never sent to Gemini, and blocks are translated individually without cross-bubble manga context or prompt customization.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Japanese Language Model",
                    style = MaterialTheme.typography.bodyMedium
                )
                StatusPill(
                    label = state.mlKitJapaneseStatus.label,
                    tone = state.mlKitJapaneseStatus.toStatusTone()
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "English Base Model (Built-in)",
                    style = MaterialTheme.typography.bodyMedium
                )
                StatusPill(
                    label = state.mlKitEnglishStatus.label,
                    tone = state.mlKitEnglishStatus.toStatusTone()
                )
            }

            if (state.mlKitJapaneseStatus == ModelStatus.DOWNLOADING || state.isManagingMlKitModel) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            state.mlKitJapaneseError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!state.mlKitJapaneseStatus.isInstalled) {
                    Button(
                        onClick = onDownloadModel,
                        enabled = !state.isManagingMlKitModel && state.mlKitJapaneseStatus != ModelStatus.DOWNLOADING,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (state.mlKitJapaneseStatus == ModelStatus.FAILED) {
                                "Retry Japanese Model Download"
                            } else {
                                "Download Japanese Model (~30 MB)"
                            }
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = onDeleteModel,
                        enabled = !state.isManagingMlKitModel,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Delete Japanese Model")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranslationPreferencesCard(
    state: TranslationSettingsUiState,
    onSetSourceLanguage: (SupportedLanguage) -> Unit,
    onSetTargetLanguage: (SupportedLanguage) -> Unit,
    onSetPreserveHonorifics: (Boolean) -> Unit,
    onSetContextAwareTranslation: (Boolean) -> Unit,
    onSetTranslationQuality: (TranslationQuality) -> Unit,
    onSetGlossaryNotes: (String) -> Unit
) {
    var glossaryDraft by rememberSaveable(state.glossaryNotes) {
        mutableStateOf(state.glossaryNotes)
    }

    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Languages & Translation Quality",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            Text(
                text = "Source Language",
                style = MaterialTheme.typography.labelLarge
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SupportedLanguage.entries.forEach { language ->
                    FilterChip(
                        selected = state.sourceLanguage == language,
                        onClick = { onSetSourceLanguage(language) },
                        label = { Text(language.displayName) }
                    )
                }
            }

            Text(
                text = "Target Language",
                style = MaterialTheme.typography.labelLarge
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SupportedLanguage.entries.forEach { language ->
                    FilterChip(
                        selected = state.targetLanguage == language,
                        onClick = { onSetTargetLanguage(language) },
                        label = { Text(language.displayName) }
                    )
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Preserve Japanese Honorifics",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        text = "Retain -san, -kun, -chan, and -sama in Gemini translations.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.preserveHonorifics,
                    onCheckedChange = onSetPreserveHonorifics
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Context-Aware Translation",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        text = "Send related dialogue blocks together for Gemini (ML Kit ignores scene context).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.contextAwareTranslation,
                    onCheckedChange = onSetContextAwareTranslation
                )
            }

            HorizontalDivider()

            Text(
                text = "Translation Quality",
                style = MaterialTheme.typography.labelLarge
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TranslationQuality.entries.forEach { quality ->
                    FilterChip(
                        selected = state.translationQuality == quality,
                        onClick = { onSetTranslationQuality(quality) },
                        label = { Text(quality.displayName) }
                    )
                }
            }

            OutlinedTextField(
                value = glossaryDraft,
                onValueChange = { glossaryDraft = it },
                label = { Text("Glossary Preferences (Gemini only, optional)") },
                placeholder = { Text("先輩=senpai\n黒崎=Kurosaki") },
                supportingText = {
                    Text("One `term=translation` pair per line for Gemini consistency.")
                },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(
                    onClick = { onSetGlossaryNotes(glossaryDraft) },
                    enabled = glossaryDraft != state.glossaryNotes
                ) {
                    Text("Save Glossary")
                }
            }
        }
    }
}

@Composable
private fun ApiKeyConfigDialog(
    hasExistingKey: Boolean,
    errorMessage: String?,
    onSave: (String) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    // Keep secret input in volatile memory only (do not serialize into SavedInstanceState Bundle).
    var apiKeyInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (hasExistingKey) "Replace Gemini API Key" else "Configure Gemini API Key")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Your key is encrypted with Android Keystore (AES-GCM) before persistence and is never displayed in plain text. " +
                        "Note: client-side keys are meant for personal use only.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    label = { Text("Gemini API Key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false
                    ),
                    isError = errorMessage != null,
                    supportingText = errorMessage?.let { err ->
                        { Text(err, color = MaterialTheme.colorScheme.error) }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(apiKeyInput) },
                enabled = apiKeyInput.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasExistingKey) {
                    TextButton(onClick = onDelete) {
                        Text("Remove Key", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        }
    )
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TranslationSettingsContentPreview() {
    MangaTranslatorTheme(dynamicColor = false) {
        TranslationSettingsContent(
            state = TranslationSettingsUiState(isLoading = false),
            onSelectEngine = {},
            onSetSourceLanguage = {},
            onSetTargetLanguage = {},
            onSetPreserveHonorifics = {},
            onSetContextAwareTranslation = {},
            onSetTranslationQuality = {},
            onSetGeminiModelId = {},
            onSetGlossaryNotes = {},
            onOpenApiKeyDialog = {},
            onDismissApiKeyDialog = {},
            onSaveApiKey = {},
            onDeleteApiKey = {},
            onTestConnection = {},
            onDownloadMlKitModel = {},
            onDeleteMlKitModel = {},
            onClearFeedback = {},
            onNavigateBack = {}
        )
    }
}
