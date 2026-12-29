package com.example.data.network

data class ProviderPreset(
    val name: String,
    val defaultBaseUrl: String,
    val apiFormat: ApiFormat,
    val isKnownProvider: Boolean = true
)

enum class ApiFormat {
    OPENAI_COMPATIBLE,
    ANTHROPIC,
    GEMINI_NATIVE
}

data class McpPreset(
    val label: String,
    val name: String,
    val transport: String,
    val serverUrl: String,
    val stdioCommand: String = "",
    val protocolVersion: String = "2024-11-05",
    val headersTemplate: String = ""
)

object ProviderPresets {
    val knownProviders: List<ProviderPreset> = listOf(
        ProviderPreset("OpenAI", "https://api.openai.com/v1", ApiFormat.OPENAI_COMPATIBLE),
        ProviderPreset("Anthropic", "https://api.anthropic.com/v1", ApiFormat.ANTHROPIC),
        ProviderPreset(
            "Google Gemini",
            "https://generativelanguage.googleapis.com/v1beta/openai",
            ApiFormat.OPENAI_COMPATIBLE
        ),
        ProviderPreset("Meta", "https://api.meta.ai/v1", ApiFormat.OPENAI_COMPATIBLE),
        ProviderPreset("OpenRouter", "https://openrouter.ai/api/v1", ApiFormat.OPENAI_COMPATIBLE),
        ProviderPreset("Groq", "https://api.groq.com/openai/v1", ApiFormat.OPENAI_COMPATIBLE),
        ProviderPreset("Mistral", "https://api.mistral.ai/v1", ApiFormat.OPENAI_COMPATIBLE),
        ProviderPreset("DeepSeek", "https://api.deepseek.com/v1", ApiFormat.OPENAI_COMPATIBLE),
        ProviderPreset("Custom OpenAI-compatible", "", ApiFormat.OPENAI_COMPATIBLE, isKnownProvider = false)
    )

    val mcpPresets: List<McpPreset> = listOf(
        McpPreset(
            label = "Code · GitHub",
            name = "GitHub",
            transport = "STREAMABLE_HTTP",
            serverUrl = "https://api.githubcopilot.com/mcp/",
            headersTemplate = "Authorization: Bearer <TOKEN>"
        ),
        McpPreset(
            label = "Browser · Browser / Playwright remote",
            name = "Playwright Remote",
            transport = "SSE",
            serverUrl = "https://your-host.example/playwright/sse"
        ),
        McpPreset(
            label = "Database · Database remote",
            name = "Database Remote",
            transport = "STREAMABLE_HTTP",
            serverUrl = "https://your-host.example/db/mcp"
        ),
        McpPreset(
            label = "Files · Filesystem remote",
            name = "Filesystem Remote",
            transport = "STREAMABLE_HTTP",
            serverUrl = "https://your-host.example/files/mcp"
        ),
        McpPreset(
            label = "Search · Web search",
            name = "Web Search",
            transport = "STREAMABLE_HTTP",
            serverUrl = "https://your-host.example/search/mcp"
        ),
        McpPreset(
            label = "Custom · Custom HTTP/SSE",
            name = "Custom MCP",
            transport = "STREAMABLE_HTTP",
            serverUrl = "https://your-host.example/mcp"
        )
    )

    fun findByName(name: String): ProviderPreset? =
        knownProviders.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    fun isKnownProviderName(name: String): Boolean {
        val preset = findByName(name)
        return preset != null && preset.isKnownProvider
    }

    fun inferApiFormat(provider: String, baseUrl: String): ApiFormat {
        val preset = findByName(provider)
        if (preset != null && preset.isKnownProvider) return preset.apiFormat
        val lowerUrl = baseUrl.lowercase()
        return when {
            lowerUrl.contains("anthropic.com") -> ApiFormat.ANTHROPIC
            lowerUrl.contains("generativelanguage.googleapis.com") && !lowerUrl.contains("/openai") ->
                ApiFormat.GEMINI_NATIVE
            else -> ApiFormat.OPENAI_COMPATIBLE
        }
    }

    fun categorizeModel(modelId: String): Triple<String, String, Boolean> {
        val lower = modelId.lowercase()
        val hasVision = lower.contains("vision") || lower.contains("gpt-4o") ||
            lower.contains("gpt-5") || lower.contains("gpt-6") ||
            lower.contains("gemini") || lower.contains("claude-3") ||
            lower.contains("claude-4") || lower.contains("terra") ||
            lower.contains("llava") || lower.contains("vl")
        val visionTag = if (hasVision) " · Vision" else ""

        return when {
            lower.contains("mini") || lower.contains("nano") || lower.contains("lite") ||
                lower.contains("8b") || lower.contains("small") || lower.contains("haiku") ->
                Triple("Light & cheap", "Low cost · Quick answers$visionTag", hasVision)
            lower.contains("flash") || lower.contains("fast") || lower.contains("luna") ||
                lower.contains("sol") || lower.contains("terra") || lower.contains("instant") ||
                lower.contains("turbo") || lower.contains("ember") ->
                Triple("Fast everyday", "Fast replies · Everyday chat · Coding help$visionTag", hasVision)
            lower.contains("opus") || lower.contains("pro") || lower.contains("o1") ||
                lower.contains("o3") || lower.contains("r1") || lower.contains("ultra") ||
                lower.contains("wonder") || lower.contains("sonnet") || lower.contains("max") ->
                Triple("Best overall", "Deep reasoning · Complex coding$visionTag", hasVision)
            else ->
                Triple("Fast everyday", "General purpose · Chat & tools$visionTag", hasVision)
        }
    }

    val anthropicStarterModels = listOf(
        "claude-sonnet-4-20250514",
        "claude-opus-4-20250514",
        "claude-3-7-sonnet-latest",
        "claude-3-5-haiku-latest"
    )
}
