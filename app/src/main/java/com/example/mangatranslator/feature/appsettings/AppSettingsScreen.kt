package com.example.mangatranslator.feature.appsettings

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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mangatranslator.core.common.MangaTranslatorTopBar
import com.example.mangatranslator.core.common.plus
import com.example.mangatranslator.domain.model.SupportedLanguage
import com.example.mangatranslator.domain.model.TranslationQuality
import com.example.mangatranslator.ui.theme.MangaTranslatorTheme

@Composable
fun AppSettingsScreen(
    viewModel: AppSettingsViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    AppSettingsContent(
        state = state,
        onSetSourceLanguage = viewModel::setSourceLanguage,
        onSetTargetLanguage = viewModel::setTargetLanguage,
        onSetPreserveHonorifics = viewModel::setPreserveHonorifics,
        onSetContextAwareTranslation = viewModel::setContextAwareTranslation,
        onSetTranslationCaching = viewModel::setTranslationCaching,
        onSetTranslationQuality = viewModel::setTranslationQuality,
        onNavigateBack = onNavigateBack,
        modifier = modifier
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppSettingsContent(
    state: AppSettingsUiState,
    onSetSourceLanguage: (SupportedLanguage) -> Unit,
    onSetTargetLanguage: (SupportedLanguage) -> Unit,
    onSetPreserveHonorifics: (Boolean) -> Unit,
    onSetContextAwareTranslation: (Boolean) -> Unit,
    onSetTranslationCaching: (Boolean) -> Unit,
    onSetTranslationQuality: (TranslationQuality) -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            MangaTranslatorTopBar(
                title = "App Settings",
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
                            text = "Languages",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        LanguageRow(
                            label = "Source Language",
                            selected = state.settings.sourceLanguage,
                            onSelect = onSetSourceLanguage
                        )
                        HorizontalDivider()
                        LanguageRow(
                            label = "Target Language",
                            selected = state.settings.targetLanguage,
                            onSelect = onSetTargetLanguage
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
                            text = "Translation Preferences",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )

                        PreferenceSwitchRow(
                            title = "Preserve Japanese Honorifics",
                            subtitle = "Keep -san, -kun, -chan, -sama, and senpai where appropriate.",
                            checked = state.settings.preserveHonorifics,
                            onCheckedChange = onSetPreserveHonorifics
                        )
                        HorizontalDivider()

                        PreferenceSwitchRow(
                            title = "Context-Aware Translation",
                            subtitle = "Group related manga speech bubbles together instead of translating line by line.",
                            checked = state.settings.contextAwareTranslation,
                            onCheckedChange = onSetContextAwareTranslation
                        )
                        HorizontalDivider()

                        PreferenceSwitchRow(
                            title = "Translation Caching",
                            subtitle = "Reuse cached translations for unchanged manga frames and dialogue.",
                            checked = state.settings.translationCaching,
                            onCheckedChange = onSetTranslationCaching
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
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Translation Quality",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TranslationQuality.entries.forEach { quality ->
                                FilterChip(
                                    selected = state.settings.translationQuality == quality,
                                    onClick = { onSetTranslationQuality(quality) },
                                    label = { Text(quality.displayName) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LanguageRow(
    label: String,
    selected: SupportedLanguage,
    onSelect: (SupportedLanguage) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SupportedLanguage.entries.forEach { language ->
                FilterChip(
                    selected = selected == language,
                    onClick = { onSelect(language) },
                    label = { Text(language.displayName) }
                )
            }
        }
    }
}

@Composable
private fun PreferenceSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun AppSettingsContentPreview() {
    MangaTranslatorTheme(dynamicColor = false) {
        AppSettingsContent(
            state = AppSettingsUiState(isLoading = false),
            onSetSourceLanguage = {},
            onSetTargetLanguage = {},
            onSetPreserveHonorifics = {},
            onSetContextAwareTranslation = {},
            onSetTranslationCaching = {},
            onSetTranslationQuality = {},
            onNavigateBack = {}
        )
    }
}
