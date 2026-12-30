package com.example.data.network

import com.example.data.local.AgentEntity
import com.example.data.local.McpServerEntity
import com.example.data.local.ModelEntryEntity
import com.example.data.local.PoolModelDatasheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.TimeUnit

data class FetchModelsResult(
    val models: List<ModelEntryEntity>,
    val error: String? = null,
    val statusCode: Int? = null,
    val latencyMs: Long = 0
)

data class FetchDatasheetsResult(
    val models: List<PoolModelDatasheet>,
    val error: String? = null,
    val statusCode: Int? = null,
    val latencyMs: Long = 0
)

data class PingResult(
    val success: Boolean,
    val latencyMs: Long,
    val statusCode: Int? = null,
    val error: String? = null,
    val isTimeout: Boolean = false
)

data class AgentToolDefinition(
    val name: String,
    val description: String,
    val parametersJson: String
)

data class ToolCallRequest(
    val id: String,
    val name: String,
    val argumentsJson: String
)

data class ChatCompletionResult(
    val success: Boolean,
    val content: String = "",
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val latencyMs: Long = 0,
    val statusCode: Int? = null,
    val error: String? = null,
    val toolCalls: List<ToolCallRequest> = emptyList()
)

data class McpTestResult(
    val success: Boolean,
    val toolsCount: Int = 0,
    val toolsPreview: String = "",
    val error: String? = null,
    val latencyMs: Long = 0
)

data class ParsedMcpImportResult(
    val servers: List<McpServerEntity>,
    val error: String? = null
)

data class SimpleChatTurn(
    val role: String, // "user", "assistant", "system", "tool"
    val content: String,
    val toolCallId: String? = null,
    val toolName: String? = null,
    val toolCalls: List<ToolCallRequest> = emptyList()
)

