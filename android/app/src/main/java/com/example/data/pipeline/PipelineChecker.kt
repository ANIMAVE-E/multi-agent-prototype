package com.example.data.pipeline

import com.example.data.local.AgentEntity
import com.example.data.local.ModelEntryEntity
import com.example.data.local.PipelineRunEntity
import com.example.data.local.TelemetryEventEntity
import org.json.JSONArray
import org.json.JSONObject

data class QualityCheckOutcome(
    val passed: Boolean,
    val failingChecks: List<String>
)

object PipelineChecker {

    fun verifyCardOutput(pack: ContractPack, rawOutput: String): QualityCheckOutcome {
        val text = rawOutput.trim()
        val failures = mutableListOf<String>()

        if (text.isEmpty()) {
            return QualityCheckOutcome(false, listOf("Output is empty."))
        }

        // 1. Validate outputSchema if specified
        val schema = pack.outputSchema.trim()
        if (schema.isNotEmpty()) {
            val expectsJson = schema.startsWith("{") ||
                schema.startsWith("[") ||
                schema.contains("json", ignoreCase = true)
            if (expectsJson) {
                val extracted = extractJsonBlock(text)
                val parsedObj = runCatching { JSONObject(extracted) }.getOrNull()
                val parsedArr = if (parsedObj == null) runCatching { JSONArray(extracted) }.getOrNull() else null
                if (parsedObj == null && parsedArr == null) {
                    failures.add("Output does not match JSON outputSchema: $schema")
                } else if (parsedObj != null && schema.startsWith("{")) {
                    val requiredKeys = runCatching { JSONObject(schema).keys().asSequence().toList() }.getOrElse { emptyList() }
                    requiredKeys.forEach { key ->
                        if (!parsedObj.has(key)) {
                            failures.add("JSON output missing required schema key '$key'.")
                        }
                    }
                }
            } else {
                // Schema mentions expected sections/keys separated by comma or pipes
                val expectedTerms = Regex("`([^`]+)`").findAll(schema).map { it.groupValues[1].trim() }.toList()
                expectedTerms.forEach { term ->
                    if (term.isNotBlank() && !text.contains(term, ignoreCase = true)) {
                        failures.add("Output missing required schema section/field '$term'.")
                    }
                }
            }
        }

        // 2. Validate every explicit checklist condition
        pack.checklist.forEach { item ->
            val check = item.trim()
            if (check.isEmpty()) return@forEach
            val lower = check.lowercase()

            when {
                lower == "valid json" || lower == "json" || lower.contains("valid json") -> {
                    val extracted = extractJsonBlock(text)
                    val ok = runCatching { JSONObject(extracted) }.isSuccess ||
                        runCatching { JSONArray(extracted) }.isSuccess
                    if (!ok) failures.add("Checklist failed: $check")
                }
                lower.contains("no placeholder") || lower.contains("no todo") -> {
                    if (Regex("\\b(TODO|TBD|PLACEHOLDER|FIXME)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
                        failures.add("Checklist failed (contains placeholder/TODO): $check")
                    }
                }
                lower.startsWith("min_words:") || lower.startsWith("at least ") -> {
                    val minWords = Regex("(\\d+)\\s*word").find(lower)?.groupValues?.get(1)?.toIntOrNull()
                    if (minWords != null) {
                        val wordCount = text.split(Regex("\\s+")).count { it.isNotBlank() }
                        if (wordCount < minWords) {
                            failures.add("Checklist failed (got $wordCount words, need $minWords): $check")
                        }
                    }
                }
                lower.startsWith("min_lines:") -> {
                    val minLines = lower.removePrefix("min_lines:").trim().toIntOrNull()
                    if (minLines != null && text.lines().count { it.isNotBlank() } < minLines) {
                        failures.add("Checklist failed (fewer than $minLines lines): $check")
                    }
                }
                else -> {
                    val requiredTokens = extractRequiredCheckTokens(check)
                    requiredTokens.forEach { token ->
                        if (!text.contains(token, ignoreCase = true)) {
                            failures.add("Checklist failed (missing '$token'): $check")
                        }
                    }
                }
            }
        }

        return QualityCheckOutcome(
            passed = failures.isEmpty(),
            failingChecks = failures.distinct()
        )
    }

    private fun extractRequiredCheckTokens(check: String): List<String> {
        val tokens = mutableListOf<String>()
        // Backticked `token` or quoted "token"
        Regex("`([^`]+)`").findAll(check).forEach { m ->
            m.groupValues[1].trim().takeIf { it.isNotEmpty() }?.let(tokens::add)
        }
        Regex("\"([^\"]+)\"").findAll(check).forEach { m ->
            m.groupValues[1].trim().takeIf { it.isNotEmpty() }?.let(tokens::add)
        }
        // "must include X" / "must contain X" / "include X" / "contains X"
        val directiveMatch = Regex(
            "(?:must\\s+include|must\\s+contain|include|contains)\\s+([A-Za-z0-9_.-]+)",
            RegexOption.IGNORE_CASE
        ).find(check)
        if (directiveMatch != null) {
            val raw = directiveMatch.groupValues[1].trim()
            if (raw.isNotEmpty() && tokens.none { it.equals(raw, ignoreCase = true) }) {
                tokens.add(raw)
            }
        }
        return tokens
    }

    private fun extractJsonBlock(text: String): String {
        val fenceMatch = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(text)
        if (fenceMatch != null) return fenceMatch.groupValues[1].trim()
        return text
    }
}

object MergeCoordinator {

