package com.noop.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OpenAiWireParamsTest {
    private val messages = JSONArray().put(JSONObject().put("role", "user").put("content", "test"))

    @Test fun openAiStreamingAndNonStreamingUseModernWireFormat() {
        for (stream in listOf(false, true)) for (model in listOf("gpt-6.1-terra", "gpt-6-luna", "gpt-6.2-sol")) {
            val body = OpenAiWireParams.build(AiProvider.OPENAI, model, messages, false, stream)
            assertEquals(model, body.getString("model"))
            assertEquals(4096, body.getInt("max_completion_tokens"))
            assertEquals("low", body.getString("reasoning_effort"))
            assertFalse(body.has("temperature"))
            assertFalse(body.has("max_tokens"))
            assertEquals(stream, body.optBoolean("stream"))
            assertEquals(messages.toString(), body.getJSONArray("messages").toString())
        }
    }
    @Test fun olderOpenAiModelDoesNotReceiveReasoningSetting() {
        val body = OpenAiWireParams.build(AiProvider.OPENAI, "gpt-4.1", messages, true, true)
        assertFalse(body.has("reasoning_effort"))
        assertTrue(body.has("max_completion_tokens"))
    }
    @Test fun customLegacyAndModernRetryStayCompatible() {
        val legacy = OpenAiWireParams.build(AiProvider.CUSTOM, "local", messages, false, true)
        assertEquals(4096, legacy.getInt("max_tokens"))
        assertEquals(0.6, legacy.getDouble("temperature"), 0.001)
        assertFalse(legacy.has("max_completion_tokens"))
        val retry = OpenAiWireParams.build(AiProvider.CUSTOM, "local", messages, true, false)
        assertTrue(retry.has("max_completion_tokens"))
        assertFalse(retry.has("reasoning_effort"))
        assertFalse(retry.has("max_tokens"))
    }
}
