package com.noop.ai

import org.json.JSONArray
import org.json.JSONObject

internal class CoachParameterError(message: String, val detail: String) : Exception(message)

enum class CoachReasoning {
    AUTOMATIC, LOW, MEDIUM, HIGH;

    // Only the initial HTTP status can trigger a retry, never a broken stream after a delta.
    internal fun <T> perform(model: String, messages: JSONArray, stream: Boolean, send: (JSONObject) -> T): T {
        fun body(modern: Boolean) = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            if (stream) put("stream", true)
            if (modern) {
                put("max_completion_tokens", 4096)
                if (this@CoachReasoning != AUTOMATIC) put("reasoning_effort", name.lowercase())
            } else {
                put("max_tokens", 4096)
                put("temperature", 0.6)
            }
        }

        try {
            return send(body(modern = this != AUTOMATIC))
        } catch (error: CoachParameterError) {
            val detail = error.detail.lowercase()
            if (this != AUTOMATIC || listOf("max_tokens", "max_completion_tokens", "temperature").none { it in detail }) {
                throw error
            }
            return send(body(modern = true))
        }
    }
}
