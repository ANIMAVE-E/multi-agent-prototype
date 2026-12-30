package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AgentDao {
    @Query("SELECT * FROM agents ORDER BY sortOrder ASC, name ASC")
    fun observeAll(): Flow<List<AgentEntity>>

    @Query("SELECT * FROM agents ORDER BY sortOrder ASC, name ASC")
    suspend fun getAll(): List<AgentEntity>

    @Query("SELECT * FROM agents WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<AgentEntity?>

    @Query("SELECT * FROM agents WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): AgentEntity?

    // NEVER REPLACE here: REPLACE deletes the agent row first and the
    // model_entries FK ON DELETE CASCADE wipes every saved/pinned model.
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(agent: AgentEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreAll(agents: List<AgentEntity>)

    @Update
    suspend fun update(agent: AgentEntity)

    @Update
    suspend fun updateAll(agents: List<AgentEntity>)

    @Transaction
    suspend fun upsert(agent: AgentEntity) {
        if (insertIgnore(agent) == -1L) update(agent)
    }

    @Transaction
    suspend fun upsertAll(agents: List<AgentEntity>) {
        insertIgnoreAll(agents)
        updateAll(agents)
    }

    @Query("UPDATE agents SET selectedModel = :modelId WHERE id = :agentId")
    suspend fun updateSelectedModel(agentId: String, modelId: String)

    @Query("UPDATE agents SET thinkingEffort = :effort WHERE id = :agentId")
    suspend fun updateThinkingEffort(agentId: String, effort: String)

    @Query("DELETE FROM agents WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM agents")
    suspend fun clearAll()
}

@Dao
interface ModelEntryDao {
    @Query("SELECT * FROM model_entries WHERE agentId = :agentId ORDER BY modelId ASC")
    fun observeByAgent(agentId: String): Flow<List<ModelEntryEntity>>

    @Query("SELECT * FROM model_entries")
    fun observeAll(): Flow<List<ModelEntryEntity>>

    @Query("SELECT * FROM model_entries")
    suspend fun getAllSnapshot(): List<ModelEntryEntity>

    @Query("SELECT * FROM model_entries WHERE agentId = :agentId")
    suspend fun getByAgent(agentId: String): List<ModelEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<ModelEntryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: ModelEntryEntity)

    @Query("UPDATE model_entries SET inPicker = :pinned WHERE agentId = :agentId AND modelId = :modelId")
    suspend fun setPinned(agentId: String, modelId: String, pinned: Boolean)

    @Query("DELETE FROM model_entries WHERE agentId = :agentId")
    suspend fun deleteByAgent(agentId: String)

    @Query("DELETE FROM model_entries")
    suspend fun clearAll()
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_threads ORDER BY updatedAt DESC")
    fun observeThreads(): Flow<List<ChatThreadEntity>>

    @Query("SELECT * FROM chat_threads ORDER BY updatedAt DESC")
    suspend fun observeThreadsSnapshot(): List<ChatThreadEntity>

    @Query("SELECT * FROM chat_threads WHERE id = :id LIMIT 1")
    suspend fun getThread(id: String): ChatThreadEntity?

    // NEVER REPLACE here: REPLACE deletes the thread row first and the
    // chat_messages FK ON DELETE CASCADE wipes user + reply messages.
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertThreadIgnore(thread: ChatThreadEntity): Long

    @Update
    suspend fun updateThread(thread: ChatThreadEntity)

    @Transaction
    suspend fun upsertThread(thread: ChatThreadEntity) {
        if (insertThreadIgnore(thread) == -1L) updateThread(thread)
    }

    @Query("DELETE FROM chat_threads WHERE id = :id")
    suspend fun deleteThread(id: String)

    @Query("DELETE FROM chat_threads")
    suspend fun clearThreads()

    @Query("SELECT * FROM chat_messages WHERE threadId = :threadId ORDER BY createdAt ASC")
    fun observeMessages(threadId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE threadId = :threadId ORDER BY createdAt ASC")
    suspend fun getMessages(threadId: String): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages")
    fun observeAllMessages(): Flow<List<ChatMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity)

    @Query("DELETE FROM chat_messages")
    suspend fun clearMessages()

    // app_action clear_diagram / clear_chart / clear_output: drop the
    // output-window card(s) from a chat, keep the text messages.
    @Query("UPDATE chat_messages SET diagramJson = NULL WHERE threadId = :threadId AND diagramJson IS NOT NULL AND diagramJson LIKE :kindPattern")
    suspend fun clearOutputJson(threadId: String, kindPattern: String): Int
}

@Dao
interface TelemetryDao {
    @Query("SELECT * FROM telemetry_events ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<TelemetryEventEntity>>

    @Insert
    suspend fun insert(event: TelemetryEventEntity)

    @Query("DELETE FROM telemetry_events")
    suspend fun clearAll()
}

@Dao
interface McpDao {
    @Query("SELECT * FROM mcp_servers ORDER BY isBoardConnector DESC, name ASC")
    fun observeAll(): Flow<List<McpServerEntity>>

    @Query("SELECT * FROM mcp_servers ORDER BY isBoardConnector DESC, name ASC")
    suspend fun observeAllSnapshot(): List<McpServerEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(server: McpServerEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(servers: List<McpServerEntity>)

    @Query("DELETE FROM mcp_servers WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM mcp_servers")
    suspend fun clearAll()
}

@Dao
interface PipelineRunDao {
    @Query("SELECT * FROM pipeline_runs ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<PipelineRunEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(run: PipelineRunEntity)

    @Query("DELETE FROM pipeline_runs")
    suspend fun clearAll()
}

@Dao
interface ArtifactDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(artifact: ArtifactEntity)
    @Query("SELECT * FROM artifacts WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ArtifactEntity?
    @Query("SELECT * FROM artifacts WHERE threadId = :threadId ORDER BY createdAt DESC")
    suspend fun getByThread(threadId: String): List<ArtifactEntity>
    @Query("DELETE FROM artifacts")
    suspend fun clearAll()
    @Query("SELECT * FROM artifacts ORDER BY createdAt DESC LIMIT 100")
    suspend fun getRecent(): List<ArtifactEntity>
    @Query("SELECT * FROM artifacts WHERE bundleId = :bundleId ORDER BY version ASC")
    suspend fun getBundle(bundleId: String): List<ArtifactEntity>
}

@Dao
interface EventLogDao {
    @Insert suspend fun insert(event: EventLogEntity): Long
    @Query("SELECT * FROM event_log ORDER BY seq DESC LIMIT :limit")
    fun observeRecent(limit: Int = 200): Flow<List<EventLogEntity>>
    @Query("SELECT * FROM event_log WHERE seq > :sinceSeq ORDER BY seq ASC LIMIT 1000")
    suspend fun since(sinceSeq: Long): List<EventLogEntity>
    @Query("SELECT MAX(seq) FROM event_log") suspend fun maxSeq(): Long?
    @Query("SELECT * FROM event_log WHERE type = 'run_start' AND runId NOT IN (SELECT runId FROM event_log WHERE type IN ('run_finish','run_interrupted'))")
    suspend fun unfinishedRuns(): List<EventLogEntity>
}

@Dao
interface BlackboardDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(e: BlackboardEntryEntity)
    @Query("SELECT * FROM blackboard_entries ORDER BY createdAt DESC LIMIT 100")
    suspend fun recent(): List<BlackboardEntryEntity>
}

@Dao
interface PeerMessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(m: PeerMessageEntity)
    @Query("SELECT * FROM peer_messages ORDER BY createdAt DESC LIMIT 100")
    suspend fun recent(): List<PeerMessageEntity>
}

@Dao
interface RunTraceDao {
    @Insert
    suspend fun insert(step: RunTraceEntity)
    @Query("SELECT * FROM run_traces WHERE runId = :runId ORDER BY stepIndex ASC")
    suspend fun getByRun(runId: String): List<RunTraceEntity>
    @Query("SELECT * FROM run_traces WHERE threadId = :threadId ORDER BY createdAt DESC LIMIT 1")
    suspend fun latestForThread(threadId: String): RunTraceEntity?
    @Query("DELETE FROM run_traces")
    suspend fun clearAll()
    @Query("UPDATE run_traces SET status = 'interrupted' WHERE status IN ('started','running')")
    suspend fun markRunningInterrupted(): Int
}
