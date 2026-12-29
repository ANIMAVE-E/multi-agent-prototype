package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        AgentEntity::class,
        ModelEntryEntity::class,
        ChatThreadEntity::class,
        ChatMessageEntity::class,
        TelemetryEventEntity::class,
        McpServerEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun agentDao(): AgentDao
    abstract fun modelEntryDao(): ModelEntryDao
    abstract fun chatDao(): ChatDao
    abstract fun telemetryDao(): TelemetryDao
    abstract fun mcpDao(): McpDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "multi_agent_local.db"
                ).build().also { INSTANCE = it }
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
