package com.example

import com.example.data.local.AgentEntity
import com.example.data.local.PoolModelDatasheet
import com.example.data.local.PoolModelTest
import com.example.data.local.ProviderPool
import com.example.data.local.ProviderPoolEntry
import com.example.data.network.ApiFormat
import com.example.data.network.EndpointClient
import com.example.data.repository.AgentRuntime
import org.junit.Assert.*
import org.junit.Test

class ProviderPoolTest {
    private val entry = ProviderPoolEntry(
        id = "pool-1", provider = "OpenRouter", baseUrl = "https://openrouter.ai/api/v1",
        apiKey = "sk-or-secret-abcd1234",
        models = listOf(
            PoolModelDatasheet("vendor/model:free", "Model Free", 131072, 0.0, 0.0, true, listOf("text"), "text->text"),
            PoolModelDatasheet("vendor/model", "Model", 200000, 0.15, 0.6, false)
        ),
        modelsAt = 42,
        tests = mapOf("vendor/model:free" to PoolModelTest("WORKING", 123, "", 99))
    )

    @Test fun encodeDecodeRoundTripAndMasking() {
        val decoded = ProviderPool.decode(ProviderPool.encode(listOf(entry)))
        assertEquals(listOf(entry), decoded)
        val masked = ProviderPool.maskedJson(listOf(entry)).toString()
        assertFalse(masked.contains("sk-or-secret"))
        assertTrue(masked.contains("masked"))
        assertTrue(masked.contains("vendor/model:free"))
        assertFalse(ProviderPool.summary(listOf(entry)).contains("sk-or-secret"))
        assertEquals(1, entry.testedOkCount)
    }

    @Test fun filterModelsSearch() {
        assertEquals(1, ProviderPool.filterModels(entry.models, "free").size)
        assertEquals(2, ProviderPool.filterModels(entry.models, "vendor").size)
        assertEquals(0, ProviderPool.filterModels(entry.models, "vision").size)
    }

    @Test fun parseOpenRouterDatasheet() {
        val raw = """{"data":[
          {"id":"vendor/model:free","name":"Model Free","context_length":131072,
           "architecture":{"modality":"text->text","input_modalities":["text"]},
           "pricing":{"prompt":"0","completion":"0"},
           "supported_parameters":["tools"]},
          {"id":"vendor/paid","name":"Paid","context_length":200000,
           "pricing":{"prompt":"0.00000015","completion":"0.0000006"}}
        ]}"""
        val models = EndpointClient().parseModelDatasheets(raw, ApiFormat.OPENAI_COMPATIBLE)
        assertEquals(2, models.size)
        val free = models.first { it.id.endsWith(":free") }
        assertTrue(free.free)
        assertEquals(131072L, free.context)
        assertEquals("text->text", free.modality)
        assertTrue(free.capabilities.contains("tools"))
        val paid = models.first { it.id == "vendor/paid" }
        assertFalse(paid.free)
        assertEquals(0.15, paid.pricingPromptPer1M!!, 1e-9)
        assertEquals(0.6, paid.pricingCompletionPer1M!!, 1e-9)
    }

    @Test fun leaderManifestCarriesPoolInfoMasked() {
        val leader = AgentEntity("main-agent", "Main Agent", "Leader", "cpu", "Meta",
            "https://api.meta.ai/v1", "leader-key", "muse-spark-1.1", "Low")
        val m = AgentRuntime.leaderManifest(leader, emptyList(), emptyList(), listOf(entry))
        assertTrue(m.contains("Provider key pool"))
        assertTrue(m.contains("OpenRouter"))
        assertTrue(m.contains("pool_models"))
        assertTrue(m.contains("pool_test_models"))
        assertFalse(m.contains("sk-or-secret"))
        assertFalse(m.lowercase().contains("you must"))
    }
}
