package com.example.mangatranslator.feature

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.mangatranslator.core.common.DefaultModelStatusRepository
import com.example.mangatranslator.core.preferences.DataStoreSettingsRepository
import com.example.mangatranslator.domain.model.GeminiConfigStatus
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.repository.ApiKeyRepository
import com.example.mangatranslator.feature.dashboard.DashboardViewModel
import com.example.mangatranslator.feature.ocrsettings.OcrSettingsViewModel
import com.example.mangatranslator.feature.translationsettings.TranslationSettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class FeatureViewModelsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()

    private class FakeApiKeyRepository : ApiKeyRepository {
        private val statusFlow = MutableStateFlow(GeminiConfigStatus.API_KEY_MISSING)
        private var storedKey: String? = null

        override val geminiConfigStatus: StateFlow<GeminiConfigStatus> = statusFlow

        override suspend fun saveApiKey(apiKey: String): Result<Unit> {
            val trimmed = apiKey.trim()
            if (trimmed.isEmpty()) {
                return Result.failure(IllegalArgumentException("Blank key"))
            }
            storedKey = trimmed
            statusFlow.value = GeminiConfigStatus.API_KEY_CONFIGURED
            return Result.success(Unit)
        }

        override suspend fun getApiKey(): Result<String?> = Result.success(storedKey)

        override suspend fun deleteApiKey(): Result<Unit> {
            storedKey = null
            statusFlow.value = GeminiConfigStatus.API_KEY_MISSING
            return Result.success(Unit)
        }

        override suspend fun hasApiKey(): Boolean = storedKey != null
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun switchingOcrAndTranslationInViewModelsRemainsIndependent() = runTest(testDispatcher) {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tempFolder.root, "vm_settings.preferences_pb") }
        )
        val settingsRepo = DataStoreSettingsRepository(dataStore)
        val modelRepo = DefaultModelStatusRepository(File(tempFolder.root, "models"), testDispatcher)
        val apiKeyRepo = FakeApiKeyRepository()

        val dashboardVm = DashboardViewModel(settingsRepo, modelRepo, apiKeyRepo)
        val ocrVm = OcrSettingsViewModel(settingsRepo, modelRepo)
        val translationVm = TranslationSettingsViewModel(settingsRepo, apiKeyRepo, modelRepo)

        val initialDashboard = dashboardVm.uiState.first { !it.isLoading }
        assertEquals(OcrEngineType.MANGA_OCR_ONNX, initialDashboard.selectedOcrEngine)
        assertEquals(TranslationEngineType.OFFLINE_ML_KIT, initialDashboard.selectedTranslationEngine)
        assertEquals(ModelStatus.NOT_DOWNLOADED, initialDashboard.ocrModelStatus)

        ocrVm.selectOcrEngine(OcrEngineType.PADDLE_OCR)
        val afterOcrSwitch = dashboardVm.uiState.first {
            !it.isLoading && it.selectedOcrEngine == OcrEngineType.PADDLE_OCR
        }
        assertEquals(TranslationEngineType.OFFLINE_ML_KIT, afterOcrSwitch.selectedTranslationEngine)

        translationVm.selectTranslationEngine(TranslationEngineType.ONLINE_GEMINI)
        val afterTransSwitch = dashboardVm.uiState.first {
            !it.isLoading && it.selectedTranslationEngine == TranslationEngineType.ONLINE_GEMINI
        }
        assertEquals(OcrEngineType.PADDLE_OCR, afterTransSwitch.selectedOcrEngine)
        assertEquals(GeminiConfigStatus.API_KEY_MISSING, afterTransSwitch.geminiConfigStatus)

        translationVm.openApiKeyDialog()
        translationVm.saveApiKey("   ")
        val afterBlankKey = translationVm.uiState.first {
            !it.isLoading && it.dialogErrorMessage != null
        }
        assertTrue(afterBlankKey.showApiKeyDialog)

        translationVm.saveApiKey("dummy-ui-test-key")
        val afterApiKey = translationVm.uiState.first {
            !it.isLoading && it.geminiConfigStatus == GeminiConfigStatus.API_KEY_CONFIGURED
        }
        assertTrue(afterApiKey.hasConfiguredApiKey)

        translationVm.deleteApiKey()
        val afterDelete = translationVm.uiState.first {
            !it.isLoading && it.geminiConfigStatus == GeminiConfigStatus.API_KEY_MISSING
        }
        assertFalse(afterDelete.hasConfiguredApiKey)
    }
}
