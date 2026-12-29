package com.example.data.network

import com.example.data.local.AgentEntity
import com.example.data.local.McpServerEntity
import com.example.data.local.ModelEntryEntity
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

data class PingResult(
    val success: Boolean,
    val latencyMs: Long,
    val statusCode: Int? = null,
    val error: String? = null,
    val isTimeout: Boolean = false
)

data class ChatCompletionResult(
    val success: Boolean,
    val content: String = "",
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val latencyMs: Long = 0,
    val statusCode: Int? = null,
    val error: String? = null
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
    val role: String, // "user", "assistant", "system"
    val content: String
)

class EndpointClient {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val maxResponseBytes = 2L * 1024L * 1024L

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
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
        // Users often paste the full endpoint; strip it back to the base.
        for (suffix in listOf("/chat/completions", "/messages", "/models")) {
            if (base.endsWith(suffix, ignoreCase = true)) {
                base = base.dropLast(suffix.length).trimEnd('/')
                break
            }
        }
        return base
    }

    private fun isLocalBase(base: String): Boolean {
        val host = base.toHttpUrlOrNull()?.host?.lowercase() ?: return false
        return host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" ||
            host.startsWith("192.168.") || host.startsWith("10.")
    }

    private fun missingKeyError(agent: AgentEntity, base: String): String? =
        if (agent.apiKey.isBlank() && !isLocalBase(base)) {
            "API key missing for ${agent.provider}. Enter your API key in Agent Settings."
        } else null

    private fun readBoundedBody(response: okhttp3.Response): String {
        val body = response.body ?: return ""
        return body.source().use { source ->
            source.request(maxResponseBytes)
            val bytes = source.buffer.readByteArray(minOf(source.buffer.size, maxResponseBytes))
            bytes.toString(Charsets.UTF_8)
        }
    }

    suspend fun fetchModels(agent: AgentEntity): FetchModelsResult = withContext(Dispatchers.IO) {
        val base = normalizeBaseUrl(agent.baseUrl)
        if (!isValidHttpUrl(base)) {
            return@withContext FetchModelsResult(emptyList(), error = "Enter a valid http:// or https:// Base URL.")
        }

        missingKeyError(agent, base)?.let {
            return@withContext FetchModelsResult(emptyList(), error = it)
        }
        val format = ProviderPresets.inferApiFormat(agent.provider, base)
        val url = when (format) {
            ApiFormat.GEMINI_NATIVE -> "$base/models?key=${agent.apiKey.trim()}"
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

    suspend fun pingModel(agent: AgentEntity, modelId: String): PingResult = withContext(Dispatchers.IO) {
        val base = normalizeBaseUrl(agent.baseUrl)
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

    suspend fun sendChatCompletion(
        agent: AgentEntity,
        turns: List<SimpleChatTurn>,
        maxTokens: Int = 8192
    ): ChatCompletionResult = withContext(Dispatchers.IO) {
        executeCompletion(agent = agent, turns = turns, maxTokens = maxTokens, httpClient = client)
    }

    private fun executeCompletion(
        agent: AgentEntity,
        turns: List<SimpleChatTurn>,
        maxTokens: Int,
        httpClient: OkHttpClient,
        allowEffortStepDown: Boolean = true
    ): ChatCompletionResult {
        val base = normalizeBaseUrl(agent.baseUrl)
        if (!isValidHttpUrl(base)) {
            return ChatCompletionResult(false, error = "Enter a valid http:// or https:// Base URL in Agent Settings.")
        }
        if (agent.selectedModel.isBlank()) {
            return ChatCompletionResult(false, error = "Select or type a model ID in Agent Settings.")
        }
        missingKeyError(agent, base)?.let {
            return ChatCompletionResult(false, error = it)
        }
        val format = ProviderPresets.inferApiFormat(agent.provider, base)
        val start = System.currentTimeMillis()

        return try {
            val reqBuilder = when (format) {
                ApiFormat.ANTHROPIC -> buildAnthropicRequest(base, agent, turns, maxTokens)
                ApiFormat.GEMINI_NATIVE -> buildGeminiNativeRequest(base, agent, turns, maxTokens)
                ApiFormat.OPENAI_COMPATIBLE -> buildOpenAiRequest(base, agent, turns, maxTokens)
            }
            applyAuthHeaders(reqBuilder, format, agent.apiKey)

            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                val latency = System.currentTimeMillis() - start
                val raw = readBoundedBody(response)
                if (!response.isSuccessful) {
                    // Step down once if provider rejects effort/thinking field (clear, not silent fallback for other errors).
                    if (allowEffortStepDown && response.code == 400 &&
                        agent.thinkingEffort.isNotBlank() &&
                        listOf("reasoning", "effort", "thinking", "budget").any { raw.contains(it, ignoreCase = true) }
                    ) {
                        return executeCompletion(
                            agent.copy(thinkingEffort = ""), turns, maxTokens, httpClient,
                            allowEffortStepDown = false
                        )
                    }
                    return ChatCompletionResult(
                        success = false,
                        latencyMs = latency,
                        statusCode = response.code,
                        error = extractErrorMessage(raw, response.code)
                    )
                }
                parseCompletionResponse(raw, format, latency, response.code)
            }
        } catch (e: SocketTimeoutException) {
            ChatCompletionResult(
                success = false,
                latencyMs = System.currentTimeMillis() - start,
                error = "Request timed out"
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
        val key = apiKey.trim()
        when (format) {
            ApiFormat.ANTHROPIC -> {
                if (key.isNotEmpty()) builder.header("x-api-key", key)
                builder.header("anthropic-version", "2023-06-01")
            }
            ApiFormat.GEMINI_NATIVE -> Unit // key sent as query param
            ApiFormat.OPENAI_COMPATIBLE -> {
                if (key.isNotEmpty()) builder.header("Authorization", "Bearer $key")
            }
        }
        builder.header("Accept", "application/json")
    }

    private fun buildOpenAiRequest(
        base: String,
        agent: AgentEntity,
        turns: List<SimpleChatTurn>,
        maxTokens: Int
    ): Request.Builder {
        val messagesArr = JSONArray()
        turns.forEach { turn ->
            messagesArr.put(
                JSONObject()
                    .put("role", turn.role)
                    .put("content", turn.content)
            )
        }
        val payload = JSONObject()
            .put("model", agent.selectedModel.trim())
            .put("messages", messagesArr)
            .put("max_tokens", maxTokens)
        // Real thinking-effort payload (was never sent before).
        val effort = agent.thinkingEffort.trim().lowercase()
        val effortValue = when (effort) {
            "low" -> "low"; "medium" -> "medium"; "high", "max" -> "high"; else -> null
        }
        if (effortValue != null) {
            if (agent.provider.equals("Meta", ignoreCase = true)) {
                payload.put("reasoning", JSONObject().put("effort", effortValue))
            } else {
                payload.put("reasoning_effort", effortValue)
            }
        }
        return Request.Builder()
            .url("$base/chat/completions")
            .post(payload.toString().toRequestBody(jsonMediaType))
    }

    private fun buildAnthropicRequest(
        base: String,
        agent: AgentEntity,
        turns: List<SimpleChatTurn>,
        maxTokens: Int
    ): Request.Builder {
        val systemText = turns.filter { it.role == "system" }.joinToString("\n") { it.content }
        val messagesArr = JSONArray()
        turns.filter { it.role != "system" }.forEach { turn ->
            messagesArr.put(
                JSONObject()
                    .put("role", if (turn.role == "assistant") "assistant" else "user")
                    .put("content", turn.content)
            )
        }
        val payload = JSONObject()
            .put("model", agent.selectedModel.trim())
            .put("max_tokens", maxTokens)
            .put("messages", messagesArr)
        if (systemText.isNotBlank()) payload.put("system", systemText)
        val budget = when (agent.thinkingEffort.trim().lowercase()) {
            "low" -> 1024; "medium" -> 4096; "high" -> 8192; "max" -> 16384; else -> null
        }
        if (budget != null && maxTokens > budget) {
            payload.put("thinking", JSONObject().put("type", "enabled").put("budget_tokens", budget))
        }
        val anthropicBase = if (base.endsWith("/v1")) base else "$base/v1"
        return Request.Builder()
            .url("$anthropicBase/messages")
            .post(payload.toString().toRequestBody(jsonMediaType))
    }

    private fun buildGeminiNativeRequest(
        base: String,
        agent: AgentEntity,
        turns: List<SimpleChatTurn>,
        maxTokens: Int
    ): Request.Builder {
        val systemText = turns.filter { it.role == "system" }.joinToString("\n") { it.content }
        val contentsArr = JSONArray()
        turns.filter { it.role != "system" }.forEach { turn ->
            val role = if (turn.role == "assistant") "model" else "user"
            contentsArr.put(
                JSONObject()
                    .put("role", role)
                    .put("parts", JSONArray().put(JSONObject().put("text", turn.content)))
            )
        }
        val payload = JSONObject()
            .put("contents", contentsArr)
            .put("generationConfig", JSONObject().put("maxOutputTokens", maxTokens))
        if (systemText.isNotBlank()) {
            payload.put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText)))
            )
        }
        val modelId = agent.selectedModel.trim().removePrefix("models/")
        val endpoint = "$base/models/$modelId:generateContent?key=${agent.apiKey.trim()}"
        return Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(jsonMediaType))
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
            ApiFormat.ANTHROPIC -> {
                val arr = root.optJSONArray("content")
                val text = buildString {
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i) ?: continue
                            if (item.optString("type") == "text") append(item.optString("text"))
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
                    statusCode = statusCode
                )
            }
            ApiFormat.GEMINI_NATIVE -> {
                val candidates = root.optJSONArray("candidates")
                val first = candidates?.optJSONObject(0)
                val parts = first?.optJSONObject("content")?.optJSONArray("parts")
                val text = buildString {
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            append(parts.optJSONObject(i)?.optString("text").orEmpty())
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
                    statusCode = statusCode
                )
            }
            ApiFormat.OPENAI_COMPATIBLE -> {
                val choices = root.optJSONArray("choices")
                val msg = choices?.optJSONObject(0)?.optJSONObject("message")
                var text = msg?.optString("content").orEmpty()
                if (text.isBlank()) {
                    // Some providers return content as an array of parts.
                    val parts = msg?.optJSONArray("content")
                    if (parts != null) {
                        text = buildString {
                            for (i in 0 until parts.length()) {
                                append(parts.optJSONObject(i)?.optString("text").orEmpty())
                            }
                        }
                    }
                }
                if (text.isBlank()) text = msg?.optString("reasoning_content").orEmpty()
                val usage = root.optJSONObject("usage")
                ChatCompletionResult(
                    success = true,
                    content = text.trim(),
                    promptTokens = usage?.optInt("prompt_tokens") ?: 0,
                    completionTokens = usage?.optInt("completion_tokens") ?: 0,
                    latencyMs = latency,
                    statusCode = statusCode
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
            val errObj = root.optJSONObject("error")
            errObj?.optString("message")?.ifBlank { null }
                ?: root.optString("error").ifBlank { null }
                ?: root.optString("message").ifBlank { null }
                ?: root.optString("detail").ifBlank { null }
        }.getOrNull()
        return when {
            !parsed.isNullOrBlank() -> "HTTP $code: ${parsed.take(180)}"
            code == 400 -> "HTTP 400: Bad request — check model ID, Base URL and effort in Agent Settings"
            code == 401 || code == 403 -> "HTTP $code: Unauthorized — check API key in Agent Settings"
            code == 402 -> "HTTP 402: Insufficient credit/balance on this API key"
            code == 404 -> "HTTP 404: Model or endpoint not found — check model ID and Base URL"
            code == 429 -> "HTTP 429: Rate limit exceeded — wait and retry"
            code == 503 -> "HTTP 503: Provider temporarily unavailable"
            else -> "HTTP $code: ${raw.take(160).ifBlank { "empty response" }}"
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
