package com.example.data.repository

import java.security.MessageDigest

/** Pure architecture decisions: capacity, guard, backoff, scope, diff, hash.
 *  No limits are enforced here; these return information/decisions only. */
object ArchCore {
    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }

    /** Parallel slots from real device facts. Never a fixed agent cap:
     *  more Employees queue in waves when slots are full. */
    fun capacitySlots(cores: Int, memoryClassMb: Int): Int {
        val byCores = (cores.coerceAtLeast(1)) * 2
        val byMemory = (memoryClassMb.coerceAtLeast(64)) / 64
        return maxOf(2, minOf(byCores, maxOf(2, byMemory)))
    }

    /** Guard: warn-only by default; pause only when explicitly enabled. */
    fun guardDecision(mode: String, flagged: Boolean): String = when {
        !flagged -> "allow"
        mode.equals("pause", true) -> "pause"
        else -> "warn"
    }

    /** Provider backoff: only clearly transient pre-execution failures. */
    fun shouldBackoff(statusCode: Int?, networkError: Boolean, attempt: Int): Boolean =
        attempt < 2 && (networkError || statusCode == 429 || statusCode == 503)

    fun backoffMs(attempt: Int, retryAfterSec: Long?): Long {
        val hinted = (retryAfterSec ?: 0L) * 1000L
        val base = 1000L shl attempt.coerceIn(0, 3)
        return minOf(10_000L, maxOf(base, hinted))
    }

    /** Tool scope: empty scope = all tools visible. Scope entries are
     *  "server" or "server/tool", Leader-chosen configuration. */
    fun scopeAllows(scope: String, server: String, tool: String): Boolean {
        val entries = scope.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (entries.isEmpty()) return true
        return entries.any { it.equals(server, true) || it.equals("$server/$tool", true) }
    }

    /** Simple line diff for artifact versions. */
    fun lineDiff(old: String, new: String): String {
        val a = old.lines(); val b = new.lines()
        val out = StringBuilder()
        val max = maxOf(a.size, b.size)
        for (i in 0 until max) {
            val x = a.getOrNull(i); val y = b.getOrNull(i)
            when {
                x == y -> if (x != null) out.append("  ").append(x).append("\n")
                x != null && y != null -> { out.append("- ").append(x).append("\n"); out.append("+ ").append(y).append("\n") }
                x != null -> out.append("- ").append(x).append("\n")
                y != null -> out.append("+ ").append(y).append("\n")
            }
        }
        return out.toString().trimEnd()
    }

    fun priorityRank(priority: String): Int = when (priority.lowercase()) {
        "high" -> 0; "background", "low" -> 2; else -> 1
    }
}
