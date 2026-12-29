package com.noop.ai

import org.json.JSONArray
import org.json.JSONObject

/** Shared OpenAI request shape for regular and streamed chat. Custom servers retain their
 * existing legacy wire format, unless the existing non-streaming retry requests modern params. */
internal object OpenAiWireParams {
    fun build(provider: AiProvider, model: String, messages: JSONArray,
              modernParams: Boolean, stream: Boolean): JSONObject {
        val body = JSONObject().put("model", model).put("messages", messages)
        if (provider == AiProvider.OPENAI || modernParams) {
            body.put("max_completion_tokens", 4096)
            if (provider == AiProvider.OPENAI && model.startsWith("gpt-6")) {
                body.put("reasoning_effort", "low")
            }
        } else {
            body.put("temperature", 0.6).put("max_tokens", 4096)
        }
        if (stream) body.put("stream", true)
        return body
    }
}
