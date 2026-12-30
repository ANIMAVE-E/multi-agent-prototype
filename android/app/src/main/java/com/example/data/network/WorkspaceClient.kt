package com.example.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Client for the user's own workspace server (AWS VM).
 * Project-based: work happens inside a project folder; an optional
 * employeeId names a sub-directory inside the project.
 * Token is sent only as a Bearer header to the configured server and is
 * scrubbed from every returned string. Results are honest: HTTP/network
 * failures come back as {success:false,error:...}, never fake success.
 */
class WorkspaceClient(baseClient: OkHttpClient? = null) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val base: OkHttpClient = baseClient ?: OkHttpClient.Builder().build()

    companion object {
        fun normalizeBaseUrl(raw: String): String = raw.trim().trimEnd('/')

        /** Host only (no scheme/port/path/token) — safe for manifests/logs. */
        fun hostOf(rawUrl: String): String =
            normalizeBaseUrl(rawUrl).toHttpUrlOrNull()?.host ?: ""

        fun isValidHttpUrl(rawUrl: String): Boolean {
            val parsed = normalizeBaseUrl(rawUrl).toHttpUrlOrNull() ?: return false
            return parsed.scheme == "http" || parsed.scheme == "https"
        }

        /** Sub-directory name for an employee inside a project. */
        fun sanitizeSubdir(raw: String): String =
            raw.trim().lowercase()
                .replace(Regex("[^a-z0-9._-]+"), "-")
                .trim('-', '.', '_')
                .replace(Regex("\\.{2,}"), ".")
    }

    private fun scrub(text: String, token: String): String =
        if (token.isBlank()) text else text.replace(token, "***")

    private suspend fun request(
        method: String,
        baseUrl: String,
        token: String,
        path: String,
        query: Map<String, String> = emptyMap(),
        jsonBody: JSONObject? = null,
        timeoutMs: Long = 30_000L
    ): JSONObject = withContext(Dispatchers.IO) {
        val base = normalizeBaseUrl(baseUrl)
        val urlBuilder = "$base$path".toHttpUrlOrNull()?.newBuilder()
            ?: return@withContext JSONObject().put("success", false)
                .put("error", "Workspace URL is not a valid http(s) URL. Check Agent Settings → Workspace.")
        query.forEach { (k, v) -> if (v.isNotEmpty()) urlBuilder.addQueryParameter(k, v) }
        val httpTimeout = (timeoutMs + 15_000L).coerceIn(10_000L, 900_000L)
        val client = this@WorkspaceClient.base.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(httpTimeout, TimeUnit.MILLISECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(httpTimeout + 10_000L, TimeUnit.MILLISECONDS)
            .build()
        val reqBuilder = Request.Builder()
            .url(urlBuilder.build())
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
        when (method) {
            "GET" -> reqBuilder.get()
            "POST" -> reqBuilder.post((jsonBody ?: JSONObject()).toString().toRequestBody(jsonMediaType))
            "PUT" -> reqBuilder.put((jsonBody ?: JSONObject()).toString().toRequestBody(jsonMediaType))
            else -> reqBuilder.method(method, jsonBody?.toString()?.toRequestBody(jsonMediaType))
        }
        try {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val parsed: Any? = runCatching {
                    when {
                        raw.trim().startsWith("{") -> JSONObject(raw)
                        raw.trim().startsWith("[") -> JSONArray(raw)
                        else -> null
                    }
                }.getOrNull()
                if (!resp.isSuccessful) {
                    val detail = when (parsed) {
                        is JSONObject -> parsed.optString("error")
                            .ifBlank { parsed.optString("message") }
                            .ifBlank { raw.take(500) }
                        else -> raw.take(500)
                    }
                    JSONObject().put("success", false).put("status", resp.code)
                        .put("error", scrub("Workspace server HTTP ${resp.code}: ${detail.ifBlank { resp.message }}", token))
                } else when (parsed) {
                    is JSONObject -> {
                        if (!parsed.has("success")) parsed.put("success", true)
                        JSONObject(scrub(parsed.toString(), token))
                    }
                    is JSONArray -> JSONObject().put("success", true)
                        .put("result", JSONArray(scrub(parsed.toString(), token)))
                    else -> JSONObject().put("success", true)
                        .put("result", scrub(raw.take(20_000), token))
                }
            }
        } catch (e: Exception) {
            JSONObject().put("success", false)
                .put("error", scrub(
                    "Workspace server unreachable at ${hostOf(base).ifBlank { "configured host" }}: " +
                        (e.message ?: e.javaClass.simpleName), token))
        }
    }

    suspend fun info(baseUrl: String, token: String): JSONObject =
        request("GET", baseUrl, token, "/info")

    suspend fun createProject(baseUrl: String, token: String, projectId: String, name: String): JSONObject {
        val body = JSONObject()
        if (projectId.isNotBlank()) body.put("id", projectId)
        if (name.isNotBlank()) body.put("name", name)
        return request("POST", baseUrl, token, "/projects", jsonBody = body)
    }

    suspend fun listProjects(baseUrl: String, token: String): JSONObject =
        request("GET", baseUrl, token, "/projects")

    suspend fun exec(
        baseUrl: String, token: String, projectId: String, employeeId: String,
        command: String, timeoutMs: Long
    ): JSONObject {
        val body = JSONObject().put("projectId", projectId)
            .put("command", command).put("timeoutMs", timeoutMs)
        if (employeeId.isNotBlank()) body.put("employeeId", employeeId)
        return request("POST", baseUrl, token, "/exec", jsonBody = body, timeoutMs = timeoutMs)
    }

    suspend fun listFiles(
        baseUrl: String, token: String, projectId: String, employeeId: String, path: String
    ): JSONObject = request(
        "GET", baseUrl, token, "/files",
        query = mapOf("projectId" to projectId, "employeeId" to employeeId, "path" to path)
    )

    suspend fun readFile(
        baseUrl: String, token: String, projectId: String, employeeId: String, path: String
    ): JSONObject = request(
        "GET", baseUrl, token, "/file",
        query = mapOf("projectId" to projectId, "employeeId" to employeeId, "path" to path)
    )

    suspend fun writeFile(
        baseUrl: String, token: String, projectId: String, employeeId: String,
        path: String, content: String
    ): JSONObject {
        val body = JSONObject().put("projectId", projectId)
            .put("path", path).put("content", content)
        if (employeeId.isNotBlank()) body.put("employeeId", employeeId)
        return request("PUT", baseUrl, token, "/file", jsonBody = body)
    }

    suspend fun metrics(baseUrl: String, token: String): JSONObject = request("GET", baseUrl, token, "/metrics")
    suspend fun activeRuns(baseUrl: String, token: String): JSONObject = request("GET", baseUrl, token, "/runs/active")
    suspend fun controlRun(baseUrl: String, token: String, runId: String, action: String, text: String = ""): JSONObject =
        request("POST", baseUrl, token, "/runs/$runId/control", jsonBody = JSONObject().put("action", action).put("text", text))
    suspend fun githubClone(baseUrl: String, token: String, repoLink: String): JSONObject =
        request("POST", baseUrl, token, "/github/clone", jsonBody = JSONObject().put("url", repoLink), timeoutMs = 300_000L)
    /** Bridge ping (ms) — latency shown in VM section. */
    suspend fun pingMs(baseUrl: String, token: String): Long {
        val t0 = System.currentTimeMillis(); val r = request("GET", baseUrl, token, "/ping")
        return if (r.optBoolean("success")) System.currentTimeMillis() - t0 else -1L
    }
    /**
     * SSE bridge: persistent stream, heartbeat-tolerant, reconnect with
     * seq resume (Last-Event-ID / ?since=) so no event is lost or duplicated.
     * Calls onEvent(seq, json) for each delta; returns when run finishes.
     */
    suspend fun streamRun(baseUrl: String, token: String, runId: String, onEvent: (Long, JSONObject) -> Unit): JSONObject =
        withContext(Dispatchers.IO) {
            var lastSeq = 0L; var attempts = 0; var lastErr = ""
            while (attempts < 12) {
                attempts++
                try {
                    val url = "${normalizeBaseUrl(baseUrl)}/runs/$runId/stream?since=$lastSeq"
                    val req = Request.Builder().url(url)
                        .header("Authorization", "Bearer $token")
                        .header("Accept", "text/event-stream")
                        .header("Last-Event-ID", lastSeq.toString()).build()
                    val client = base.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS)
                        .connectTimeout(10, TimeUnit.SECONDS).build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) { lastErr = "stream HTTP ${resp.code}"; return@use }
                        val src = resp.body?.source() ?: return@use
                        var data = StringBuilder()
                        while (!src.exhausted()) {
                            val line = src.readUtf8Line() ?: break
                            when {
                                line.startsWith("data:") -> data.append(line.removePrefix("data:").trim())
                                line.isEmpty() && data.isNotEmpty() -> {
                                    val obj = runCatching { JSONObject(data.toString()) }.getOrNull()
                                    data = StringBuilder()
                                    if (obj != null) {
                                        val seq = obj.optLong("seq", lastSeq + 1)
                                        if (seq > lastSeq) { lastSeq = seq; onEvent(seq, obj) }
                                        val status = obj.optString("status")
                                        if (status in listOf("done", "failed", "cancelled")) {
                                            return@withContext JSONObject().put("success", status == "done")
                                                .put("lastSeq", lastSeq).put("event", obj)
                                        }
                                    }
                                }
                                // ":" heartbeat lines ignored — connection stays alive
                            }
                        }
                    }
                } catch (e: Exception) { lastErr = e.message ?: "stream error" }
                kotlinx.coroutines.delay((500L * attempts).coerceAtMost(5000L)) // reconnect, resume by seq
            }
            JSONObject().put("success", false).put("lastSeq", lastSeq)
                .put("error", scrub("Bridge stream interrupted after reconnects: $lastErr", token))
        }

    suspend fun git(
        baseUrl: String, token: String, projectId: String, employeeId: String,
        action: String, url: String, message: String
    ): JSONObject {
        val body = JSONObject().put("projectId", projectId).put("action", action)
        if (employeeId.isNotBlank()) body.put("employeeId", employeeId)
        if (url.isNotBlank()) body.put("url", url)
        if (message.isNotBlank()) body.put("message", message)
        // Clone/commit can take a while.
        return request("POST", baseUrl, token, "/git", jsonBody = body, timeoutMs = 300_000L)
    }
}
