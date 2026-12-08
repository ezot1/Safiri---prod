package com.example.network

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

object GeminiRepository {

    private const val TAG = "GeminiRepository"
    private const val MAX_PROMPT_CHARS = 800
    private const val PRIMARY_TIMEOUT_MS = 25_000L
    private const val FALLBACK_TIMEOUT_MS = 35_000L

    private const val PRIMARY_MODEL_NAME = "gemini-4-hydrogen"
    private const val FALLBACK_MODEL_NAME = "gemini-3.5-flash-lite"

    private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
    private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
    private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
        "unavailable",
        "overloaded",
        "high demand",
        "resource exhausted",
        "resource_exhausted",
        "quota",
        "rate limit",
        "too many requests",
        "deadline exceeded"
    )

    private val inFlightMutex = Mutex()

    private val sharedSystemInstruction = content {
        text(
            "You are Safiri Transit AI, a helpful school transport and Nairobi mobility assistant. " +
                "Provide concise, accurate, safety-first guidance for parents, drivers, and school administrators."
        )
    }

    private val fastLiteModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL_NAME,
            systemInstruction = sharedSystemInstruction,
            generationConfig = generationConfig {
                temperature = 0.3f
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    private val primaryLowThinkingModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL_NAME,
            systemInstruction = sharedSystemInstruction,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    private val primaryMediumThinkingModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL_NAME,
            systemInstruction = sharedSystemInstruction,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MEDIUM
                }
            }
        )
    }

    private fun validatePrompt(prompt: String): String? {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return "Please enter a prompt first."
        if (trimmed.length > MAX_PROMPT_CHARS) {
            return "Prompt is too long (${trimmed.length}/$MAX_PROMPT_CHARS characters)."
        }
        return null
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun streamText(model: GenerativeModel, prompt: String): String {
        val buffer = StringBuilder()
        model.generateContentStream(prompt).collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) {
                buffer.append(delta)
            }
        }
        return buffer.toString().trim()
    }

    private suspend fun runWithFallback(
        primary: GenerativeModel = primaryLowThinkingModel,
        fallback: GenerativeModel = fastLiteModel,
        prompt: String
    ): String {
        try {
            val result = withTimeout(PRIMARY_TIMEOUT_MS) { streamText(primary, prompt) }
            if (result.isNotBlank()) return result
            Log.w(TAG, "Primary model returned blank text; falling back to $FALLBACK_MODEL_NAME")
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }

        val fallbackText = withTimeout(FALLBACK_TIMEOUT_MS) { streamText(fallback, prompt) }
        return fallbackText.takeIf { it.isNotBlank() } ?: "Model returned an empty response."
    }

    /**
     * Low-Latency Fast Assistant using gemini-3.5-flash-lite (ThinkingLevel.MINIMAL).
     */
    suspend fun generateFastResponse(prompt: String): String = withContext(Dispatchers.IO) {
        validatePrompt(prompt)?.let { return@withContext it }
        executeGuarded {
            val text = withTimeout(PRIMARY_TIMEOUT_MS) {
                streamText(fastLiteModel, prompt.trim())
            }
            text.takeIf { it.isNotBlank() } ?: "Model returned an empty response."
        }
    }

    /**
     * Location-aware Transit Assistant using gemini-4-hydrogen (ThinkingLevel.LOW) + gemini-3.5-flash-lite failover.
     */
    suspend fun generateMapsGroundedResponse(
        prompt: String,
        userLocation: String = "Nairobi, Kenya"
    ): String = withContext(Dispatchers.IO) {
        validatePrompt(prompt)?.let { return@withContext it }
        val fullPrompt = "Transit location context: $userLocation. Provide practical local route and traffic guidance for this query: ${prompt.trim()}"
        executeGuarded {
            runWithFallback(primary = primaryLowThinkingModel, prompt = fullPrompt)
        }
    }

    /**
     * High Thinking / Structured Safety Analysis using gemini-4-hydrogen (ThinkingLevel.MEDIUM) + gemini-3.5-flash-lite failover.
     */
    suspend fun generateHighThinkingResponse(prompt: String): String = withContext(Dispatchers.IO) {
        validatePrompt(prompt)?.let { return@withContext it }
        val analysisPrompt = "Think step by step and provide a structured safety, risk, and contingency analysis for: ${prompt.trim()}"
        executeGuarded {
            runWithFallback(primary = primaryMediumThinkingModel, prompt = analysisPrompt)
        }
    }

    /**
     * General tasks using gemini-4-hydrogen (ThinkingLevel.LOW) + gemini-3.5-flash-lite failover.
     */
    suspend fun generateGeneralResponse(prompt: String): String = withContext(Dispatchers.IO) {
        validatePrompt(prompt)?.let { return@withContext it }
        executeGuarded {
            runWithFallback(primary = primaryLowThinkingModel, prompt = prompt.trim())
        }
    }

    /**
     * Complex Reasoning & Analysis using gemini-4-hydrogen (ThinkingLevel.MEDIUM) + gemini-3.5-flash-lite failover.
     */
    suspend fun generateComplexAnalysis(prompt: String): String = withContext(Dispatchers.IO) {
        validatePrompt(prompt)?.let { return@withContext it }
        val analysisPrompt = "Provide a detailed analytical breakdown and actionable recommendations for: ${prompt.trim()}"
        executeGuarded {
            runWithFallback(primary = primaryMediumThinkingModel, prompt = analysisPrompt)
        }
    }

    private suspend fun executeGuarded(block: suspend () -> String): String {
        if (!inFlightMutex.tryLock()) {
            return "An AI request is already in progress. Please wait for it to finish."
        }
        return try {
            block()
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Firebase AI generation timed out", e)
            "Generation timed out. Please try again."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI generation failed", e)
            e.localizedMessage ?: "Firebase AI generation failed."
        } finally {
            inFlightMutex.unlock()
        }
    }
}
