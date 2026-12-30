package com.example

import com.example.data.network.ApiFormat
import com.example.data.network.EndpointClient
import com.example.data.network.SimpleChatTurn
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EffortPayloadTest {
    private val client = EndpointClient(OkHttpClient())
    private val turns = listOf(SimpleChatTurn("user", "hi"))

    @Test fun responsesHighAndMaxDistinct() {
        val high = client.buildPayloadForFormat(ApiFormat.RESPONSES, "m", turns, 0, effort = "High", provider = "Meta")!!
        val max = client.buildPayloadForFormat(ApiFormat.RESPONSES, "m", turns, 0, effort = "Max", provider = "Meta")!!
        assertEquals("high", high.getJSONObject("reasoning").getString("effort"))
        assertEquals("xhigh", max.getJSONObject("reasoning").getString("effort"))
        assertTrue(max.getInt("max_output_tokens") > high.getInt("max_output_tokens"))
    }
    @Test fun openAiCompatEffortReal() {
        val p = client.buildPayloadForFormat(ApiFormat.OPENAI_COMPATIBLE, "m", turns, 0, effort = "Max", provider = "OpenAI")!!
        assertEquals("xhigh", p.getString("reasoning_effort"))
        val g = client.buildPayloadForFormat(ApiFormat.OPENAI_COMPATIBLE, "m", turns, 0, effort = "High", provider = "Groq")!!
        assertEquals("high", g.getString("reasoning_effort"))
    }
    @Test fun anthropicAndGeminiBudgetsDistinct() {
        val aHigh = client.buildPayloadForFormat(ApiFormat.ANTHROPIC, "m", turns, 0, effort = "High")!!
        val aMax = client.buildPayloadForFormat(ApiFormat.ANTHROPIC, "m", turns, 0, effort = "Max")!!
        assertEquals(8192, aHigh.getJSONObject("thinking").getInt("budget_tokens"))
        assertEquals(16384, aMax.getJSONObject("thinking").getInt("budget_tokens"))
        val gMax = client.buildPayloadForFormat(ApiFormat.GEMINI_NATIVE, "m", turns, 0, effort = "Max")!!
        assertEquals(16384, gMax.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getInt("thinkingBudget"))
        val gLow = client.buildPayloadForFormat(ApiFormat.GEMINI_NATIVE, "m", turns, 0, effort = "Low")!!
        assertEquals(1024, gLow.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getInt("thinkingBudget"))
    }
}
