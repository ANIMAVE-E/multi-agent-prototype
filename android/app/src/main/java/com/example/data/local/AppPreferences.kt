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
    private val keyProviderPool = stringPreferencesKey("provider_pool_json")

    val isDarkTheme: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[keyDarkTheme] ?: true
    }

    val activeThreadId: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[keyActiveThreadId]
    }

    val activeAgentId: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[keyActiveAgentId] ?: "main-agent"
    }

    /** Provider API-key pool (on-device only; raw keys never leave this store unmasked). */
    val providerPool: Flow<List<ProviderPoolEntry>> = context.dataStore.data.map { prefs ->
        ProviderPool.decode(prefs[keyProviderPool])
    }

    suspend fun getProviderPool(): List<ProviderPoolEntry> = providerPool.first()

    suspend fun setProviderPool(pool: List<ProviderPoolEntry>) {
        context.dataStore.edit { prefs ->
            if (pool.isEmpty()) prefs.remove(keyProviderPool)
            else prefs[keyProviderPool] = ProviderPool.encode(pool)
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
