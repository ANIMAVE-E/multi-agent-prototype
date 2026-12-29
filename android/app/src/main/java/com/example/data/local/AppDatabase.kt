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
        PipelineRunEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun agentDao(): AgentDao
    abstract fun modelEntryDao(): ModelEntryDao
    abstract fun chatDao(): ChatDao
    abstract fun telemetryDao(): TelemetryDao
    abstract fun mcpDao(): McpDao
    abstract fun pipelineRunDao(): PipelineRunDao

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

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "multi_agent_local.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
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
