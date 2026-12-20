package com.noop.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CoachReasoningTest {
    @Test fun requestsMatchSwiftForArbitraryDeploymentNames() {
        // Swift CoachReasoning.perform output. Compare JSON values, not key order.
        val expected = """
            {"max_tokens":4096,"messages":[],"model":"alias","stream":true,"temperature":0.59999999999999998}
            {"max_completion_tokens":4096,"messages":[],"model":"alias","stream":true}
            {"max_tokens":4096,"messages":[],"model":"alias","temperature":0.59999999999999998}
            {"max_completion_tokens":4096,"messages":[],"model":"alias"}
            {"max_completion_tokens":4096,"messages":[],"model":"alias","reasoning_effort":"low","stream":true}
            {"max_completion_tokens":4096,"messages":[],"model":"alias","reasoning_effort":"low"}
            {"max_completion_tokens":4096,"messages":[],"model":"alias","reasoning_effort":"medium","stream":true}
            {"max_completion_tokens":4096,"messages":[],"model":"alias","reasoning_effort":"medium"}
            {"max_completion_tokens":4096,"messages":[],"model":"alias","reasoning_effort":"high","stream":true}
            {"max_completion_tokens":4096,"messages":[],"model":"alias","reasoning_effort":"high"}
        """.trimIndent().lines()
        val requests = mutableListOf<JSONObject>()
        for (effort in CoachReasoning.entries) {
            for (stream in listOf(true, false)) {
                effort.perform("alias", JSONArray(), stream) { body ->
                    requests.add(body)
                    if (body.has("max_tokens")) throw CoachParameterError("400", "Use max_completion_tokens instead")
                }
            }
        }
        assertEquals(expected.size, requests.size)
        expected.zip(requests).forEach { (line, body) ->
            val oracle = JSONObject(line)
            if (oracle.has("temperature")) oracle.put("temperature", oracle.getDouble("temperature"))
            assertTrue("$line vs $body", oracle.similar(body))
        }
    }

    @Test fun noRetryForUnrelatedErrorsOrExplicitEffortAndOnlyOneRetryOtherwise() {
        fun attempts(effort: CoachReasoning, detail: String): Int {
            var count = 0
            assertThrows(CoachParameterError::class.java) {
                effort.perform("alias", JSONArray(), true) {
                    count++
                    throw CoachParameterError("400", detail)
                }
            }
            return count
        }
        assertEquals(1, attempts(CoachReasoning.AUTOMATIC, "unsupported model"))
        assertEquals(1, attempts(CoachReasoning.HIGH, "temperature"))
        assertEquals(2, attempts(CoachReasoning.AUTOMATIC, "unsupported max_tokens"))
    }
}
