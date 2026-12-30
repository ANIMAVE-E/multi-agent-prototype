package com.example.data.repository

import com.example.data.local.ChatMessageEntity
import org.json.JSONObject

/** Web-parity helpers (Gemini final fix plan): dedupe, fast-path, token cache, clear provider errors. Information/routing only — no guardrails on Leader. */
object ParityCore {
    /** Message-level dedupe: same id, or same sender+content within 4s (voice/double-send). */
    fun dedupeMessages(list: List<ChatMessageEntity>): List<ChatMessageEntity> {
        val seenIds = HashSet<String>(); val out = ArrayList<ChatMessageEntity>()
        for (m in list.sortedBy { it.createdAt }) {
            if (!seenIds.add(m.id)) continue
            val prev = out.lastOrNull()
            if (prev != null && prev.senderType == m.senderType && prev.content == m.content &&
                m.createdAt - prev.createdAt in 0..4000 && m.senderType != "AGENT") continue
            out.add(m)
        }
        return out
    }
    fun isDuplicateReply(existing: List<ChatMessageEntity>, content: String): Boolean =
        existing.lastOrNull { it.senderType == "AGENT" }?.content?.trim() == content.trim() && content.isNotBlank()

    /** Small/single-file tasks go direct (no pipeline/VM overhead). Leader can still choose tools. */
    fun isSmallTask(text: String): Boolean {
        val t = text.trim().lowercase()
        if (t.length <= 280) return true
        val heavy = listOf("repository", "repo", "clone", "audit", "refactor", "migrate", "whole project", "entire app", "backend", "database schema", "deploy")
        return heavy.none { t.contains(it) } && t.length <= 900
    }
    fun needsVm(text: String): Boolean {
        val t = text.trim().lowercase()
        return listOf("clone", "repository", "repo ", "audit the", "run tests", "build the", "in the workspace", "on the vm", "push", "commit").any { t.contains(it) }
    }

    /** Cached prompt tokens across provider usage shapes. */
    fun cachedTokens(usage: JSONObject?): Int {
        if (usage == null) return 0
        usage.optJSONObject("prompt_tokens_details")?.let { return it.optInt("cached_tokens") }
        usage.optJSONObject("input_tokens_details")?.let { return it.optInt("cached_tokens") }
        if (usage.has("cache_read_input_tokens")) return usage.optInt("cache_read_input_tokens")
        if (usage.has("cachedContentTokenCount")) return usage.optInt("cachedContentTokenCount")
        if (usage.has("cached_tokens")) return usage.optInt("cached_tokens")
        return 0
    }

    /** Clear billing/503/429 errors — never a generic network/CORS claim. */
    fun providerError(status: Int?, raw: String, provider: String, model: String): String {
        val r = raw.lowercase()
        return when {
            status == 402 || r.contains("billing") || r.contains("insufficient") || r.contains("quota") || r.contains("payment") ->
                "$provider billing problem for $model: payment/quota issue on the provider account. Fix billing in the provider dashboard, then retry. (HTTP ${status ?: "?"})"
            status == 401 || status == 403 -> "$provider rejected the API key for $model (HTTP $status). Check the key in Agent Settings."
            status == 429 -> "$provider rate limit for $model (HTTP 429). Wait a little and retry — same model, no silent switch."
            status == 503 || status == 502 || status == 504 -> "$provider temporarily unavailable for $model (HTTP $status). Bounded retry already tried; retry shortly."
            status != null -> "$provider error for $model (HTTP $status): ${raw.take(220)}"
            else -> raw.ifBlank { "$provider unreachable for $model. Check connection and retry." }
        }
    }

    fun parseRepoLink(raw: String): Pair<String, String>? {
        val t = raw.trim().removeSuffix(".git").trimEnd('/')
        val m = Regex("""(?:https?://github\.com/|git@github\.com:)?([\w.-]+)/([\w.-]+)""").matchEntire(t) ?: return null
        return m.groupValues[1] to m.groupValues[2]
    }
}
