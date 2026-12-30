package com.example.data.local

import org.json.JSONArray
import org.json.JSONObject

/**
 * Provider API-key pool: keys the user adds once so the Leader can search/test
 * that provider's models and create Employees from it. Stored on-device only
 * (DataStore JSON, see AppPreferences.provider_pool_json). Raw keys never
 * appear in Leader-visible output: use [ProviderPool.maskedJson] /
 * [ProviderPool.summary] for anything the Leader (or logs) can see.
 */
data class PoolModelDatasheet(
    val id: String,
    val name: String = "",
    val context: Long? = null,
    /** USD per 1M tokens, when the provider exposes pricing. */
    val pricingPromptPer1M: Double? = null,
    val pricingCompletionPer1M: Double? = null,
    val free: Boolean = false,
    val capabilities: List<String> = emptyList(),
    val modality: String = ""
)

data class PoolModelTest(
    val status: String, // WORKING | FAILED | TIMEOUT
    val ms: Long = 0,
    val error: String = "",
    val at: Long = 0
)

data class ProviderPoolEntry(
    val id: String,
    val provider: String,
    val baseUrl: String,
    val apiKey: String,
    val models: List<PoolModelDatasheet> = emptyList(),
    val modelsAt: Long = 0,
    val tests: Map<String, PoolModelTest> = emptyMap()
) {
    val maskedKey: String get() = ProviderPool.maskKey(apiKey)
    val testedOkCount: Int get() = tests.values.count { it.status == "WORKING" }
}

object ProviderPool {
    fun maskKey(key: String): String {
        val k = key.trim()
        if (k.isEmpty()) return "not set"
        return if (k.length <= 4) "set (masked)" else "set (masked …${k.takeLast(4)})"
    }

    /** Provider-name match tolerant of case and preset aliases handled by caller canonicalisation. */
    fun matches(entry: ProviderPoolEntry, provider: String): Boolean =
        entry.provider.equals(provider.trim(), ignoreCase = true)

    fun find(pool: List<ProviderPoolEntry>, provider: String): ProviderPoolEntry? {
        val q = provider.trim()
        if (q.isBlank()) return null
        return pool.firstOrNull { it.id == q }
            ?: pool.firstOrNull { matches(it, q) }
            ?: pool.firstOrNull { it.provider.contains(q, ignoreCase = true) || q.contains(it.provider, ignoreCase = true) }
    }

    // ---- persistence JSON (contains raw key; on-device only, never log/return) ----
    fun encode(pool: List<ProviderPoolEntry>): String {
        val arr = JSONArray()
        pool.forEach { e ->
            arr.put(JSONObject()
                .put("id", e.id).put("provider", e.provider).put("baseUrl", e.baseUrl)
                .put("apiKey", e.apiKey).put("modelsAt", e.modelsAt)
                .put("models", JSONArray().apply { e.models.forEach { put(modelJson(it)) } })
                .put("tests", JSONObject().apply {
                    e.tests.forEach { (model, t) ->
                        put(model, JSONObject().put("status", t.status).put("ms", t.ms)
                            .put("error", t.error).put("at", t.at))
                    }
                }))
        }
        return arr.toString()
    }

