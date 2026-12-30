package com.example.data.repository

import com.example.data.local.AgentEntity
import com.example.data.local.ArtifactEntity
import com.example.data.local.McpServerEntity
import com.example.data.local.ProviderPool
import com.example.data.local.ProviderPoolEntry
import com.example.data.local.RunTraceEntity
import org.json.JSONArray
import org.json.JSONObject

/** Runtime physics + factual capability information. No directives. */
object AgentRuntime {
    // No token limit, no fixed maximum agents, no step cap (user direction).
    // Capacity is live information; work queues in waves when slots are full.
    @Volatile var guardMode: String = "warn" // warn (default) | pause (explicit only)
    @Volatile var checkerMode: String = "advisory" // advisory (default) | enforce
    @Volatile var intervention: String = "" // "", pause, cancel, steer:<text>
    @Volatile var runPriority: String = "normal"
    const val PERSONA_PREVIEW_CHARS = 60

    fun reasoningVisibility(provider: String): String = when (provider.lowercase()) {
        "anthropic", "openai", "google gemini", "gemini" -> "summary"
        "meta" -> "none"
        else -> "provider-dependent"
    }

    fun modelDatasheet(agent: AgentEntity): String =
        "${agent.name}: role=${agent.role}, provider=${agent.provider}, model=${agent.selectedModel.ifBlank { "unset" }}, " +
        "effort=${agent.thinkingEffort}, configured=${agent.isConfigured}, chatbot=${agent.chatbotLink.isNotBlank()}, " +
        "reasoning_visibility=${reasoningVisibility(agent.provider)}, cost=provider-priced, context=model-dependent" +
        (if (agent.persona.isNotBlank()) ", persona=${agent.persona.take(PERSONA_PREVIEW_CHARS)}" +
            (if (agent.persona.length > PERSONA_PREVIEW_CHARS) "…[truncated, full via site_access]" else "") else "")

    fun leaderManifest(leader: AgentEntity, employees: List<AgentEntity>, mcp: List<McpServerEntity>, pool: List<ProviderPoolEntry> = emptyList()): String {
        val roster = if (employees.isEmpty()) "none" else employees.joinToString("; ") { modelDatasheet(it) }
        val mcpText = if (mcp.isEmpty()) "none" else mcp.joinToString("; ") { "${it.name}(${it.discoveredToolsPreview.ifBlank { it.transport }})" }
        return "Identity: ${leader.name}, Leader, ${leader.provider}/${leader.selectedModel.ifBlank { "unset" }}, effort=${leader.thinkingEffort}, reasoning_visibility=${reasoningVisibility(leader.provider)}.\n" +
            "Capability & Access Manifest: authority=create/update/delete Employees, assign tasks, publish artifacts, app actions, MCP, output window. " +
            "Employees: $roster. MCP: $mcpText.\n" +
            "Provider key pool (user-added keys, masked; information only): ${ProviderPool.summary(pool)}. " +
            "pool_list reads the pool with model datasheets and saved test results; pool_models(provider, query) fetches/searches that provider live model list with pricing/context/free/capabilities and saves it; " +
            "pool_test_models(provider, models) pings models (256-token cap) and saves results; create_employee/update_employee with pool_provider (or provider matching a pooled provider) copies that pooled key/baseUrl/provider to the Employee, and several Employees can share one pooled key.\n" +
            "Functions: create_employee, update_employee, delete_employee, give_task_to_agent, inspect_run, continue_run, run_fork, " +
            "create_artifact, publish_artifact, artifact_list, artifact_get, artifact_fork, artifact_diff, blackboard_post, blackboard_read, peer_message, pool_list, pool_models, pool_test_models, " +
            "capacity_info, workspace_info, guard_set, tool_scope_set, show_output, draw_diagram, draw_chart, site_access, mcp_call, app_action, plan_pipeline, run_pipeline.\n" +
            "Output facts: show_output/draw_diagram/draw_chart render in-chat cards; html/react content renders a Preview/Code card; diagram content is node/edge lines; " +
            "text alone is text. Artifact visibility: internal is Leader-visible only, published is user-visible. Run trace records steps/tokens/status under run_id.\n" +
            "Capacity: no token limit, no fixed maximum agents; slots=${ArchCore.capacitySlots(Runtime.getRuntime().availableProcessors(), 256)} parallel by device facts, extra work queues in waves. " +
            "Guard mode=$guardMode (warn-only unless pause explicitly enabled), Checker=$checkerMode advisory unless enforce. Workspace: unavailable (AWS workspace is a later final phase). " +
            "Event log: append-only with sequence IDs, visible in Monitor; interventions and config changes are logged."
    }

    fun employeeManifest(emp: AgentEntity, leaderName: String): String =
        "Identity: ${emp.name}, ${emp.role}, ${emp.provider}/${emp.selectedModel.ifBlank { "unset" }}, effort=${emp.thinkingEffort}, Leader=$leaderName.\n" +
        (if (emp.persona.isNotBlank()) "Persona: ${emp.persona.trim()}\n" else "") +
        (if (emp.customContext.isNotBlank()) "Context: ${emp.customContext.trim()}\n" else "") +
        "Capability & Access Manifest: authority=output window, artifacts, MCP, blackboard, peer messaging. Functions: create_artifact, artifact_list, artifact_get, artifact_fork, artifact_diff, blackboard_post, blackboard_read, peer_message, capacity_info, workspace_info, show_output, draw_diagram, draw_chart, mcp_call. " +
        "Output facts: html/react renders Preview/Code card, diagram content is node/edge lines, text alone is text. No token limit; capacity queues in waves."

    fun traceJson(runId: String, steps: List<RunTraceEntity>): String {
        val arr = JSONArray()
        steps.sortedBy { it.stepIndex }.forEach { s ->
            arr.put(JSONObject().put("step", s.stepIndex).put("actor", s.actor).put("action", s.action)
                .put("status", s.status).put("detail", s.detail).put("tokens", s.tokens).put("at", s.createdAt))
        }
        return JSONObject().put("run_id", runId).put("steps", arr).toString()
    }

    fun artifactJson(a: ArtifactEntity): String = JSONObject()
        .put("artifact_id", a.id).put("type", a.type).put("title", a.title)
        .put("visibility", a.visibility).put("version", a.version)
        .put("provenance", a.provenance).put("path", a.path).put("bundle_id", a.bundleId).put("parent_id", a.parentId).put("author", a.author).put("content_hash", a.contentHash).toString()

    fun publishedCardJson(a: ArtifactEntity): String = JSONObject()
        .put("kind", a.type).put("title", a.title).put("content", a.content)
        .put("url", "").put("artifact_id", a.id).toString()
}
