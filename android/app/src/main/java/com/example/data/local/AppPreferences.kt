package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "multi_agent_prefs")

class AppPreferences(private val context: Context) {
    private val keyDarkTheme = booleanPreferencesKey("dark_theme")
    private val keyActiveThreadId = stringPreferencesKey("active_thread_id")
    private val keyActiveAgentId = stringPreferencesKey("active_agent_id")
    private val keyWorkspaceUrl = stringPreferencesKey("workspace_url")
    private val keyWorkspaceToken = stringPreferencesKey("workspace_token")

    val isDarkTheme: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[keyDarkTheme] ?: true
    }

    val activeThreadId: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[keyActiveThreadId]
    }

    val activeAgentId: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[keyActiveAgentId] ?: "main-agent"
    }

    // Workspace server config: on-device only. Token is never shown in
    // manifests/logs; UI field is masked (isSecret).
    val workspaceUrl: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[keyWorkspaceUrl] ?: ""
    }

    val workspaceToken: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[keyWorkspaceToken] ?: ""
    }

    suspend fun workspaceConfig(): Pair<String, String> {
        val prefs = context.dataStore.data.first()
        return (prefs[keyWorkspaceUrl] ?: "") to (prefs[keyWorkspaceToken] ?: "")
    }

    suspend fun setWorkspaceConfig(url: String, token: String) {
        context.dataStore.edit { prefs ->
            if (url.isBlank()) prefs.remove(keyWorkspaceUrl) else prefs[keyWorkspaceUrl] = url.trim()
            if (token.isBlank()) prefs.remove(keyWorkspaceToken) else prefs[keyWorkspaceToken] = token.trim()
        }
    }

    suspend fun setDarkTheme(dark: Boolean) {
        context.dataStore.edit { it[keyDarkTheme] = dark }
    }

    suspend fun setActiveThreadId(threadId: String?) {
        context.dataStore.edit { prefs ->
            if (threadId == null) prefs.remove(keyActiveThreadId)
            else prefs[keyActiveThreadId] = threadId
        }
    }

    suspend fun setActiveAgentId(agentId: String) {
        context.dataStore.edit { it[keyActiveAgentId] = agentId }
    }

    suspend fun clearSelections() {
        context.dataStore.edit { prefs ->
            prefs.remove(keyActiveThreadId)
            prefs[keyActiveAgentId] = "main-agent"
        }
    }
}
