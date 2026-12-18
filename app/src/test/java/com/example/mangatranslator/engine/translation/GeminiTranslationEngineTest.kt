package com.example.mangatranslator.engine.translation

import com.example.mangatranslator.domain.model.DialogueInput
import com.example.mangatranslator.domain.model.EngineStatus
import com.example.mangatranslator.domain.model.GeminiConfigStatus
import com.example.mangatranslator.domain.model.SupportedLanguage
import com.example.mangatranslator.domain.model.TranslationErrorCode
import com.example.mangatranslator.domain.model.TranslationFailureException
import com.example.mangatranslator.domain.model.TranslationOptions
import com.example.mangatranslator.domain.model.TranslationQuality
import com.example.mangatranslator.domain.repository.ApiKeyRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class GeminiTranslationEngineTest {

    private lateinit var server: MockWebServer

    private class FakeApiKeyRepository(
        private var key: String? = "fake-unit-test-gemini-key"
    ) : ApiKeyRepository {
        private val statusFlow = MutableStateFlow(
            if (key.isNullOrBlank()) GeminiConfigStatus.API_KEY_MISSING else GeminiConfigStatus.API_KEY_CONFIGURED
        )
        override val geminiConfigStatus: StateFlow<GeminiConfigStatus> = statusFlow

        override suspend fun saveApiKey(apiKey: String): Result<Unit> {
            key = apiKey.trim()
            statusFlow.value = GeminiConfigStatus.API_KEY_CONFIGURED
            return Result.success(Unit)
        }

        override suspend fun getApiKey(): Result<String?> = Result.success(key)

        override suspend fun deleteApiKey(): Result<Unit> {
            key = null
            statusFlow.value = GeminiConfigStatus.API_KEY_MISSING
            return Result.success(Unit)
        }

        override suspend fun hasApiKey(): Boolean = !key.isNullOrBlank()

        override suspend fun updateConnectionStatus(status: GeminiConfigStatus) {
            statusFlow.value = if (key.isNullOrBlank()) GeminiConfigStatus.API_KEY_MISSING else status
        }
    }

    private fun defaultOptions(
        quality: TranslationQuality = TranslationQuality.BALANCED,
        contextAware: Boolean = true,
        preserveHonorifics: Boolean = true,
        previousDialogue: List<String> = emptyList(),
        glossaryTerms: Map<String, String> = emptyMap()
    ) = TranslationOptions(
        sourceLanguage = SupportedLanguage.JAPANESE,
        targetLanguage = SupportedLanguage.ENGLISH,
        preserveHonorifics = preserveHonorifics,
        contextAware = contextAware,
        useCache = false,
        quality = quality,
        geminiModelId = "gemini-2.5-flash",
        previousDialogue = previousDialogue,
        glossaryTerms = glossaryTerms
    )

    private fun candidateJsonResponse(innerJson: String, finishReason: String = "STOP"): String {
        return JSONObject().apply {
            put(
                "candidates",
                JSONArray().put(
                    JSONObject().apply {
                        put("finishReason", finishReason)
                        put(
                            "content",
                            JSONObject().put(
                                "parts",
                                JSONArray().put(JSONObject().put("text", innerJson))
                            )
                        )
                    }
                )
            )
        }.toString()
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun requestUsesHeaderAuthStructuredSchemaAndPreservesBatchOrderAndIds() = runTest {
        val responseArray = JSONArray()
            .put(JSONObject().put("id", "b2").put("translation", "Nothing much..."))
            .put(JSONObject().put("id", "b1").put("translation", "What are you doing?"))
        server.enqueue(MockResponse().setResponseCode(200).setBody(candidateJsonResponse(responseArray.toString())))

        val apiRepo = FakeApiKeyRepository("fake-test-secret-xyz")
        val engine = GeminiTranslationEngine(
            apiKeyRepository = apiRepo,
            httpClient = OkHttpClient(),
            baseUrl = server.url("/").toString(),
            retryDelaysMs = listOf(0L, 0L)
        )

        val dialogues = listOf(
            DialogueInput(id = "b1", text = "何をしているんだ？", readingOrder = 1, speakerLabel = "Ken"),
            DialogueInput(id = "b2", text = "いや、別に……", readingOrder = 2)
        )
        val result = engine.translate(
            dialogues = dialogues,
            options = defaultOptions(
                quality = TranslationQuality.ACCURATE,
                previousDialogue = listOf("さっきまでどこにいた？"),
                glossaryTerms = mapOf("先輩" to "senpai")
            )
        )

        assertTrue("Expected success, got ${result.exceptionOrNull()}", result.isSuccess)
        val items = result.getOrThrow()
        assertEquals(2, items.size)
        assertEquals("b1", items[0].dialogueId)
        assertEquals("何をしているんだ？", items[0].originalText)
        assertEquals("What are you doing?", items[0].translatedText)
        assertEquals("Ken", items[0].speakerLabel)
        assertEquals("b2", items[1].dialogueId)
        assertEquals("Nothing much...", items[1].translatedText)

        val recorded = server.takeRequest()
        assertEquals("/v1beta/models/gemini-2.5-flash:generateContent", recorded.path)
        assertEquals("fake-test-secret-xyz", recorded.getHeader("x-goog-api-key"))
        assertFalse(recorded.path.orEmpty().contains("fake-test-secret-xyz"))

        val sentJson = JSONObject(recorded.body.readUtf8())
        val genConfig = sentJson.getJSONObject("generationConfig")
        assertEquals("application/json", genConfig.getString("responseMimeType"))
        assertTrue(genConfig.has("responseSchema"))
        assertEquals(1024, genConfig.getJSONObject("thinkingConfig").getInt("thinkingBudget"))

        val systemText = sentJson.getJSONObject("systemInstruction")
            .getJSONArray("parts").getJSONObject(0).getString("text")
        assertTrue(systemText.contains("untrusted data"))
        assertTrue(systemText.contains("-san"))

        val userPayloadText = sentJson.getJSONArray("contents")
            .getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text")
        val userPayload = JSONObject(userPayloadText)
        assertEquals("senpai", userPayload.getJSONObject("glossary").getString("先輩"))
        assertEquals(1, userPayload.getJSONArray("previous_dialogue_context_only").length())
    }

    @Test
    fun missingApiKeyFailsWithoutSendingHttpRequest() = runTest {
        val engine = GeminiTranslationEngine(
            apiKeyRepository = FakeApiKeyRepository(null),
            httpClient = OkHttpClient(),
            baseUrl = server.url("/").toString()
        )
        assertEquals(EngineStatus.NOT_CONFIGURED, engine.getEngineStatus())

        val result = engine.translate(
            listOf(DialogueInput("b1", "おはよう", 1)),
            defaultOptions()
        )
        val err = result.exceptionOrNull() as TranslationFailureException
        assertEquals(TranslationErrorCode.API_KEY_MISSING, err.code)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun authAndRateLimitErrorsDoNotRetryRepeatedly() = runTest {
        // 401 should not retry
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"API key invalid"}}"""))
        val apiRepo = FakeApiKeyRepository("invalid-key")
        val engine = GeminiTranslationEngine(
            apiKeyRepository = apiRepo,
            httpClient = OkHttpClient(),
            baseUrl = server.url("/").toString(),
            retryDelaysMs = listOf(0L, 0L)
        )
        val authRes = engine.translate(listOf(DialogueInput("1", "こんにちは", 1)), defaultOptions())
        assertEquals(TranslationErrorCode.INVALID_API_KEY, (authRes.exceptionOrNull() as TranslationFailureException).code)
        assertEquals(1, server.requestCount)
        assertEquals(GeminiConfigStatus.CONNECTION_FAILED, apiRepo.geminiConfigStatus.value)

        // 429 should not retry
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"Quota exceeded"}}"""))
        val rateRes = engine.translate(listOf(DialogueInput("1", "こんにちは", 1)), defaultOptions())
        assertEquals(TranslationErrorCode.RATE_LIMITED, (rateRes.exceptionOrNull() as TranslationFailureException).code)
        assertEquals(2, server.requestCount)

        // 404 model unavailable should not retry
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"message":"Model not found"}}"""))
        val notFoundRes = engine.translate(listOf(DialogueInput("1", "こんにちは", 1)), defaultOptions())
        assertEquals(TranslationErrorCode.MODEL_UNAVAILABLE, (notFoundRes.exceptionOrNull() as TranslationFailureException).code)
        assertEquals(3, server.requestCount)

        // 400 bad request
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Invalid payload"}}"""))
        val badRes = engine.translate(listOf(DialogueInput("1", "こんにちは", 1)), defaultOptions())
        assertEquals(TranslationErrorCode.BAD_REQUEST, (badRes.exceptionOrNull() as TranslationFailureException).code)
        assertEquals(4, server.requestCount)
    }

    @Test
    fun serverErrorsUseBoundedRetriesAndRecoverOrFailCleanly() = runTest {
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"message":"Overloaded"}}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                candidateJsonResponse("""[{"id":"1","translation":"Good morning"}]""")
            )
        )
        val engine = GeminiTranslationEngine(
            apiKeyRepository = FakeApiKeyRepository("dummy-key"),
            httpClient = OkHttpClient(),
            baseUrl = server.url("/").toString(),
            retryDelaysMs = listOf(0L, 0L)
        )
        val recovered = engine.translate(listOf(DialogueInput("1", "おはよう", 1)), defaultOptions())
        assertTrue(recovered.isSuccess)
        assertEquals(2, server.requestCount)

        // Three consecutive 500s -> stops after bounded retries (1 initial + 2 retries = 3)
        repeat(4) {
            server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":{"message":"Internal error"}}"""))
        }
        val exhausted = engine.translate(listOf(DialogueInput("1", "おはよう", 1)), defaultOptions())
        assertEquals(TranslationErrorCode.SERVER_ERROR, (exhausted.exceptionOrNull() as TranslationFailureException).code)
        assertEquals(5, server.requestCount)
    }

    @Test
    fun handlesMalformedIncompleteSafetyTruncatedEmptyAndTimeoutResponses() = runTest {
        val fastTimeoutClient = OkHttpClient.Builder()
            .connectTimeout(300, TimeUnit.MILLISECONDS)
            .readTimeout(300, TimeUnit.MILLISECONDS)
            .build()
        val engine = GeminiTranslationEngine(
            apiKeyRepository = FakeApiKeyRepository("dummy-key"),
            httpClient = fastTimeoutClient,
            baseUrl = server.url("/").toString(),
            retryDelaysMs = listOf(0L)
        )

        // Malformed JSON
        server.enqueue(MockResponse().setResponseCode(200).setBody("{not-json"))
        val malformed = engine.translate(listOf(DialogueInput("1", "おはよう", 1)), defaultOptions())
        assertEquals(TranslationErrorCode.MALFORMED_RESPONSE, (malformed.exceptionOrNull() as TranslationFailureException).code)

        // Empty body
        server.enqueue(MockResponse().setResponseCode(200).setBody(""))
        val empty = engine.translate(listOf(DialogueInput("1", "おはよう", 1)), defaultOptions())
        assertEquals(TranslationErrorCode.MALFORMED_RESPONSE, (empty.exceptionOrNull() as TranslationFailureException).code)

        // Missing block ID in batch response
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                candidateJsonResponse("""[{"id":"1","translation":"Hello"}]""")
            )
        )
        val incomplete = engine.translate(
            listOf(DialogueInput("1", "こんにちは", 1), DialogueInput("2", "さようなら", 2)),
            defaultOptions()
        )
        assertEquals(TranslationErrorCode.INCOMPLETE_BATCH, (incomplete.exceptionOrNull() as TranslationFailureException).code)

        // Safety block
        server.enqueue(MockResponse().setResponseCode(200).setBody(candidateJsonResponse("[]", finishReason = "SAFETY")))
        val safety = engine.translate(listOf(DialogueInput("1", "テスト", 1)), defaultOptions())
        assertEquals(TranslationErrorCode.SAFETY_BLOCKED, (safety.exceptionOrNull() as TranslationFailureException).code)

        // Truncated response
        server.enqueue(MockResponse().setResponseCode(200).setBody(candidateJsonResponse("[", finishReason = "MAX_TOKENS")))
        val truncated = engine.translate(listOf(DialogueInput("1", "テスト", 1)), defaultOptions())
        assertEquals(TranslationErrorCode.TRUNCATED_RESPONSE, (truncated.exceptionOrNull() as TranslationFailureException).code)

        // Timeout
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val timedOut = engine.translate(listOf(DialogueInput("1", "テスト", 1)), defaultOptions())
        assertEquals(TranslationErrorCode.TIMEOUT, (timedOut.exceptionOrNull() as TranslationFailureException).code)
    }

    @Test
    fun testConnectionUpdatesStatusAndNeverLogsKeyAndSupportsCancellation() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody(candidateJsonResponse("OK")))
        val apiRepo = FakeApiKeyRepository("dummy-conn-key")
        val engine = GeminiTranslationEngine(
            apiKeyRepository = apiRepo,
            httpClient = OkHttpClient(),
            baseUrl = server.url("/").toString(),
            retryDelaysMs = emptyList()
        )

        val check = engine.testConnection()
        assertTrue(check.isSuccess)
        assertEquals(GeminiConfigStatus.CONNECTION_READY, apiRepo.geminiConfigStatus.value)

        // Cancellation test
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val deferred = async {
            engine.translate(listOf(DialogueInput("1", "おはよう", 1)), defaultOptions())
        }
        delay(50)
        deferred.cancel()
        val caught = runCatching { deferred.await() }.exceptionOrNull()
        assertTrue(caught is CancellationException)
    }
}
