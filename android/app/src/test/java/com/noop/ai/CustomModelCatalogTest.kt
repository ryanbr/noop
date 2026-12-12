package com.noop.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class CustomModelCatalogTest {

    @Test
    fun `custom provider keeps gateway catalog models`() {
        val body = """
            {
              "service": "Gateway",
              "catalog": [
                {"tool": "OpenAI", "models": ["gpt-5", "gpt-5.5"]},
                {"tool": "Other", "models": ["claude-sonnet-4-6@default", "gpt-5"]}
              ]
            }
        """.trimIndent()

        assertEquals(
            listOf("gpt-5", "gpt-5.5", "claude-sonnet-4-6@default"),
            AiCoach.parseOpenAiCompatibleModels(AiProvider.CUSTOM, body),
        )
    }

    @Test
    fun `openai provider still filters data envelope to chat models`() {
        val body = """
            {
              "data": [
                {"id": "gpt-4o", "shutdown_date": "2027-01-14"},
                {"id": "gpt-6.3-astra"},
                {"id": "gpt-5.5", "shutdown_date": "2026-12-12"},
                {"id": "gpt-4.1-nano"},
                {"id": "gpt-4o-mini-transcribe"},
                {"id": "gpt-image-2.6-sunburst"},
                {"id": "o3-mini"},
                {"id": "text-embedding-3-large"}
              ]
            }
        """.trimIndent()

        assertEquals(
            listOf("gpt-4o", "gpt-6.3-astra"),
            AiCoach.parseOpenAiCompatibleModels(AiProvider.OPENAI, body, utcToday = "2026-12-12"),
        )
    }
}
