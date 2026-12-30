package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AgentEntity::class,
        ModelEntryEntity::class,
        ChatThreadEntity::class,
        ChatMessageEntity::class,
        TelemetryEventEntity::class,
        McpServerEntity::class,
        PipelineRunEntity::class,
        ArtifactEntity::class,
        RunTraceEntity::class,
        EventLogEntity::class,
        BlackboardEntryEntity::class,
        PeerMessageEntity::class
    ],
    version = 6,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun agentDao(): AgentDao
    abstract fun modelEntryDao(): ModelEntryDao
    abstract fun chatDao(): ChatDao
    abstract fun telemetryDao(): TelemetryDao
    abstract fun mcpDao(): McpDao
    abstract fun pipelineRunDao(): PipelineRunDao
    abstract fun artifactDao(): ArtifactDao
    abstract fun runTraceDao(): RunTraceDao
    abstract fun eventLogDao(): EventLogDao
    abstract fun blackboardDao(): BlackboardDao
    abstract fun peerMessageDao(): PeerMessageDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agents ADD COLUMN persona TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE agents ADD COLUMN customContext TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN diagramJson TEXT")
                db.execSQL("ALTER TABLE telemetry_events ADD COLUMN retryCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE telemetry_events ADD COLUMN escalated INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE telemetry_events ADD COLUMN cacheHit INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE telemetry_events ADD COLUMN tierUsed TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS pipeline_runs (
                        id TEXT NOT NULL PRIMARY KEY,
                        threadId TEXT NOT NULL,
                        totalCards INTEGER NOT NULL,
                        completedCards INTEGER NOT NULL,
                        failedCards INTEGER NOT NULL,
                        retriesTotal INTEGER NOT NULL,
                        escalationsTotal INTEGER NOT NULL,
                        cacheHits INTEGER NOT NULL,
                        cacheMisses INTEGER NOT NULL,
                        parallelPeak INTEGER NOT NULL,
                        totalTokens INTEGER NOT NULL,
                        durationMs INTEGER NOT NULL,
                        status TEXT NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE model_entries ADD COLUMN inPicker INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS artifacts (id TEXT NOT NULL PRIMARY KEY, threadId TEXT NOT NULL, type TEXT NOT NULL, title TEXT NOT NULL DEFAULT '', content TEXT NOT NULL, path TEXT NOT NULL DEFAULT '', version INTEGER NOT NULL DEFAULT 1, provenance TEXT NOT NULL DEFAULT '', visibility TEXT NOT NULL DEFAULT 'internal', createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_artifacts_threadId ON artifacts (threadId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_artifacts_visibility ON artifacts (visibility)")
                db.execSQL("CREATE TABLE IF NOT EXISTS run_traces (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, runId TEXT NOT NULL, threadId TEXT NOT NULL, stepIndex INTEGER NOT NULL, actor TEXT NOT NULL, action TEXT NOT NULL, status TEXT NOT NULL, detail TEXT NOT NULL DEFAULT '', tokens INTEGER NOT NULL DEFAULT 0, createdAt INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_run_traces_runId ON run_traces (runId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_run_traces_threadId ON run_traces (threadId)")
            }
        }


        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agents ADD COLUMN configVersion INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE agents ADD COLUMN toolScope TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE artifacts ADD COLUMN parentId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE artifacts ADD COLUMN bundleId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE artifacts ADD COLUMN author TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE artifacts ADD COLUMN runId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE artifacts ADD COLUMN contentHash TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE TABLE IF NOT EXISTS event_log (seq INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, eventId TEXT NOT NULL, runId TEXT NOT NULL DEFAULT '', threadId TEXT NOT NULL DEFAULT '', type TEXT NOT NULL, actor TEXT NOT NULL DEFAULT '', detail TEXT NOT NULL DEFAULT '', refHash TEXT NOT NULL DEFAULT '', createdAt INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_event_log_runId ON event_log (runId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_event_log_type ON event_log (type)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_event_log_threadId ON event_log (threadId)")
                db.execSQL("CREATE TABLE IF NOT EXISTS blackboard_entries (id TEXT NOT NULL PRIMARY KEY, runId TEXT NOT NULL DEFAULT '', author TEXT NOT NULL DEFAULT '', title TEXT NOT NULL DEFAULT '', content TEXT NOT NULL, version INTEGER NOT NULL DEFAULT 1, createdAt INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_blackboard_entries_runId ON blackboard_entries (runId)")
                db.execSQL("CREATE TABLE IF NOT EXISTS peer_messages (id TEXT NOT NULL PRIMARY KEY, runId TEXT NOT NULL DEFAULT '', fromAgent TEXT NOT NULL DEFAULT '', toAgent TEXT NOT NULL DEFAULT '', content TEXT NOT NULL, delivered INTEGER NOT NULL DEFAULT 1, createdAt INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_peer_messages_runId ON peer_messages (runId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_peer_messages_toAgent ON peer_messages (toAgent)")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_threads ADD COLUMN projectId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN cachedTokens INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE telemetry_events ADD COLUMN cachedTokens INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "multi_agent_local.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                    .build()
                    .also { INSTANCE = it }
            }
        }

        /** Clean unconfigured agent slots matching the prototype structure without fake API keys or telemetry. */
        fun defaultAgentSeeds(): List<AgentEntity> = listOf(
            AgentEntity(
                id = "main-agent",
                name = "Main Agent",
                role = "Leader",
                iconType = "cpu",
                provider = "OpenAI",
                baseUrl = "https://api.openai.com/v1",
                apiKey = "",
                selectedModel = "",
                thinkingEffort = "Low",
                sortOrder = 0,
                isDefault = true
            ),
            AgentEntity(
                id = "agent-1",
                name = "Agent 1",
                role = "Employee",
                iconType = "sparkle",
                provider = "Google Gemini",
                baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                apiKey = "",
                selectedModel = "",
                thinkingEffort = "Medium",
                sortOrder = 1,
                isDefault = true
            ),
            AgentEntity(
                id = "employee-2",
                name = "Employee 2",
                role = "Employee",
                iconType = "split",
                provider = "OpenRouter",
                baseUrl = "https://openrouter.ai/api/v1",
                apiKey = "",
                selectedModel = "",
                thinkingEffort = "Medium",
                sortOrder = 2,
                isDefault = true
            ),
            AgentEntity(
                id = "agent-3",
                name = "Agent 3",
                role = "Employee",
                iconType = "sparkle",
                provider = "Groq",
                baseUrl = "https://api.groq.com/openai/v1",
                apiKey = "",
                selectedModel = "",
                thinkingEffort = "Low",
                sortOrder = 3,
                isDefault = true
            )
        )
    }
}