    fun buildDiagramJson(
        validation: PlanValidationResult,
        results: List<CardExecutionResult>
    ): String {
        val resultById = results.associateBy { it.pack.id }
        val layerIndexById = mutableMapOf<String, Int>()
        validation.layers.forEachIndexed { idx, layer ->
            layer.forEach { id -> layerIndexById[id] = idx }
        }
        val criticalSet = validation.criticalPathIds.toSet()

        val nodesArr = JSONArray()
        validation.packs.forEach { pack ->
            val res = resultById[pack.id]
            val statusStr = when (res?.status) {
                CardExecutionStatus.COMPLETED -> if (res.cacheHit) "CACHED" else "DONE"
                CardExecutionStatus.FAILED_PROVIDER -> "PROVIDER_ERROR"
                CardExecutionStatus.FAILED_QUALITY -> "QUALITY_FAILED"
                CardExecutionStatus.CANCELLED_BUDGET -> "BUDGET_STOPPED"
                CardExecutionStatus.BLOCKED_DEPENDENCY -> "BLOCKED"
                null -> "PENDING"
            }
            nodesArr.put(
                JSONObject()
                    .put("id", pack.id)
                    .put("title", pack.title)
                    .put("owner", pack.owner)
                    .put("layer", layerIndexById[pack.id] ?: 0)
                    .put("status", statusStr)
                    .put("retries", res?.retryCount ?: 0)
                    .put("escalated", res?.escalated ?: false)
                    .put("cacheHit", res?.cacheHit ?: false)
                    .put("isCritical", criticalSet.contains(pack.id))
            )
        }

        val edgesArr = JSONArray()
        validation.packs.forEach { pack ->
            pack.dependsOn.forEach { dep ->
                edgesArr.put(JSONObject().put("from", dep).put("to", pack.id))
            }
        }

        return JSONObject()
            .put("nodes", nodesArr)
            .put("edges", edgesArr)
            .put("criticalPath", JSONArray(validation.criticalPathIds))
            .toString()
    }