class EndpointClient(baseClient: OkHttpClient? = null) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val maxResponseBytes = 2L * 1024L * 1024L

    private val client: OkHttpClient = (baseClient ?: OkHttpClient.Builder().build())
        .newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val pingClient: OkHttpClient = client.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    fun isValidHttpUrl(rawUrl: String): Boolean {
        val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return false
        return parsed.scheme == "http" || parsed.scheme == "https"
    }

    fun isInsecureRemoteHttp(rawUrl: String): Boolean {
        val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return false
        if (parsed.scheme != "http") return false
        val host = parsed.host.lowercase()
        return host != "localhost" && host != "127.0.0.1" && host != "10.0.2.2"
    }

    private fun normalizeBaseUrl(raw: String): String {
        var base = raw.trim().trimEnd('/')
        for (suffix in listOf("/chat/completions", "/messages", "/models", "/responses")) {
            if (base.endsWith(suffix, ignoreCase = true)) { base = base.dropLast(suffix.length).trimEnd('/'); break }
        }
        return base
    }
    private fun isLocalBase(base: String): Boolean {
        val host = base.toHttpUrlOrNull()?.host?.lowercase() ?: return false
        return host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" || host.startsWith("192.168.") || host.startsWith("10.")
    }
    internal fun cleanKey(raw: String): String =
        raw.trim().filter { it.code in 33..126 }

    private fun effectiveBase(agent: AgentEntity): String {
        var base = normalizeBaseUrl(agent.baseUrl)
        val preset = ProviderPresets.findByName(agent.provider)
        if (preset?.name == "Meta" && base.contains("api.llama.com")) base = "https://api.meta.ai/v1"
        if (base.isBlank() && preset != null) base = preset.defaultBaseUrl
        return base
    }

    private fun missingKeyError(agent: AgentEntity, base: String): String? =
        if (agent.apiKey.isBlank() && !isLocalBase(base)) "API key missing for ${agent.provider}. Enter your API key in Agent Settings." else null

    private fun readBoundedBody(response: okhttp3.Response): String {
        val body = response.body ?: return ""
        val text = body.string()
        return if (text.length > maxResponseBytes) text.substring(0, maxResponseBytes.toInt()) else text
    }

    suspend fun fetchModels(agent: AgentEntity): FetchModelsResult = withContext(Dispatchers.IO) {
        val base = effectiveBase(agent)
        if (!isValidHttpUrl(base)) {
            return@withContext FetchModelsResult(emptyList(), error = "Enter a valid http:// or https:// Base URL.")
        }
        missingKeyError(agent, base)?.let { return@withContext FetchModelsResult(emptyList(), error = it) }

        val format = ProviderPresets.inferApiFormat(agent.provider, base)
        val url = when (format) {
            ApiFormat.GEMINI_NATIVE -> "$base/models?key=${cleanKey(agent.apiKey)}"
            else -> "$base/models"
        }

        val start = System.currentTimeMillis()
        try {
            val reqBuilder = Request.Builder().url(url).get()
            applyAuthHeaders(reqBuilder, format, agent.apiKey)
            pingClient.newCall(reqBuilder.build()).execute().use { response ->
                val latency = System.currentTimeMillis() - start
                val raw = readBoundedBody(response)
                if (!response.isSuccessful) {
                    if (format == ApiFormat.ANTHROPIC && response.code == 404) {
                        val fallback = ProviderPresets.anthropicStarterModels.map { id ->
                            buildModelEntry(agent.id, id)
                        }
                        return@withContext FetchModelsResult(fallback, statusCode = response.code, latencyMs = latency)
                    }
                    return@withContext FetchModelsResult(
                        models = emptyList(),
                        error = extractErrorMessage(raw, response.code),
                        statusCode = response.code,
                        latencyMs = latency
                    )
                }

                val parsedIds = parseModelIds(raw, format)
                val entries = parsedIds.distinct().sorted().map { id ->
                    buildModelEntry(agent.id, id)
                }
                FetchModelsResult(models = entries, statusCode = response.code, latencyMs = latency)
            }
        } catch (e: SocketTimeoutException) {
            FetchModelsResult(emptyList(), error = "Request timed out", latencyMs = System.currentTimeMillis() - start)
        } catch (e: IOException) {
            FetchModelsResult(
                emptyList(),
                error = e.message ?: "Network error contacting endpoint",
                latencyMs = System.currentTimeMillis() - start
            )
        } catch (e: Exception) {
            FetchModelsResult(
                emptyList(),
                error = e.message ?: "Could not parse models response",
                latencyMs = System.currentTimeMillis() - start
            )
        }
    }


    /**
     * Live /models with datasheet fields where the provider exposes them
     * (OpenRouter pricing/context/modality, Gemini token limits, etc.).
     * Takes any agent-shaped config (a pool entry is passed as a temp agent).
     */
    suspend fun fetchModelDatasheets(agent: AgentEntity): FetchDatasheetsResult = withContext(Dispatchers.IO) {
        val base = effectiveBase(agent)
        if (!isValidHttpUrl(base)) {
            return@withContext FetchDatasheetsResult(emptyList(), error = "Enter a valid http:// or https:// Base URL.")
        }
        missingKeyError(agent, base)?.let { return@withContext FetchDatasheetsResult(emptyList(), error = it) }
        val format = ProviderPresets.inferApiFormat(agent.provider, base)
        val url = when (format) {
            ApiFormat.GEMINI_NATIVE -> "$base/models?key=${cleanKey(agent.apiKey)}"
            else -> "$base/models"
        }
        val start = System.currentTimeMillis()
        try {
            val reqBuilder = Request.Builder().url(url).get()
            applyAuthHeaders(reqBuilder, format, agent.apiKey)
            pingClient.newCall(reqBuilder.build()).execute().use { response ->
                val latency = System.currentTimeMillis() - start
                val raw = readBoundedBody(response)
                if (!response.isSuccessful) {
                    if (format == ApiFormat.ANTHROPIC && response.code == 404) {
                        return@withContext FetchDatasheetsResult(
                            ProviderPresets.anthropicStarterModels.map { PoolModelDatasheet(id = it) },
                            statusCode = response.code, latencyMs = latency)
                    }
                    return@withContext FetchDatasheetsResult(emptyList(),
                        error = extractErrorMessage(raw, response.code),
                        statusCode = response.code, latencyMs = latency)
                }
                FetchDatasheetsResult(parseModelDatasheets(raw, format),
                    statusCode = response.code, latencyMs = latency)
            }
        } catch (e: SocketTimeoutException) {
            FetchDatasheetsResult(emptyList(), error = "Request timed out", latencyMs = System.currentTimeMillis() - start)
        } catch (e: IOException) {
            FetchDatasheetsResult(emptyList(), error = e.message ?: "Network error contacting endpoint",
                latencyMs = System.currentTimeMillis() - start)
        } catch (e: Exception) {
            FetchDatasheetsResult(emptyList(), error = e.message ?: "Could not parse models response",
                latencyMs = System.currentTimeMillis() - start)
        }
    }

    internal fun parseModelDatasheets(raw: String, format: ApiFormat): List<PoolModelDatasheet> {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("data") ?: root.optJSONArray("models") ?: return emptyList()
        val out = mutableListOf<PoolModelDatasheet>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = (if (format == ApiFormat.GEMINI_NATIVE) o.optString("name").removePrefix("models/")
                      else o.optString("id").ifBlank { o.optString("name") }).trim()
            if (id.isBlank()) continue
            val pricing = o.optJSONObject("pricing")
            fun pricePer1M(vararg keys: String): Double? {
                if (pricing == null) return null
                for (k in keys) {
                    if (!pricing.has(k) || pricing.isNull(k)) continue
                    val v = pricing.optString(k).toDoubleOrNull() ?: pricing.optDouble(k, Double.NaN)
                    if (v.isNaN()) continue
                    return if (k.contains("1m", true) || k.contains("million", true)) v else v * 1_000_000.0
                }
                return null
            }
            val promptPer1M = pricePer1M("prompt", "input", "prompt_per_1m", "input_per_1m", "prompt_per_million")
            val completionPer1M = pricePer1M("completion", "output", "completion_per_1m", "output_per_1m", "completion_per_million")
            val context = listOf("context_length", "contextLength", "context_window", "max_context_length",
                    "inputTokenLimit", "max_input_tokens", "context")
                .firstNotNullOfOrNull { k -> if (o.has(k) && !o.isNull(k)) o.optLong(k).takeIf { it > 0 } else null }
                ?: o.optJSONObject("top_provider")?.optLong("context_length")?.takeIf { it > 0 }
            val arch = o.optJSONObject("architecture")
            val modality = arch?.optString("modality")?.ifBlank { null }
                ?: o.optString("modality").ifBlank { "" }
            val caps = mutableListOf<String>()
            fun addCaps(a: JSONArray?) { if (a != null) for (j in 0 until a.length()) a.optString(j).takeIf { it.isNotBlank() }?.let { caps.add(it) } }
            addCaps(arch?.optJSONArray("input_modalities"))
            addCaps(arch?.optJSONArray("output_modalities"))
            addCaps(o.optJSONArray("supported_parameters"))
            addCaps(o.optJSONArray("supportedGenerationMethods"))
            addCaps(o.optJSONArray("capabilities"))
            o.optJSONObject("capabilities")?.keys()?.forEach { k ->
                if (o.optJSONObject("capabilities")?.optBoolean(k) == true) caps.add(k)
            }
            val free = id.endsWith(":free", ignoreCase = true) ||
                (promptPer1M != null && completionPer1M != null && promptPer1M == 0.0 && completionPer1M == 0.0)
            out.add(PoolModelDatasheet(
                id = id,
                name = o.optString("name").takeIf { it != id } ?: o.optString("display_name").ifBlank { o.optString("displayName") },
                context = context,
                pricingPromptPer1M = promptPer1M,
                pricingCompletionPer1M = completionPer1M,
                free = free,
                capabilities = caps.distinct(),
                modality = modality
            ))
        }
        return out.distinctBy { it.id }.sortedBy { it.id }
    }

    suspend fun pingModel(agent: AgentEntity, modelId: String): PingResult = withContext(Dispatchers.IO) {
        val base = effectiveBase(agent)
        if (!isValidHttpUrl(base)) {
            return@withContext PingResult(false, 0, error = "Invalid Base URL")
        }
        val targetModel = modelId.trim()
        if (targetModel.isEmpty()) {
            return@withContext PingResult(false, 0, error = "No model selected")
        }

        val res = executeCompletion(
            agent = agent.copy(selectedModel = targetModel),
            turns = listOf(SimpleChatTurn("user", "Reply with OK.")),
            maxTokens = 256,
            httpClient = pingClient
        )
        PingResult(
            success = res.success,
            latencyMs = res.latencyMs,
            statusCode = res.statusCode,
            error = res.error,
            isTimeout = res.error?.contains("timed out", ignoreCase = true) == true
        )
    }

    suspend fun pingChatbotLink(rawUrl: String): PingResult = withContext(Dispatchers.IO) {
        val normalized = rawUrl.trim().let {
            if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it"
        }
        if (!isValidHttpUrl(normalized)) {
            return@withContext PingResult(false, 0, error = "Invalid URL")
        }
        val start = System.currentTimeMillis()
        try {
            val request = Request.Builder().url(normalized).get().build()
            pingClient.newCall(request).execute().use { response ->
                val latency = System.currentTimeMillis() - start
                PingResult(
                    success = response.isSuccessful || response.code in 300..399,
                    latencyMs = latency,
                    statusCode = response.code,
                    error = if (response.isSuccessful) null else "HTTP ${response.code}"
                )
            }
        } catch (e: SocketTimeoutException) {
            PingResult(false, System.currentTimeMillis() - start, error = "Timed out", isTimeout = true)
        } catch (e: IOException) {
            PingResult(false, System.currentTimeMillis() - start, error = e.message ?: "Unreachable")
        }
    }

    suspend fun callChatbotBridge(
        chatbotUrl: String,
        payloadJson: JSONObject
    ): ChatCompletionResult = withContext(Dispatchers.IO) {
        val normalized = chatbotUrl.trim().let {
            if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it"
        }
        if (!isValidHttpUrl(normalized)) {
            return@withContext ChatCompletionResult(
                success = false,
                error = "Invalid chatbot link URL."
            )
        }
        val start = System.currentTimeMillis()
        try {
            val req = Request.Builder()
                .url(normalized)
                .header("Accept", "application/json, text/plain")
                .post(payloadJson.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { response ->
                val latency = System.currentTimeMillis() - start
                val raw = readBoundedBody(response)
                if (!response.isSuccessful) {
                    return@withContext ChatCompletionResult(
                        success = false,
                        latencyMs = latency,
                        statusCode = response.code,
                        error = extractErrorMessage(raw, response.code)
                    )
                }
                val parsed = runCatching {
                    val obj = JSONObject(raw)
                    val replyText = obj.optString("reply")
                        .ifBlank { obj.optString("content") }
                        .ifBlank { obj.optString("output") }
                        .ifBlank { obj.optString("message") }
                        .ifBlank {
                            obj.optJSONArray("choices")
                                ?.optJSONObject(0)
                                ?.optJSONObject("message")
                                ?.optString("content")
                                .orEmpty()
                        }
                    val usage = obj.optJSONObject("usage")
                    ChatCompletionResult(
                        success = true,
                        content = replyText.trim(),
                        promptTokens = usage?.optInt("prompt_tokens") ?: 0,
                        completionTokens = usage?.optInt("completion_tokens") ?: 0,
                        latencyMs = latency,
                        statusCode = response.code
                    )
                }.getOrElse {
                    ChatCompletionResult(
                        success = true,
                        content = raw.trim(),
                        latencyMs = latency,
                        statusCode = response.code
                    )
                }
                if (parsed.content.isBlank()) {
                    ChatCompletionResult(
                        success = false,
                        latencyMs = latency,
                        statusCode = response.code,
                        error = "Chatbot endpoint returned an empty response."
                    )
                } else {
                    parsed
                }
            }
        } catch (e: SocketTimeoutException) {
            ChatCompletionResult(
                success = false,
                latencyMs = System.currentTimeMillis() - start,
                error = "Chatbot request timed out"
            )
        } catch (e: IOException) {
            ChatCompletionResult(
                success = false,
                latencyMs = System.currentTimeMillis() - start,
                error = e.message ?: "Chatbot network error"
            )
        } catch (e: Exception) {
            ChatCompletionResult(
                success = false,
                latencyMs = System.currentTimeMillis() - start,
                error = e.message ?: "Chatbot bridge error"
            )
        }
    }

    suspend fun sendChatCompletion(
        agent: AgentEntity,
        turns: List<SimpleChatTurn>,
        maxTokens: Int = 0,
        tools: List<AgentToolDefinition> = emptyList()
    ): ChatCompletionResult = withContext(Dispatchers.IO) {
        // Transparent bounded backoff: only 429/503/network pre-response,
        // max 2 retries, never switches model/provider, error stays clear.
        var attempt = 0
        var result = executeCompletion(agent, turns, maxTokens, client, tools)
        while (!result.success && com.example.data.repository.ArchCore.shouldBackoff(
                result.statusCode, result.statusCode == null && (result.error?.contains("timed out", true) == true ||
                    result.error?.contains("network", true) == true), attempt)) {
            val waitMs = com.example.data.repository.ArchCore.backoffMs(attempt, null)
            Thread.sleep(waitMs)
            attempt++
            result = executeCompletion(agent, turns, maxTokens, client, tools)
        }
        if (attempt > 0 && !result.success) {
            result.copy(error = (result.error ?: "Provider error") + " (after $attempt visible backoff retries)")
        } else result
    }

    internal fun sanitizeTurns(turns: List<SimpleChatTurn>): List<SimpleChatTurn> {
        return turns.mapNotNull { turn ->
            val trimmedContent = turn.content.trim()
            val normalizedRole = when (turn.role.trim().lowercase()) {
                "system" -> "system"
                "assistant", "model" -> "assistant"
                "tool" -> "tool"
                else -> "user"
            }
            if (trimmedContent.isEmpty() && !(normalizedRole == "assistant" && turn.toolCalls.isNotEmpty())) {
                return@mapNotNull null
            }
            turn.copy(role = normalizedRole, content = trimmedContent)
        }
    }

    internal fun buildPayloadForFormat(
        format: ApiFormat,
        modelId: String,
        turns: List<SimpleChatTurn>,
        maxTokens: Int,
        tools: List<AgentToolDefinition> = emptyList(),
        effort: String = "",
        provider: String = ""
    ): JSONObject? {
        val cleaned = sanitizeTurns(turns)
        if (cleaned.none { it.role == "user" }) {
            return null
        }

        return when (format) {
            ApiFormat.RESPONSES -> {
                val inputArr = JSONArray()
                cleaned.forEach { turn ->
                    when {
                        turn.role == "assistant" && turn.toolCalls.isNotEmpty() -> {
                            if (turn.content.isNotBlank()) inputArr.put(JSONObject().put("role","assistant").put("content",turn.content))
                            turn.toolCalls.forEach { tc ->
                                inputArr.put(JSONObject().put("type","function_call").put("call_id",tc.id).put("name",tc.name).put("arguments",tc.argumentsJson))
                            }
                        }
                        turn.role == "tool" && !turn.toolCallId.isNullOrBlank() ->
                            inputArr.put(JSONObject().put("type","function_call_output").put("call_id",turn.toolCallId).put("output",turn.content))
                        else -> inputArr.put(JSONObject().put("role",turn.role).put("content",turn.content))
                    }
                }
                val ev = when (effort.trim().lowercase()) { "medium"->"medium"; "high"->"high"; "max"->"xhigh"; "none"->"none"; else->"low" }
                val floors = mapOf("low" to 2500, "medium" to 4000, "high" to 8000, "xhigh" to 16000, "none" to 2500)
                JSONObject()
                    .put("model", modelId.trim())
                    .put("input", inputArr)
                    .apply { if (ev != "none") put("reasoning", JSONObject().put("effort", ev)) }
                    .put("max_output_tokens", if (maxTokens > 0) maxOf(maxTokens, 256) else floors[ev])
                    .put("stream", false)
                    .apply {
                        if (tools.isNotEmpty()) {
                            val arr = JSONArray()
                            tools.forEach { t ->
                                val paramsObj = runCatching { JSONObject(t.parametersJson) }.getOrElse { JSONObject().put("type","object") }
                                arr.put(JSONObject().put("type","function").put("name",t.name).put("description",t.description).put("parameters",paramsObj))
                            }
                            put("tools", arr); put("tool_choice", "auto")
                        }
                    }
            }
            ApiFormat.OPENAI_COMPATIBLE -> {
                val messagesArr = JSONArray()
                cleaned.forEach { turn ->
                    val msgObj = JSONObject().put("role", turn.role)
                    if (turn.role == "assistant" && turn.toolCalls.isNotEmpty()) {
                        msgObj.put("content", turn.content.ifBlank { JSONObject.NULL })
                        val tcArr = JSONArray()
                        turn.toolCalls.forEach { tc ->
                            tcArr.put(
                                JSONObject()
                                    .put("id", tc.id)
                                    .put("type", "function")
                                    .put(
                                        "function",
                                        JSONObject()
                                            .put("name", tc.name)
                                            .put("arguments", tc.argumentsJson)
                                    )
                            )
                        }
                        msgObj.put("tool_calls", tcArr)
                    } else if (turn.role == "tool" && !turn.toolCallId.isNullOrBlank()) {
                        msgObj.put("tool_call_id", turn.toolCallId)
                        msgObj.put("content", turn.content)
                    } else {
                        msgObj.put("content", turn.content)
                    }
                    messagesArr.put(msgObj)
                }
                JSONObject()
                    .put("model", modelId.trim())
                    .put("messages", messagesArr)
                    .apply {
                        if (maxTokens > 0) put("max_tokens", maxTokens)
                        val pname = ProviderPresets.findByName(provider)?.name ?: provider
                        val ev = when (effort.trim().lowercase()) {
                            "medium" -> "medium"; "high" -> "high"
                            "max" -> if (pname in listOf("OpenAI", "OpenRouter")) "xhigh" else "high"
                            "none" -> null; else -> "low"
                        }
                        if (ev != null && pname in listOf("OpenAI", "xAI Grok", "OpenRouter", "Google Gemini", "Groq", "DeepSeek")) {
                            put("reasoning_effort", ev)
                        }
                        if (tools.isNotEmpty()) {
                            val toolsArr = JSONArray()
                            tools.forEach { t ->
                                val paramsObj = runCatching { JSONObject(t.parametersJson) }
                                    .getOrElse { JSONObject().put("type", "object") }
                                toolsArr.put(
                                    JSONObject()
                                        .put("type", "function")
                                        .put(
                                            "function",
                                            JSONObject()
                                                .put("name", t.name)
                                                .put("description", t.description)
                                                .put("parameters", paramsObj)
                                        )
                                )
                            }
                            put("tools", toolsArr); put("tool_choice", "auto")
                        }
                    }
            }

            ApiFormat.ANTHROPIC -> {
                val systemText = cleaned.filter { it.role == "system" }.joinToString("\n") { it.content }
                val messagesArr = JSONArray()
                cleaned.filter { it.role != "system" }.forEach { turn ->
                    when {
                        turn.role == "assistant" && turn.toolCalls.isNotEmpty() -> {
                            val contentArr = JSONArray()
                            if (turn.content.isNotBlank()) {
                                contentArr.put(JSONObject().put("type", "text").put("text", turn.content))
                            }
                            turn.toolCalls.forEach { tc ->
                                val inputObj = runCatching { JSONObject(tc.argumentsJson) }.getOrElse { JSONObject() }
                                contentArr.put(
                                    JSONObject()
                                        .put("type", "tool_use")
                                        .put("id", tc.id)
                                        .put("name", tc.name)
                                        .put("input", inputObj)
                                )
                            }
                            messagesArr.put(JSONObject().put("role", "assistant").put("content", contentArr))
                        }
                        turn.role == "tool" && !turn.toolCallId.isNullOrBlank() -> {
                            val contentArr = JSONArray().put(
                                JSONObject()
                                    .put("type", "tool_result")
                                    .put("tool_use_id", turn.toolCallId)
                                    .put("content", turn.content)
                            )
                            messagesArr.put(JSONObject().put("role", "user").put("content", contentArr))
                        }
                        else -> {
                            messagesArr.put(
                                JSONObject()
                                    .put("role", if (turn.role == "assistant") "assistant" else "user")
                                    .put("content", turn.content)
                            )
                        }
                    }
                }
                val aBudget = when (effort.trim().lowercase()) { "medium" -> 4096; "high" -> 8192; "max" -> 16384; "none" -> 0; else -> 1024 }
                val aMax = if (maxTokens > 0) maxTokens else aBudget + 2048
                JSONObject()
                    .put("model", modelId.trim())
                    .put("max_tokens", aMax)
                    .put("messages", messagesArr)
                    .apply {
                        if (aBudget > 0 && (maxTokens == 0 || maxTokens > aBudget)) put("thinking", JSONObject().put("type", "enabled").put("budget_tokens", aBudget))
                        if (systemText.isNotBlank()) put("system", systemText)
                        if (tools.isNotEmpty()) {
                            val toolsArr = JSONArray()
                            tools.forEach { t ->
                                val schemaObj = runCatching { JSONObject(t.parametersJson) }
                                    .getOrElse { JSONObject().put("type", "object") }
                                toolsArr.put(
                                    JSONObject()
                                        .put("name", t.name)
                                        .put("description", t.description)
                                        .put("input_schema", schemaObj)
                                )
                            }
                            put("tools", toolsArr); put("tool_choice", JSONObject().put("type", "auto"))
                        }
                    }
            }

            ApiFormat.GEMINI_NATIVE -> {
                val systemText = cleaned.filter { it.role == "system" }.joinToString("\n") { it.content }
                val contentsArr = JSONArray()
                cleaned.filter { it.role != "system" }.forEach { turn ->
                    when {
                        turn.role == "assistant" && turn.toolCalls.isNotEmpty() -> {
                            val partsArr = JSONArray()
                            if (turn.content.isNotBlank()) {
                                partsArr.put(JSONObject().put("text", turn.content))
                            }
                            turn.toolCalls.forEach { tc ->
                                val argsObj = runCatching { JSONObject(tc.argumentsJson) }.getOrElse { JSONObject() }
                                partsArr.put(
                                    JSONObject().put(
                                        "functionCall",
                                        JSONObject().put("name", tc.name).put("args", argsObj)
                                    )
                                )
                            }
                            contentsArr.put(JSONObject().put("role", "model").put("parts", partsArr))
                        }
                        turn.role == "tool" && !turn.toolName.isNullOrBlank() -> {
                            val partsArr = JSONArray().put(
                                JSONObject().put(
                                    "functionResponse",
                                    JSONObject()
                                        .put("name", turn.toolName)
                                        .put("response", JSONObject().put("result", turn.content))
                                )
                            )
                            contentsArr.put(JSONObject().put("role", "user").put("parts", partsArr))
                        }
                        else -> {
                            val role = if (turn.role == "assistant") "model" else "user"
                            contentsArr.put(
                                JSONObject()
                                    .put("role", role)
                                    .put("parts", JSONArray().put(JSONObject().put("text", turn.content)))
                            )
                        }
                    }
                }
                val gBudget = when (effort.trim().lowercase()) { "medium" -> 4096; "high" -> 8192; "max" -> 16384; "none" -> 0; else -> 1024 }
                JSONObject()
                    .put("contents", contentsArr)
                    .apply {
                        val gen = JSONObject()
                        if (maxTokens > 0) gen.put("maxOutputTokens", maxTokens)
                        else if (gBudget > 0) gen.put("maxOutputTokens", gBudget + 2048)
                        if (effort.trim().lowercase() != "none") {
                            gen.put("thinkingConfig", JSONObject().put("thinkingBudget", gBudget))
                        }
                        if (gen.length() > 0) put("generationConfig", gen)
                    }
                    .apply {
                        if (systemText.isNotBlank()) {
                            put(
                                "systemInstruction",
                                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText)))
                            )
                        }
                        if (tools.isNotEmpty()) {
                            val decls = JSONArray()
                            tools.forEach { t ->
                                val schemaObj = runCatching { JSONObject(t.parametersJson) }
                                    .getOrElse { JSONObject().put("type", "object") }
                                decls.put(
                                    JSONObject()
                                        .put("name", t.name)
                                        .put("description", t.description)
                                        .put("parameters", schemaObj)
                                )
                            }
                            put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls))); put("toolConfig", JSONObject().put("functionCallingConfig", JSONObject().put("mode", "AUTO")))
                        }
                    }
            }
        }
    }

    private fun executeCompletion(
        agent: AgentEntity,
        turns: List<SimpleChatTurn>,
        maxTokens: Int,
        httpClient: OkHttpClient,
        tools: List<AgentToolDefinition> = emptyList()
    ): ChatCompletionResult {
        val base = effectiveBase(agent)
        if (!isValidHttpUrl(base)) {
            return ChatCompletionResult(false, error = "Enter a valid http:// or https:// Base URL in Agent Settings.")
        }
        val targetModel = agent.selectedModel.trim()
        if (targetModel.isEmpty()) {
            return ChatCompletionResult(false, error = "Select or type a model ID in Agent Settings.")
        }
        missingKeyError(agent, base)?.let { return ChatCompletionResult(false, error = it) }
        val format = ProviderPresets.inferApiFormat(agent.provider, base)
        val payload = buildPayloadForFormat(
            format = format,
            modelId = targetModel,
            turns = turns,
            maxTokens = maxTokens,
            tools = tools,
            effort = agent.thinkingEffort,
            provider = agent.provider
        ) ?: return ChatCompletionResult(
            success = false,
            error = "Cannot send empty, system-only, or tool-only payload without a user message."
        )
        val start = System.currentTimeMillis()

        return try {
            val reqBuilder = when (format) {
                ApiFormat.RESPONSES -> Request.Builder()
                    .url("$base/responses")
                    .post(payload.toString().toRequestBody(jsonMediaType))
                ApiFormat.ANTHROPIC -> Request.Builder()
                    .url(if (base.endsWith("/v1")) "$base/messages" else "$base/v1/messages")
                    .post(payload.toString().toRequestBody(jsonMediaType))
                ApiFormat.GEMINI_NATIVE -> Request.Builder()
                    .url("$base/models/${targetModel.removePrefix("models/")}:generateContent?key=${cleanKey(agent.apiKey)}")
                    .post(payload.toString().toRequestBody(jsonMediaType))
                ApiFormat.OPENAI_COMPATIBLE -> Request.Builder()
                    .url("$base/chat/completions")
                    .post(payload.toString().toRequestBody(jsonMediaType))
            }
            applyAuthHeaders(reqBuilder, format, agent.apiKey)

            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                val latency = System.currentTimeMillis() - start
                val raw = readBoundedBody(response)
                if (!response.isSuccessful) {
                    if ((response.code == 400 || response.code == 422) &&
                        listOf("reasoning", "effort", "thinking", "budget", "max_tokens", "max_output_tokens").any { raw.contains(it, ignoreCase = true) }) {
                        // Step-down one level at a time if provider rejects the
                        // effort field/value: Max->High->Medium->Low->drop field.
                        val nextEffort = when (agent.thinkingEffort.trim().lowercase()) {
                            "max" -> "High"; "high" -> "Medium"; "medium" -> "Low"; "low" -> "none"; else -> null
                        }
                        if (nextEffort != null) {
                            return executeCompletion(agent.copy(thinkingEffort = nextEffort), turns, maxTokens, httpClient, tools)
                        }
                    }
                    return ChatCompletionResult(
                        success = false,
                        latencyMs = latency,
                        statusCode = response.code,
                        error = extractErrorMessage(raw, response.code)
                    )
                }
                val parsed = parseCompletionResponse(raw, format, latency, response.code)
                if (parsed.success && parsed.content.isBlank() && parsed.toolCalls.isEmpty()) {
                    parsed.copy(success = false, error = "HTTP ${response.code}: ${agent.provider} returned an empty reply for model $targetModel. Try again or pick another model.")
                } else parsed
            }
        } catch (e: SocketTimeoutException) {
            ChatCompletionResult(
                success = false,
                latencyMs = System.currentTimeMillis() - start,
                error = "Timed out after 90s waiting for ${agent.provider} ($targetModel). No reply received — check connection/model and try again."
            )
        } catch (e: IOException) {
            ChatCompletionResult(
                success = false,
                latencyMs = System.currentTimeMillis() - start,
                error = e.message ?: "Network error"
            )
        } catch (e: Exception) {
            ChatCompletionResult(
                success = false,
                latencyMs = System.currentTimeMillis() - start,
                error = e.message ?: "Unexpected response error"
            )
        }
    }

    private fun applyAuthHeaders(builder: Request.Builder, format: ApiFormat, apiKey: String) {
        val key = cleanKey(apiKey)
        when (format) {
            ApiFormat.ANTHROPIC -> {
                if (key.isNotEmpty()) builder.header("x-api-key", key)
                builder.header("anthropic-version", "2023-06-01")
            }
            ApiFormat.GEMINI_NATIVE -> Unit // key sent as query param
            ApiFormat.RESPONSES, ApiFormat.OPENAI_COMPATIBLE -> {
                if (key.isNotEmpty()) builder.header("Authorization", "Bearer $key")
            }
        }
        builder.header("Accept", "application/json")
    }

    private fun parseModelIds(raw: String, format: ApiFormat): List<String> {
        val root = JSONObject(raw)
        val results = mutableListOf<String>()
        when (format) {
            ApiFormat.GEMINI_NATIVE -> {
                val models = root.optJSONArray("models") ?: return emptyList()
                for (i in 0 until models.length()) {
                    val obj = models.optJSONObject(i) ?: continue
                    val name = obj.optString("name").removePrefix("models/")
                    if (name.isNotBlank()) results.add(name)
                }
            }
            else -> {
                val data = root.optJSONArray("data") ?: root.optJSONArray("models") ?: return emptyList()
                for (i in 0 until data.length()) {
                    val obj = data.optJSONObject(i) ?: continue
                    val id = obj.optString("id").ifBlank { obj.optString("name") }
                    if (id.isNotBlank()) results.add(id)
                }
            }
        }
        return results
    }

    private fun parseCompletionResponse(
        raw: String,
        format: ApiFormat,
        latency: Long,
        statusCode: Int
    ): ChatCompletionResult {
        val root = JSONObject(raw)
        return when (format) {
            ApiFormat.RESPONSES -> {
                val items = root.optJSONArray("output")
                val parsedToolCalls = mutableListOf<ToolCallRequest>()
                var text = root.optString("output_text")
                if (text.isBlank() && items != null) {
                    text = buildString {
                        for (i in 0 until items.length()) {
                            val item = items.optJSONObject(i) ?: continue
                            if (item.optString("type") == "function_call") {
                                parsedToolCalls.add(ToolCallRequest(
                                    id = item.optString("call_id").ifBlank { item.optString("id") }.ifBlank { UUID.randomUUID().toString() },
                                    name = item.optString("name"),
                                    argumentsJson = item.optString("arguments").ifBlank { "{}" }
                                ))
                            }
                            val contentArr = item.optJSONArray("content")
                            if (contentArr != null) for (j in 0 until contentArr.length()) {
                                append(contentArr.optJSONObject(j)?.optString("text").orEmpty())
                            }
                        }
                    }
                } else if (items != null) {
                    for (i in 0 until items.length()) {
                        val item = items.optJSONObject(i) ?: continue
                        if (item.optString("type") == "function_call") {
                            parsedToolCalls.add(ToolCallRequest(
                                id = item.optString("call_id").ifBlank { item.optString("id") }.ifBlank { UUID.randomUUID().toString() },
                                name = item.optString("name"),
                                argumentsJson = item.optString("arguments").ifBlank { "{}" }
                            ))
                        }
                    }
                }
                val usage = root.optJSONObject("usage")
                ChatCompletionResult(true, text.trim(), usage?.optInt("input_tokens") ?: 0,
                    usage?.optInt("output_tokens") ?: 0, latency, statusCode, null, parsedToolCalls)
            }
            ApiFormat.ANTHROPIC -> {
                val arr = root.optJSONArray("content")
                val parsedToolCalls = mutableListOf<ToolCallRequest>()
                val text = buildString {
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i) ?: continue
                            when (item.optString("type")) {
                                "text" -> append(item.optString("text"))
                                "tool_use" -> {
                                    val name = item.optString("name").trim()
                                    if (name.isNotEmpty()) {
                                        parsedToolCalls.add(
                                            ToolCallRequest(
                                                id = item.optString("id").ifBlank { UUID.randomUUID().toString() },
                                                name = name,
                                                argumentsJson = item.optJSONObject("input")?.toString() ?: "{}"
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                val usage = root.optJSONObject("usage")
                ChatCompletionResult(
                    success = true,
                    content = text.trim(),
                    promptTokens = usage?.optInt("input_tokens") ?: 0,
                    completionTokens = usage?.optInt("output_tokens") ?: 0,
                    latencyMs = latency,
                    statusCode = statusCode,
                    toolCalls = parsedToolCalls
                )
            }
            ApiFormat.GEMINI_NATIVE -> {
                val candidates = root.optJSONArray("candidates")
                val first = candidates?.optJSONObject(0)
                val parts = first?.optJSONObject("content")?.optJSONArray("parts")
                val parsedToolCalls = mutableListOf<ToolCallRequest>()
                val text = buildString {
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val part = parts.optJSONObject(i) ?: continue
                            if (part.has("text")) append(part.optString("text"))
                            val fc = part.optJSONObject("functionCall")
                            if (fc != null) {
                                val name = fc.optString("name").trim()
                                if (name.isNotEmpty()) {
                                    parsedToolCalls.add(
                                        ToolCallRequest(
                                            id = "call_${i}_${UUID.randomUUID().toString().take(6)}",
                                            name = name,
                                            argumentsJson = fc.optJSONObject("args")?.toString() ?: "{}"
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
                val usage = root.optJSONObject("usageMetadata")
                ChatCompletionResult(
                    success = true,
                    content = text.trim(),
                    promptTokens = usage?.optInt("promptTokenCount") ?: 0,
                    completionTokens = usage?.optInt("candidatesTokenCount") ?: 0,
                    latencyMs = latency,
                    statusCode = statusCode,
                    toolCalls = parsedToolCalls
                )
            }
            ApiFormat.OPENAI_COMPATIBLE -> {
                val choices = root.optJSONArray("choices")
                val msg = choices?.optJSONObject(0)?.optJSONObject("message")
                val rawContent = msg?.opt("content")
                val text = when (rawContent) {
                    null, JSONObject.NULL -> ""
                    is JSONArray -> buildString {
                        for (i in 0 until rawContent.length()) {
                            val part = rawContent.optJSONObject(i)
                            append(part?.optString("text")?.ifBlank { part.optString("content") }.orEmpty())
                        }
                    }
                    else -> rawContent.toString()
                }
                val parsedToolCalls = mutableListOf<ToolCallRequest>()
                val tcArr = msg?.optJSONArray("tool_calls")
                if (tcArr != null) {
                    for (i in 0 until tcArr.length()) {
                        val tc = tcArr.optJSONObject(i) ?: continue
                        val fn = tc.optJSONObject("function") ?: continue
                        val name = fn.optString("name").trim()
                        if (name.isNotEmpty()) {
                            parsedToolCalls.add(
                                ToolCallRequest(
                                    id = tc.optString("id").ifBlank { UUID.randomUUID().toString() },
                                    name = name,
                                    argumentsJson = fn.optString("arguments").ifBlank { "{}" }
                                )
                            )
                        }
                    }
                }
                val usage = root.optJSONObject("usage")
                ChatCompletionResult(
                    success = true,
                    content = text.trim(),
                    promptTokens = usage?.optInt("prompt_tokens") ?: 0,
                    completionTokens = usage?.optInt("completion_tokens") ?: 0,
                    latencyMs = latency,
                    statusCode = statusCode,
                    toolCalls = parsedToolCalls
                )
            }
        }
    }

    suspend fun testMcpServer(server: McpServerEntity): McpTestResult = withContext(Dispatchers.IO) {
        val targetUrl = if (server.transport == "STDIO_BRIDGE" && server.bridgeUrl.isNotBlank()) {
            server.bridgeUrl.trim()
        } else {
            server.serverUrl.trim().ifBlank { server.bridgeUrl.trim() }
        }
        if (!isValidHttpUrl(targetUrl)) {
            return@withContext McpTestResult(false, error = "Enter a valid http:// or https:// Server URL or Bridge URL.")
        }

        val start = System.currentTimeMillis()
        try {
            val headers = parseHeaders(server.headersJson)
            val initPayload = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", "initialize")
                .put(
                    "params",
                    JSONObject()
                        .put("protocolVersion", server.protocolVersion.ifBlank { "2024-11-05" })
                        .put("capabilities", JSONObject())
                        .put(
                            "clientInfo",
                            JSONObject()
                                .put("name", "multi-agent-android")
                                .put("version", "1.0.0")
                        )
                )

            val initReq = Request.Builder()
                .url(targetUrl)
                .apply {
                    header("Content-Type", "application/json")
                    header("Accept", "application/json, text/event-stream")
                    if (server.bearerToken.isNotBlank() && headers.keys.none { it.equals("Authorization", true) }) {
                        header("Authorization", "Bearer ${server.bearerToken.trim()}")
                    }
                    headers.forEach { (k, v) -> header(k, v) }
                }
                .post(initPayload.toString().toRequestBody(jsonMediaType))
                .build()

            val sessionId = pingClient.newCall(initReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val body = readBoundedBody(resp)
                    return@withContext McpTestResult(
                        success = false,
                        error = extractErrorMessage(body, resp.code),
                        latencyMs = System.currentTimeMillis() - start
                    )
                }
                resp.header("mcp-session-id")
            }

            // Try tools/list
            val toolsPayload = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 2)
                .put("method", "tools/list")
                .put("params", JSONObject())

            val toolsReq = Request.Builder()
                .url(targetUrl)
                .apply {
                    header("Content-Type", "application/json")
                    header("Accept", "application/json, text/event-stream")
                    if (!sessionId.isNullOrBlank()) header("mcp-session-id", sessionId)
                    if (server.bearerToken.isNotBlank() && headers.keys.none { it.equals("Authorization", true) }) {
                        header("Authorization", "Bearer ${server.bearerToken.trim()}")
                    }
                    headers.forEach { (k, v) -> header(k, v) }
                }
                .post(toolsPayload.toString().toRequestBody(jsonMediaType))
                .build()

            pingClient.newCall(toolsReq).execute().use { resp ->
                val latency = System.currentTimeMillis() - start
                val raw = readBoundedBody(resp)
                if (!resp.isSuccessful) {
                    return@withContext McpTestResult(
                        success = true,
                        toolsCount = 0,
                        toolsPreview = "Initialized (tools/list returned HTTP ${resp.code})",
                        latencyMs = latency
                    )
                }
                val jsonText = extractSseOrJsonBody(raw)
                val toolNames = mutableListOf<String>()
                runCatching {
                    val toolsArr = JSONObject(jsonText).optJSONObject("result")?.optJSONArray("tools")
                    if (toolsArr != null) {
                        for (i in 0 until toolsArr.length()) {
                            val name = toolsArr.optJSONObject(i)?.optString("name").orEmpty()
                            if (name.isNotBlank()) toolNames.add(name)
                        }
                    }
                }
                McpTestResult(
                    success = true,
                    toolsCount = toolNames.size,
                    toolsPreview = toolNames.take(6).joinToString(", "),
                    latencyMs = latency
                )
            }
        } catch (e: SocketTimeoutException) {
            McpTestResult(false, error = "Timed out contacting MCP server", latencyMs = System.currentTimeMillis() - start)
        } catch (e: IOException) {
            McpTestResult(false, error = e.message ?: "Connection failed", latencyMs = System.currentTimeMillis() - start)
        } catch (e: Exception) {
            McpTestResult(false, error = e.message ?: "MCP error", latencyMs = System.currentTimeMillis() - start)
        }
    }

    suspend fun callMcpTool(server: McpServerEntity, toolName: String, arguments: JSONObject): String = withContext(Dispatchers.IO) {
        val targetUrl = if (server.transport == "STDIO_BRIDGE" && server.bridgeUrl.isNotBlank()) server.bridgeUrl.trim() else server.serverUrl.trim().ifBlank { server.bridgeUrl.trim() }
        if (!isValidHttpUrl(targetUrl)) return@withContext JSONObject().put("success", false).put("error", "Invalid MCP server URL").toString()
        try {
            val headers = parseHeaders(server.headersJson)
            fun req(payload: JSONObject, sessionId: String?): Request = Request.Builder().url(targetUrl).apply {
                header("Content-Type", "application/json"); header("Accept", "application/json, text/event-stream")
                if (!sessionId.isNullOrBlank()) header("mcp-session-id", sessionId)
                if (server.bearerToken.isNotBlank() && headers.keys.none { it.equals("Authorization", true) }) header("Authorization", "Bearer ${server.bearerToken.trim()}")
                headers.forEach { (k, v) -> header(k, v) }
            }.post(payload.toString().toRequestBody(jsonMediaType)).build()
            val init = JSONObject().put("jsonrpc","2.0").put("id",1).put("method","initialize")
                .put("params", JSONObject().put("protocolVersion", server.protocolVersion.ifBlank{"2024-11-05"}).put("capabilities", JSONObject()).put("clientInfo", JSONObject().put("name","multi-agent-android").put("version","1.0.0")))
            val sessionId = pingClient.newCall(req(init, null)).execute().use { it.header("mcp-session-id") }
            val call = JSONObject().put("jsonrpc","2.0").put("id",2).put("method","tools/call")
                .put("params", JSONObject().put("name", toolName).put("arguments", arguments))
            pingClient.newCall(req(call, sessionId)).execute().use { resp ->
                val raw = readBoundedBody(resp)
                if (!resp.isSuccessful) JSONObject().put("success", false).put("error", extractErrorMessage(raw, resp.code)).toString()
                else extractSseOrJsonBody(raw).ifBlank { JSONObject().put("success", true).toString() }
            }
        } catch (e: Exception) { JSONObject().put("success", false).put("error", e.message ?: "MCP call failed").toString() }
    }

    fun parseMcpServersJson(rawJson: String): ParsedMcpImportResult {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return ParsedMcpImportResult(emptyList(), "Paste an mcpServers JSON object first.")
        return try {
            val root = JSONObject(trimmed)
            val mapObj = root.optJSONObject("mcpServers") ?: root
            val keys = mapObj.keys()
            val list = mutableListOf<McpServerEntity>()
            while (keys.hasNext()) {
                val name = keys.next()
                val cfg = mapObj.optJSONObject(name) ?: continue
                val url = cfg.optString("url").ifBlank { cfg.optString("serverUrl") }
                val command = buildString {
                    val cmd = cfg.optString("command")
                    if (cmd.isNotBlank()) {
                        append(cmd)
                        val args = cfg.optJSONArray("args")
                        if (args != null) {
                            for (i in 0 until args.length()) {
                                append(" ").append(args.optString(i))
                            }
                        }
                    }
                }.trim()
                val bridgeUrl = cfg.optString("bridgeUrl")
                val headersObj = cfg.optJSONObject("headers")
                val headersStr = headersObj?.toString().orEmpty()
                val bearer = cfg.optString("bearerToken").ifBlank {
                    val auth = headersObj?.optString("Authorization").orEmpty()
                    if (auth.startsWith("Bearer ", ignoreCase = true)) auth.substring(7).trim() else ""
                }
                val transport = when {
                    command.isNotBlank() && url.isBlank() -> "STDIO_BRIDGE"
                    cfg.optString("transport").equals("sse", ignoreCase = true) ||
                        url.lowercase().endsWith("/sse") -> "SSE"
                    else -> "STREAMABLE_HTTP"
                }
                list.add(
                    McpServerEntity(
                        id = UUID.randomUUID().toString(),
                        name = name,
                        transport = transport,
                        serverUrl = url,
                        stdioCommand = command,
                        bridgeUrl = bridgeUrl,
                        protocolVersion = cfg.optString("protocolVersion").ifBlank { "2024-11-05" },
                        bearerToken = bearer,
                        headersJson = headersStr
                    )
                )
            }
            if (list.isEmpty()) {
                ParsedMcpImportResult(emptyList(), "No server entries found inside mcpServers JSON.")
            } else {
                ParsedMcpImportResult(list)
            }
        } catch (e: Exception) {
            ParsedMcpImportResult(emptyList(), "Invalid JSON: ${e.message}")
        }
    }

    private fun parseHeaders(raw: String): Map<String, String> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyMap()
        if (text.startsWith("{")) {
            val out = mutableMapOf<String, String>()
            runCatching {
                val obj = JSONObject(text)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k)
                    if (k.isNotBlank() && v.isNotBlank()) out[k.trim()] = v.trim()
                }
            }
            return out
        }
        return text.lines()
            .mapNotNull { line ->
                val idx = line.indexOf(':')
                if (idx <= 0) null
                else {
                    val k = line.substring(0, idx).trim()
                    val v = line.substring(idx + 1).trim()
                    if (k.isEmpty() || v.isEmpty()) null else k to v
                }
            }
            .toMap()
    }

    private fun extractSseOrJsonBody(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) return trimmed
        val dataLine = trimmed.lines().firstOrNull { it.startsWith("data:") }
        return dataLine?.removePrefix("data:")?.trim() ?: trimmed
    }

    private fun extractErrorMessage(raw: String, code: Int): String {
        val parsed = runCatching {
            val root = JSONObject(raw)
            root.optJSONObject("error")?.optString("message")
                ?.ifBlank { root.optString("message") }
                ?.ifBlank { null }
        }.getOrNull()
        return when {
            !parsed.isNullOrBlank() -> "HTTP $code: ${parsed.take(180)}"
            code == 401 -> "HTTP 401: Unauthorized — check API key"
            code == 404 -> "HTTP 404: Model or endpoint not found"
            code == 429 -> "HTTP 429: Rate limit exceeded"
            code == 503 -> "HTTP 503: Provider temporarily unavailable"
            else -> "HTTP $code"
        }
    }

    private fun buildModelEntry(agentId: String, modelId: String): ModelEntryEntity {
        val (cat, desc, vision) = ProviderPresets.categorizeModel(modelId)
        return ModelEntryEntity(
            agentId = agentId,
            modelId = modelId,
            category = cat,
            description = desc,
            supportsVision = vision
        )
    }
}