    fun decode(raw: String?): List<ProviderPoolEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val modelsArr = o.optJSONArray("models") ?: JSONArray()
            val models = (0 until modelsArr.length()).mapNotNull { j ->
                modelsArr.optJSONObject(j)?.let { parseModel(it) }
            }
            val testsObj = o.optJSONObject("tests") ?: JSONObject()
            val tests = mutableMapOf<String, PoolModelTest>()
            testsObj.keys().forEach { model ->
                val t = testsObj.optJSONObject(model) ?: return@forEach
                tests[model] = PoolModelTest(
                    status = t.optString("status", "FAILED"),
                    ms = t.optLong("ms"), error = t.optString("error"), at = t.optLong("at")
                )
            }
            ProviderPoolEntry(
                id = o.optString("id"), provider = o.optString("provider"),
                baseUrl = o.optString("baseUrl"), apiKey = o.optString("apiKey"),
                models = models, modelsAt = o.optLong("modelsAt"), tests = tests
            ).takeIf { it.provider.isNotBlank() }
        }
    }

    private fun parseModel(o: JSONObject): PoolModelDatasheet? {
        val id = o.optString("id")
        if (id.isBlank()) return null
        val caps = o.optJSONArray("capabilities")?.let { a ->
            (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }
        } ?: emptyList()
        return PoolModelDatasheet(
            id = id, name = o.optString("name"),
            context = if (o.has("context") && !o.isNull("context")) o.optLong("context") else null,
            pricingPromptPer1M = if (o.has("pricingPromptPer1M") && !o.isNull("pricingPromptPer1M")) o.optDouble("pricingPromptPer1M") else null,
            pricingCompletionPer1M = if (o.has("pricingCompletionPer1M") && !o.isNull("pricingCompletionPer1M")) o.optDouble("pricingCompletionPer1M") else null,
            free = o.optBoolean("free"), capabilities = caps, modality = o.optString("modality")
        )
    }

    fun modelJson(m: PoolModelDatasheet): JSONObject = JSONObject()
        .put("id", m.id).put("name", m.name)
        .put("context", m.context ?: JSONObject.NULL)
        .put("pricingPromptPer1M", m.pricingPromptPer1M ?: JSONObject.NULL)
        .put("pricingCompletionPer1M", m.pricingCompletionPer1M ?: JSONObject.NULL)
        .put("free", m.free)
        .put("capabilities", JSONArray(m.capabilities))
        .put("modality", m.modality)

    fun testJson(t: PoolModelTest): JSONObject = JSONObject()
        .put("status", t.status).put("ms", t.ms).put("error", t.error).put("at", t.at)

    /** Leader-visible entry: masked key, datasheet + saved tests. Optional query filters models. */
    fun maskedEntryJson(e: ProviderPoolEntry, query: String = ""): JSONObject {
        val models = filterModels(e.models, query)
        return JSONObject()
            .put("id", e.id).put("provider", e.provider).put("baseUrl", e.baseUrl)
            .put("apiKey", e.maskedKey)
            .put("modelCount", e.models.size).put("modelsAt", e.modelsAt)
            .put("models", JSONArray().apply { models.forEach { put(modelJson(it)) } })
            .put("tests", JSONObject().apply { e.tests.forEach { (m, t) -> put(m, testJson(t)) } })
    }

    fun maskedJson(pool: List<ProviderPoolEntry>): JSONArray =
        JSONArray().apply { pool.forEach { put(maskedEntryJson(it)) } }

    fun filterModels(models: List<PoolModelDatasheet>, query: String): List<PoolModelDatasheet> {
        val q = query.trim().lowercase()
        if (q.isBlank()) return models
        val terms = q.split(Regex("\\s+")).filter { it.isNotBlank() }
        return models.filter { m ->
            val hay = (m.id + " " + m.name + " " + m.modality + " " + m.capabilities.joinToString(" ") +
                if (m.free) " free" else "").lowercase()
            terms.all { hay.contains(it) }
        }
    }

    /** Compact factual summary for the Leader manifest. Information only. */
    fun summary(pool: List<ProviderPoolEntry>, maxModelsPerProvider: Int = 12): String {
        if (pool.isEmpty()) return "none"
        return pool.joinToString(" | ") { e ->
            val shown = e.models.take(maxModelsPerProvider).joinToString(", ") { m ->
                buildString {
                    append(m.id)
                    if (m.free) append(" [free]")
                    m.context?.let { append(" ctx=$it") }
                    if (m.pricingPromptPer1M != null || m.pricingCompletionPer1M != null) {
                        append(" \$/1M in=${m.pricingPromptPer1M ?: "?"} out=${m.pricingCompletionPer1M ?: "?"}")
                    }
                    e.tests[m.id]?.let { append(" test=${it.status} ${it.ms}ms") }
                }
            }
            val more = if (e.models.size > maxModelsPerProvider) ", +${e.models.size - maxModelsPerProvider} more via pool_models" else ""
            val tested = if (e.tests.isEmpty()) "no tests saved"
                else "tests: ${e.tests.count { it.value.status == "WORKING" }}/${e.tests.size} working"
            "${e.provider} (key ${e.maskedKey}, base=${e.baseUrl.ifBlank { "preset default" }}, " +
                "${e.models.size} models known, $tested" +
                (if (shown.isBlank()) "" else ": $shown$more") + ")"
        }
    }
}
