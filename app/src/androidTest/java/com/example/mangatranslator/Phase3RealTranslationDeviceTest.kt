package com.example.mangatranslator

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mangatranslator.domain.model.DialogueInput
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.domain.model.SupportedLanguage
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.model.TranslationErrorCode
import com.example.mangatranslator.domain.model.TranslationFailureException
import com.example.mangatranslator.domain.model.TranslationOptions
import com.example.mangatranslator.domain.model.TranslationQuality
import com.example.mangatranslator.engine.translation.MlKitTranslationEngine
import com.example.mangatranslator.feature.ocrtesting.OcrTestingViewModel
import com.example.mangatranslator.feature.ocrtesting.TranslationInputSource
import com.example.mangatranslator.feature.ocrtesting.TranslationTestMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Phase3RealTranslationDeviceTest {

    private fun hasActiveInternet(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    @Test
    fun mlKitModelDownloadsAndTranslatesGenuineJapaneseMangaDialogue() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as MangaTranslatorApplication
        val container = app.appContainer
        val statusRepo = container.modelStatusRepository

        if (!container.mlKitModelGateway.isJapaneseModelDownloaded()) {
            val downloadRes = container.modelManager.downloadModel(ModelId.ML_KIT_JAPANESE)
            assertTrue(
                "ML Kit Japanese model download failed: ${downloadRes.exceptionOrNull()?.message}",
                downloadRes.isSuccess
            )
        }
        statusRepo.refreshStatuses()
        val jaReady = statusRepo.modelInfos.first {
            it[ModelId.ML_KIT_JAPANESE]?.status?.isInstalled == true
        }
        assertTrue(jaReady[ModelId.ML_KIT_JAPANESE]?.status?.isInstalled == true)
        assertEquals(ModelStatus.READY, jaReady[ModelId.ML_KIT_ENGLISH]?.status)

        val sampleDialogues = listOf(
            DialogueInput("b1", "おはようございます", 1),
            DialogueInput("b2", "何をしているんだ？", 2),
            DialogueInput("b3", "いや、別に……", 3),
            DialogueInput("b4", "先輩、ちょっと待ってください！", 4)
        )
        val options = TranslationOptions(
            sourceLanguage = SupportedLanguage.JAPANESE,
            targetLanguage = SupportedLanguage.ENGLISH,
            preserveHonorifics = true,
            contextAware = true,
            useCache = false,
            quality = TranslationQuality.BALANCED
        )

        val onlineBefore = hasActiveInternet(context)
        val requireOffline = InstrumentationRegistry.getArguments()
            .getString("requireOffline")
            ?.toBooleanStrictOrNull() == true
        if (requireOffline) {
            assertFalse("Expected device internet to be disabled during offline test pass", onlineBefore)
        }

        val output = container.translationRepository.translate(
            dialogues = sampleDialogues,
            engineTypeOverride = TranslationEngineType.OFFLINE_ML_KIT,
            optionsOverride = options
        ).getOrThrow()

        Log.i(
            TAG,
            "ML Kit translation (online=$onlineBefore, time=${output.processingTimeMs}ms, model=${output.modelIdentifier}, contextAware=${output.contextAwareUsed}):"
        )
        output.results.forEach { r ->
            Log.i(TAG, "  [${r.dialogueId}] '${r.originalText}' -> '${r.translatedText}'")
            assertTrue("Expected non-blank English translation for ${r.dialogueId}", r.translatedText.isNotBlank())
            assertTrue(
                "Expected English characters in output '${r.translatedText}'",
                r.translatedText.any { it in 'a'..'z' || it in 'A'..'Z' }
            )
        }
        assertEquals(sampleDialogues.map { it.id }, output.results.map { it.dialogueId })
        assertEquals(sampleDialogues.map { it.text }, output.results.map { it.originalText })
        assertFalse(output.contextAwareUsed)

        // Verify Gemini fails explicitly when no user API key is configured, without falling back to ML Kit
        val hadKey = container.apiKeyRepository.hasApiKey()
        if (!hadKey) {
            val geminiRes = container.translationRepository.translate(
                dialogues = listOf(DialogueInput("g1", "おはよう", 1)),
                engineTypeOverride = TranslationEngineType.ONLINE_GEMINI,
                optionsOverride = options
            )
            assertTrue(geminiRes.isFailure)
            val err = geminiRes.exceptionOrNull() as? TranslationFailureException
            assertEquals(TranslationErrorCode.API_KEY_MISSING, err?.code)
            Log.i(TAG, "Unconfigured Gemini failed cleanly as expected: ${err?.message}")
        }

        val mlKitEngine = container.translationEngineRegistry
            .getEngine(TranslationEngineType.OFFLINE_ML_KIT) as MlKitTranslationEngine
        mlKitEngine.release()
    }

    @Test
    fun comparisonModeRequiresExplicitOnlineConsentBeforeCallingGemini() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as MangaTranslatorApplication
        val container = app.appContainer

        val vm = OcrTestingViewModel(
            appContext = context.applicationContext,
            ocrEngineRegistry = container.ocrEngineRegistry,
            modelStatusRepository = container.modelStatusRepository,
            settingsRepository = container.settingsRepository,
            translationRepository = container.translationRepository,
            apiKeyRepository = container.apiKeyRepository
        )

        vm.selectTranslationInputSource(TranslationInputSource.MANUAL_TEXT)
        vm.updateManualJapaneseText("おはようございます\n何をしているんだ？")
        vm.selectTranslationTestMode(TranslationTestMode.COMPARE_BOTH)

        // Selecting COMPARE_BOTH must never auto-trigger translation
        val afterSelect = vm.uiState.first { it.translationTestMode == TranslationTestMode.COMPARE_BOTH }
        assertTrue(afterSelect.translationReports.isEmpty())
        assertFalse(afterSelect.isTranslating)
        assertFalse(afterSelect.onlineConsentConfirmed)

        // Running translation without online consent must block before invoking Gemini
        vm.runTranslation()
        val blockedState = vm.uiState.first { it.translationErrorMessage != null }
        assertTrue(blockedState.translationReports.isEmpty())
        assertTrue(blockedState.translationErrorMessage!!.contains("Gemini", ignoreCase = true))
    }

    companion object {
        private const val TAG = "Phase3RealTransTest"
    }
}
