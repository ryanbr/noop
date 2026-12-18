package com.noop.ai

import com.noop.data.WhoopDao
import com.noop.data.WhoopRepository
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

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

/**
 * #2947: the retry WIRING, not just its predicate. A scripted [OkHttpClient] stands in for the provider,
 * so the real [AiCoach.callOpenAiCompatibleStream] runs end to end: first request, 400 rejection,
 * retry shape, delta delivery. No network.
 */
class AiCoachStreamRetryWiringTest {
    private val rejection =
        """{"error":{"message":"Unsupported parameter: 'max_tokens' is not supported with this model. Use 'max_completion_tokens' instead."}}"""
    private val sse =
        "data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}\n\n" +
            "data: {\"choices\":[{\"delta\":{\"content\":\"lo\"}}]}\n\n" +
            "data: [DONE]\n\n"

    private class Scripted(private val replies: List<Pair<Int, String>>) {
        val bodies = mutableListOf<JSONObject>()
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val buf = Buffer()
            chain.request().body!!.writeTo(buf)
            bodies += JSONObject(buf.readUtf8())
            val (code, text) = replies[bodies.size - 1]
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("scripted")
                .body(text.toResponseBody("application/json".toMediaType())).build()
        }.build()
    }

    private fun coach(scripted: Scripted): AiCoach {
        val dao = Proxy.newProxyInstance(
            WhoopDao::class.java.classLoader, arrayOf(WhoopDao::class.java),
        ) { _, m, _ -> throw UnsupportedOperationException("stream path must not touch the repo (${m.name})") } as WhoopDao
        return AiCoach(WhoopRepository(dao)).also { it.http = scripted.client }
    }

    private fun stream(c: AiCoach, deltas: MutableList<String>) = c.callOpenAiCompatibleStream(
        AiProvider.OPENAI, "https://example.test/v1/chat/completions", "m", "k",
        listOf(ChatMsg(role = "user", text = "hi")), "sys", { deltas += it },
    )

    @Test
    fun a400NamingTheParamsRetriesOnceWithModernShapeAndDeliversTheReplyOnce() {
        val s = Scripted(listOf(400 to rejection, 200 to sse))
        val deltas = mutableListOf<String>()
        stream(coach(s), deltas)
        assertEquals(2, s.bodies.size)
        assertTrue(s.bodies[0].has("max_tokens") && s.bodies[0].has("temperature"))
        assertFalse(s.bodies[0].has("max_completion_tokens"))
        assertEquals(4096, s.bodies[1].getInt("max_completion_tokens"))
        assertFalse(s.bodies[1].has("max_tokens") || s.bodies[1].has("temperature"))
        assertEquals(listOf("Hel", "lo"), deltas)
    }

    @Test
    fun aUnrelated400IsNotRetriedAndKeepsTheProviderMessage() {
        val s = Scripted(listOf(400 to """{"error":{"message":"Your messages are empty."}}"""))
        val deltas = mutableListOf<String>()
        val e = runCatching { stream(coach(s), deltas) }.exceptionOrNull()
        assertEquals(1, s.bodies.size)
        assertTrue(e!!.message!!.contains("HTTP 400") && e.message!!.contains("Your messages are empty."))
        assertTrue(deltas.isEmpty())
    }

    @Test
    fun aSecond400IsSurfacedNotLooped() {
        val s = Scripted(listOf(400 to rejection, 400 to rejection))
        val e = runCatching { stream(coach(s), mutableListOf()) }.exceptionOrNull()
        assertEquals(2, s.bodies.size)
        assertTrue(e!!.message!!.contains("HTTP 400"))
    }
}