    fun buildMergedSummary(
        validation: PlanValidationResult,
        results: List<CardExecutionResult>,
        durationMs: Long,
        parallelPeak: Int,
        circuitTrippedProviders: List<String>
    ): String {
        val sb = StringBuilder()
        val orderedIds = validation.layers.flatten().ifEmpty { results.map { it.pack.id } }
        val resultById = results.associateBy { it.pack.id }

        val completed = results.count { it.status == CardExecutionStatus.COMPLETED }
        val failed = results.size - completed
        val retries = results.sumOf { it.retryCount }
        val cacheHits = results.count { it.cacheHit }

        sb.append("Pipeline completed: $completed/${results.size} cards succeeded")
        if (failed > 0) sb.append(", $failed failed")
        if (retries > 0) sb.append(", $retries retries")
        if (cacheHits > 0) sb.append(", $cacheHits cache hits")
        sb.append(" (peak parallel: $parallelPeak, ${durationMs}ms).\n")

        if (circuitTrippedProviders.isNotEmpty()) {
            sb.append("Circuit breaker opened for: ${circuitTrippedProviders.joinToString(", ")}.\n")
        }

        orderedIds.forEach { id ->
            val r = resultById[id] ?: return@forEach
            sb.append("\n### ${r.pack.title} (${r.pack.owner}")
            if (r.tierUsed.isNotBlank()) sb.append(" · ${r.tierUsed}")
            if (r.cacheHit) sb.append(" · cached")
            if (r.retryCount > 0) sb.append(" · retries: ${r.retryCount}")
            if (r.escalated) sb.append(" · escalated to POWER")
            sb.append(")\n")
            when (r.status) {
                CardExecutionStatus.COMPLETED -> sb.append(r.output.trim()).append('\n')
                CardExecutionStatus.FAILED_PROVIDER -> sb.append("Provider error: ${r.errorMessage ?: "endpoint failed"}\n")
                CardExecutionStatus.FAILED_QUALITY -> {
                    sb.append("Quality check failed: ${r.failingChecks.joinToString("; ")}\n")
                    if (r.output.isNotBlank()) sb.append("Last output:\n").append(r.output.trim()).append('\n')
                }
                CardExecutionStatus.CANCELLED_BUDGET -> sb.append("Stopped by pipeline budget/watchdog: ${r.errorMessage ?: "limit reached"}\n")
                CardExecutionStatus.BLOCKED_DEPENDENCY -> sb.append("Skipped because upstream dependency failed.\n")
            }
        }
        return sb.toString().trim()
    }
}

/**
 * Advisory Rebalancer: inspects real telemetry and model tests and produces read-only
 * suggestions. NEVER mutates any agent config or model selection automatically.
 */
object RebalancerEngine {
    fun analyze(
        agents: List<AgentEntity>,
        models: List<ModelEntryEntity>,
        telemetry: List<TelemetryEventEntity>,
        pipelineRuns: List<PipelineRunEntity>
    ): List<RebalanceSuggestion> {
        val apiCalls = telemetry.filter { it.callType != "MODEL_LIST" }
        if (apiCalls.isEmpty() && pipelineRuns.isEmpty()) {
            return emptyList()
        }

        val suggestions = mutableListOf<RebalanceSuggestion>()
        agents.forEach { agent ->
            val calls = apiCalls.filter { it.agentId == agent.id }
            if (calls.isEmpty()) return@forEach

            val failCount = calls.count { !it.success }
            val retrySum = calls.sumOf { it.retryCount }
            val avgLatency = calls.map { it.latencyMs }.average().toLong()
            val workingAlternatives = models.filter {
                it.agentId == agent.id && it.testStatus == "WORKING" && it.modelId != agent.selectedModel
            }

            if (calls.size >= 2 && failCount * 2 >= calls.size) {
                val alt = workingAlternatives.minByOrNull { it.latencyMs ?: Long.MAX_VALUE }
                suggestions.add(
                    RebalanceSuggestion(
                        agentId = agent.id,
                        agentName = agent.name,
                        title = "High error rate on ${agent.name}",
                        reason = "$failCount of ${calls.size} recent calls failed on ${agent.selectedModel.ifBlank { "current model" }}.",
                        suggestedAction = if (alt != null) {
                            "Consider switching to verified model '${alt.modelId}' in Settings."
                        } else {
                            "Verify API key, Base URL, and model benchmarks in Settings."
                        }
                    )
                )
            } else if (retrySum >= 2 || calls.any { it.escalated }) {
                val powerAlt = workingAlternatives.firstOrNull { it.category == "Best overall" }
                suggestions.add(
                    RebalanceSuggestion(
                        agentId = agent.id,
                        agentName = agent.name,
                        title = "Frequent quality retries on ${agent.name}",
                        reason = "$retrySum quality retries recorded for ${agent.selectedModel}.",
                        suggestedAction = if (powerAlt != null) {
                            "Consider assigning '${powerAlt.modelId}' (Best overall) or raising thinking effort."
                        } else {
                            "Consider raising thinking effort or tightening task Contract Pack checklists."
                        }
                    )
                )
            } else if (avgLatency > 8000L) {
                val fastAlt = workingAlternatives.minByOrNull { it.latencyMs ?: Long.MAX_VALUE }
                if (fastAlt != null) {
                    suggestions.add(
                        RebalanceSuggestion(
                            agentId = agent.id,
                            agentName = agent.name,
                            title = "Latency optimization for ${agent.name}",
                            reason = "Average latency is ${avgLatency}ms on ${agent.selectedModel}.",
                            suggestedAction = "Suggestion: '${fastAlt.modelId}' tested at ${fastAlt.latencyMs ?: 0}ms."
                        )
                    )
                }
            }
        }

        val readyIdleEmployees = agents.filter { emp ->
            !emp.isLeader && emp.isConfigured && apiCalls.none { it.agentId == emp.id && it.wasDelegated }
        }
        val mainCalls = apiCalls.count { it.agentId == "main-agent" }
        if (mainCalls >= 3 && readyIdleEmployees.isNotEmpty() && suggestions.size < 4) {
            suggestions.add(
                RebalanceSuggestion(
                    agentId = readyIdleEmployees.first().id,
                    agentName = readyIdleEmployees.first().name,
                    title = "Idle employee capacity",
                    reason = "${readyIdleEmployees.size} configured employee(s) have not been utilized yet.",
                    suggestedAction = "Main Agent can route parallel Contract Packs to ${readyIdleEmployees.joinToString(", ") { it.name }}."
                )
            )
        }

        return suggestions.take(4)
    }
}
