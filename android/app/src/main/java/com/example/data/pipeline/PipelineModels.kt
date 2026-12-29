package com.example.data.pipeline

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

enum class ModelTier {
    FAST,
    POWER,
    SPECIALIST;

    companion object {
        fun fromStringOrNull(raw: String?): ModelTier? {
            if (raw.isNullOrBlank()) return null
            return when (raw.trim().uppercase()) {
                "FAST", "LIGHT", "CHEAP" -> FAST
                "POWER", "BEST", "HEAVY", "STRONG" -> POWER
                "SPECIALIST", "EXPERT", "CUSTOM" -> SPECIALIST
                else -> null
            }
        }
    }
}

data class ContractPack(
    val id: String,
    val title: String,
    val owner: String,
    val tier: ModelTier? = null,
    val modelOverride: String? = null,
    val effortOverride: String? = null,
    val dependsOn: List<String> = emptyList(),
    val area: String = "",
    val instruction: String,
    val example: String = "",
    val checklist: List<String> = emptyList(),
    val outputSchema: String = "",
    val allowedTools: List<String> = emptyList()
)

data class PlanValidationResult(
    val valid: Boolean,
    val packs: List<ContractPack>,
    val errors: List<String>,
    val readyCardIds: List<String>,
    val criticalPathIds: List<String>,
    val layers: List<List<String>>
)

enum class CardExecutionStatus {
    COMPLETED,
    FAILED_QUALITY,
    FAILED_PROVIDER,
    CANCELLED_BUDGET,
    BLOCKED_DEPENDENCY
}

data class CardExecutionResult(
    val pack: ContractPack,
    val status: CardExecutionStatus,
    val output: String = "",
    val effectiveModel: String = "",
    val effectiveEffort: String = "",
    val tierUsed: String = "",
    val retryCount: Int = 0,
    val escalated: Boolean = false,
    val cacheHit: Boolean = false,
    val viaChatbot: Boolean = false,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val latencyMs: Long = 0L,
    val failingChecks: List<String> = emptyList(),
    val errorMessage: String? = null,
    val outputHash: String = ""
)

data class PipelineExecutionSummary(
    val runId: String,
    val cards: List<CardExecutionResult>,
    val mergedContent: String,
    val diagramJson: String,
    val totalCards: Int,
    val completedCards: Int,
    val failedCards: Int,
    val retriesTotal: Int,
    val escalationsTotal: Int,
    val cacheHits: Int,
    val cacheMisses: Int,
    val parallelPeak: Int,
    val totalTokens: Int,
    val durationMs: Long,
    val status: String, // "COMPLETED", "PARTIAL", "FAILED"
    val circuitTrippedProviders: List<String> = emptyList()
)

data class RebalanceSuggestion(
    val agentId: String,
    val agentName: String,
    val title: String,
    val reason: String,
    val suggestedAction: String
)

data class CachedCardValue(
    val hash: String,
    val output: String,
    val effectiveModel: String,
    val effectiveEffort: String,
    val tierUsed: String,
    val promptTokens: Int,
    val completionTokens: Int
)

/**
 * Exact-hash shared context cache with thread-safe LRU eviction.
 * Matches exclusively on SHA-256 of canonical card inputs and dependency hashes.
 */
class SharedContextCache(
    private val maxEntries: Int = 64
) {
    private val mutex = Mutex()
    private val map = object : LinkedHashMap<String, CachedCardValue>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedCardValue>?): Boolean {
            return size > maxEntries
        }
    }

    suspend fun get(hash: String): CachedCardValue? = mutex.withLock {
        map[hash]
    }

    suspend fun put(value: CachedCardValue) = mutex.withLock {
        map[value.hash] = value
    }

    suspend fun size(): Int = mutex.withLock { map.size }

    suspend fun clear() = mutex.withLock { map.clear() }

    companion object {
        fun computeExactHash(
            pack: ContractPack,
            effectiveModel: String,
            effectiveEffort: String,
            upstreamOutputs: List<Pair<String, String>>
        ): String {
            val canonical = buildString {
                append("id=").append(pack.id).append('\n')
                append("owner=").append(pack.owner).append('\n')
                append("model=").append(effectiveModel).append('\n')
                append("effort=").append(effectiveEffort).append('\n')
                append("area=").append(pack.area.trim()).append('\n')
                append("instruction=").append(pack.instruction.trim()).append('\n')
                append("example=").append(pack.example.trim()).append('\n')
                append("schema=").append(pack.outputSchema.trim()).append('\n')
                append("checklist=").append(pack.checklist.joinToString("|") { it.trim() }).append('\n')
                append("tools=").append(pack.allowedTools.sorted().joinToString(",")).append('\n')
                upstreamOutputs.sortedBy { it.first }.forEach { (depId, depOut) ->
                    append("dep:").append(depId).append('=').append(sha256(depOut)).append('\n')
                }
            }
            return sha256(canonical)
        }

        fun sha256(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
