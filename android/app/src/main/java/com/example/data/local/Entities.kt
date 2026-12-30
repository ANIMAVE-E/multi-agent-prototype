package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "agents")
data class AgentEntity(
    @PrimaryKey val id: String,
    val name: String,
    val role: String, // "Leader" or "Employee"
    val iconType: String, // "cpu", "sparkle", "split"
    val provider: String,
    val baseUrl: String,
    val apiKey: String,
    val selectedModel: String,
    val thinkingEffort: String, // "Low", "Medium", "High"
    val persona: String = "",
    val customContext: String = "",
    val chatbotLink: String = "",
    val chatbotVerified: Boolean = false,
    val chatbotLastStatus: String = "not checked", // "not checked", "ok", "failed"
    val lastPingPassed: Boolean? = null,
    val lastPingLatencyMs: Long? = null,
    val lastPingError: String? = null,
    val lastActiveAt: Long? = null,
    val sortOrder: Int = 0,
    val isDefault: Boolean = false,
    val configVersion: Int = 1,
    val toolScope: String = ""
) {
    val isLeader: Boolean get() = role.equals("Leader", ignoreCase = true)
    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && selectedModel.isNotBlank() &&
            (apiKey.isNotBlank() || baseUrl.contains("localhost") || baseUrl.contains("127.0.0.1"))
    val isReady: Boolean get() = isConfigured && lastPingPassed == true
}

@Entity(
    tableName = "model_entries",
    primaryKeys = ["agentId", "modelId"],
    foreignKeys = [
        ForeignKey(
            entity = AgentEntity::class,
            parentColumns = ["id"],
            childColumns = ["agentId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("agentId")]
)
data class ModelEntryEntity(
    val agentId: String,
    val modelId: String,
    val category: String, // "Fast everyday", "Light & cheap", "Best overall", "Other"
    val description: String = "",
    val supportsVision: Boolean = false,
    val testStatus: String = "UNTESTED", // "UNTESTED", "WORKING", "FAILED", "TIMEOUT"
    val latencyMs: Long? = null,
    val errorCode: String? = null,
    val lastTestedAt: Long? = null,
    val inPicker: Boolean = false
)

@Entity(tableName = "chat_threads")
data class ChatThreadEntity(
    @PrimaryKey val id: String,
    val title: String,
    val targetAgentId: String,
    val createdAt: Long,
    val updatedAt: Long,
    val projectId: String = "" // chat<->project binding (no silent rebind / project mixing)
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatThreadEntity::class,
            parentColumns = ["id"],
            childColumns = ["threadId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("threadId")]
)
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val threadId: String,
    val senderType: String, // "USER", "AGENT", "ERROR"
    val agentId: String? = null,
    val agentLabel: String = "",
    val modelId: String = "",
    val content: String,
    val attachmentName: String? = null,
    val attachmentMimeType: String? = null,
    val delegationSummary: String? = null,
    val diagramJson: String? = null,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val cachedTokens: Int = 0,
    val latencyMs: Long = 0,
    val createdAt: Long
)

@Entity(
    tableName = "telemetry_events",
    indices = [Index("agentId"), Index("timestamp")]
)
data class TelemetryEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val agentId: String,
    val modelId: String,
    val callType: String, // "CHAT", "PING", "DELEGATION", "MODEL_LIST"
    val success: Boolean,
    val statusCode: Int? = null,
    val latencyMs: Long = 0,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val wasDelegated: Boolean = false,
    val viaChatbot: Boolean = false,
    val retryCount: Int = 0,
    val escalated: Boolean = false,
    val cacheHit: Boolean = false,
    val cachedTokens: Int = 0,
    val tierUsed: String = "",
    val timestamp: Long
)

@Entity(tableName = "pipeline_runs")
data class PipelineRunEntity(
    @PrimaryKey val id: String,
    val threadId: String,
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
    val createdAt: Long
)

@Entity(tableName = "mcp_servers")
data class McpServerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val transport: String, // "STREAMABLE_HTTP", "SSE", "STDIO_BRIDGE"
    val serverUrl: String,
    val stdioCommand: String = "",
    val bridgeUrl: String = "",
    val protocolVersion: String = "2024-11-05",
    val bearerToken: String = "",
    val headersJson: String = "",
    val isEnabled: Boolean = true,
    val connectionStatus: String = "UNTESTED", // "UNTESTED", "CONNECTED", "FAILED"
    val discoveredToolsCount: Int = 0,
    val discoveredToolsPreview: String = "",
    val lastError: String? = null,
    val lastCheckedAt: Long? = null,
    val isBoardConnector: Boolean = false,
    val boardSurface: String = "Web board"
)

@Entity(tableName = "artifacts", indices = [Index("threadId"), Index("visibility")])
data class ArtifactEntity(
    @PrimaryKey val id: String,
    val threadId: String,
    val type: String,
    val title: String = "",
    val content: String,
    val path: String = "",
    val version: Int = 1,
    val provenance: String = "",
    val visibility: String = "internal", // internal | published
    val createdAt: Long,
    val updatedAt: Long,
    val parentId: String = "",
    val bundleId: String = "",
    val author: String = "",
    val runId: String = "",
    val contentHash: String = ""
)

@Entity(tableName = "run_traces", indices = [Index("runId"), Index("threadId")])
data class RunTraceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val runId: String,
    val threadId: String,
    val stepIndex: Int,
    val actor: String,
    val action: String,
    val status: String,
    val detail: String = "",
    val tokens: Int = 0,
    val createdAt: Long
)

@Entity(tableName = "event_log", indices = [Index("runId"), Index("type"), Index("threadId")])
data class EventLogEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val eventId: String,
    val runId: String = "",
    val threadId: String = "",
    val type: String,
    val actor: String = "",
    val detail: String = "",
    val refHash: String = "",
    val createdAt: Long
)

@Entity(tableName = "blackboard_entries", indices = [Index("runId")])
data class BlackboardEntryEntity(
    @PrimaryKey val id: String,
    val runId: String = "",
    val author: String = "",
    val title: String = "",
    val content: String,
    val version: Int = 1,
    val createdAt: Long
)

@Entity(tableName = "peer_messages", indices = [Index("runId"), Index("toAgent")])
data class PeerMessageEntity(
    @PrimaryKey val id: String,
    val runId: String = "",
    val fromAgent: String = "",
    val toAgent: String = "",
    val content: String,
    val delivered: Boolean = true,
    val createdAt: Long
)
