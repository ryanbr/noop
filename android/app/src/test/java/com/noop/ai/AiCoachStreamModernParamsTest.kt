package com.noop.ai

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #2947: the streaming OpenAI path must be able to fall back to `max_completion_tokens`. */
class AiCoachStreamModernParamsTest {
    private val rejection =
        """{"error":{"message":"Unsupported parameter: 'max_tokens' is not supported with this model. Use 'max_completion_tokens' instead."}}"""

    @Test
    fun classicBodyUsesMaxTokens() {
        val b = AiCoach.openAiStreamBody("m", JSONArray(), modernParams = false)
        assertEquals(4096, b.getInt("max_tokens"))
        assertTrue(b.has("temperature"))
        assertFalse(b.has("max_completion_tokens"))
        assertTrue(b.getBoolean("stream"))
    }

    @Test
    fun modernBodyUsesMaxCompletionTokensAndNoTemperature() {
        val b = AiCoach.openAiStreamBody("m", JSONArray(), modernParams = true)
        assertEquals(4096, b.getInt("max_completion_tokens"))
        assertFalse(b.has("max_tokens"))
        assertFalse(b.has("temperature"))
        assertTrue(b.getBoolean("stream"))
    }

    @Test
    fun theReportedRejectionTriggersRetry() {
        assertTrue(AiCoach.shouldRetryOpenAiModernParams(rejection))
    }
}
