package com.example.mangatranslator

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mangatranslator.core.security.AndroidKeystoreCipher
import com.example.mangatranslator.core.security.EncryptedApiKeyRepository
import com.example.mangatranslator.domain.model.GeminiConfigStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class Phase1InstrumentationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun androidKeystoreEncryptsDecryptsReplacesAndDeletesSyntheticKey() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val testFile = File(context.noBackupFilesDir, "secure/test_keystore_key.enc")
        testFile.delete()

        val cipher = AndroidKeystoreCipher(keyAlias = "manga_translator_test_alias")
        cipher.resetKey()

        val repo = EncryptedApiKeyRepository(testFile, cipher)
        assertEquals(GeminiConfigStatus.API_KEY_MISSING, repo.geminiConfigStatus.first())

        val dummyKey1 = "dummy-android-keystore-key-1"
        assertTrue(repo.saveApiKey(dummyKey1).isSuccess)
        assertEquals(GeminiConfigStatus.API_KEY_CONFIGURED, repo.geminiConfigStatus.first())
        assertFalse(testFile.readText().contains(dummyKey1))
        assertEquals(dummyKey1, repo.getApiKey().getOrNull())

        val dummyKey2 = "dummy-android-keystore-key-2"
        assertTrue(repo.saveApiKey(dummyKey2).isSuccess)
        assertEquals(dummyKey2, repo.getApiKey().getOrNull())

        assertTrue(repo.deleteApiKey().isSuccess)
        assertNull(repo.getApiKey().getOrNull())
        assertEquals(GeminiConfigStatus.API_KEY_MISSING, repo.geminiConfigStatus.first())

        cipher.resetKey()
    }

    @Test
    fun dashboardNavigationAndIndependentEngineSelectionPersist() {
        // Dashboard loads with defaults
        composeRule.onNodeWithText("MangaTranslator").assertIsDisplayed()
        composeRule.onNodeWithText("Start Screen Translation").assertIsDisplayed()

        // Navigate to OCR Settings and switch to PaddleOCR
        composeRule.onNodeWithText("OCR Settings").performClick()
        composeRule.onNodeWithText("PaddleOCR").assertIsDisplayed().performClick()
        composeRule.onNodeWithContentDescription("Back").performClick()

        // Verify Dashboard reflects PaddleOCR while Translation remains Offline ML Kit
        composeRule.onNodeWithText("PaddleOCR").assertIsDisplayed()
        composeRule.onNodeWithText("Offline Translation (Google ML Kit)").assertIsDisplayed()

        // Navigate to Translation Settings and switch to Online AI Translation (Gemini)
        composeRule.onNodeWithText("Translation Settings").performClick()
        composeRule.onNodeWithText("Online AI Translation").assertIsDisplayed().performClick()
        composeRule.onNodeWithContentDescription("Back").performClick()

        // Verify Dashboard reflects both PaddleOCR and Gemini independently
        composeRule.onNodeWithText("PaddleOCR").assertIsDisplayed()
        composeRule.onNodeWithText("Online AI Translation (Gemini)").assertIsDisplayed()

        // Recreate MainActivity to verify persisted selections survive an app/activity restart
        composeRule.activityRule.scenario.recreate()
        composeRule.onNodeWithText("PaddleOCR").assertIsDisplayed()
        composeRule.onNodeWithText("Online AI Translation (Gemini)").assertIsDisplayed()

        // Verify Start Screen Translation deferred dialog
        composeRule.onNodeWithText("Start Screen Translation").performClick()
        composeRule.onNodeWithText("Screen Capture Not Yet Available").assertIsDisplayed()
        composeRule.onNodeWithText("OK").performClick()

        // Verify Model Management & App Settings navigation
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Model Management"))
        composeRule.onNodeWithText("Model Management").performClick()
        composeRule.onNodeWithText("Manga OCR ONNX").assertIsDisplayed()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Japanese ML Kit Language Model"))
        composeRule.onNodeWithText("Japanese ML Kit Language Model").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back").performClick()

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("App Settings"))
        composeRule.onNodeWithText("App Settings").performClick()
        composeRule.onNodeWithText("Preserve Japanese Honorifics").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back").performClick()

        // Reset back to defaults so device app state stays clean
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("OCR Settings"))
        composeRule.onNodeWithText("OCR Settings").performClick()
        composeRule.onNodeWithText("Manga OCR ONNX").performClick()
        composeRule.onNodeWithContentDescription("Back").performClick()

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Translation Settings"))
        composeRule.onNodeWithText("Translation Settings").performClick()
        composeRule.onNodeWithText("Offline Translation").performClick()
        composeRule.onNodeWithContentDescription("Back").performClick()
    }
}
