package com.example.data.repository

import com.example.data.local.AgentEntity
import com.example.data.local.ArtifactEntity
import com.example.data.local.McpServerEntity
import com.example.data.local.RunTraceEntity
import org.json.JSONArray
import org.json.JSONObject

/** Runtime physics + factual capability information. No directives. */
object AgentRuntime {
    const val MAX_EMPLOYEES = 20
    const val MAX_STEPS = 12
    const val RUN_TOKEN_BUDGET = 200_000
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

    fun leaderManifest(leader: AgentEntity, employees: List<AgentEntity>, mcp: List<McpServerEntity>): String {
        val roster = if (employees.isEmpty()) "none" else employees.joinToString("; ") { modelDatasheet(it) }
        val mcpText = if (mcp.isEmpty()) "none" else mcp.joinToString("; ") { "${it.name}(${it.discoveredToolsPreview.ifBlank { it.transport }})" }
        return "Identity: ${leader.name}, Leader, ${leader.provider}/${leader.selectedModel.ifBlank { "unset" }}, effort=${leader.thinkingEffort}, reasoning_visibility=${reasoningVisibility(leader.provider)}.\n" +
            "Capability & Access Manifest: authority=create/update/delete Employees, assign tasks, publish artifacts, app actions, MCP, output window. " +
            "Employees: $roster. MCP: $mcpText.\n" +
            "Functions: create_employee(name,role,model,effort required choices), update_employee, delete_employee(confirm), give_task_to_agent(max_steps), " +
            "inspect_run, continue_run, create_artifact, publish_artifact, show_output, draw_diagram, draw_chart, site_access, mcp_call, app_action, plan_pipeline, run_pipeline.\n" +
            "Output facts: show_output/draw_diagram/draw_chart render in-chat cards; html/react content renders a Preview/Code card; diagram content is node/edge lines; " +
            "text alone is text. Artifact visibility: internal is Leader-visible only, published is user-visible. Run trace records steps/tokens/status under run_id.\n" +
            "Limits: max_employees=$MAX_EMPLOYEES, max_steps=$MAX_STEPS, run_token_budget=$RUN_TOKEN_BUDGET. Destructive actions carry confirm=true after user consent."
    }

    fun employeeManifest(emp: AgentEntity, leaderName: String): String =
        "Identity: ${emp.name}, ${emp.role}, ${emp.provider}/${emp.selectedModel.ifBlank { "unset" }}, effort=${emp.thinkingEffort}, Leader=$leaderName.\n" +
        (if (emp.persona.isNotBlank()) "Persona: ${emp.persona.trim()}\n" else "") +
        (if (emp.customContext.isNotBlank()) "Context: ${emp.customContext.trim()}\n" else "") +
        "Capability & Access Manifest: authority=output window, internal artifacts, MCP. Functions: create_artifact, show_output, draw_diagram, draw_chart, mcp_call. " +
        "Output facts: html/react renders Preview/Code card, diagram content is node/edge lines, text alone is text. Limits: max_steps=$MAX_STEPS."

    fun consentRequired(action: String, confirmed: Boolean): Boolean =
        action in setOf("delete_employee", "delete_chat", "clear_chat") && !confirmed

    fun limitError(employeeCount: Int, steps: Int, tokens: Int): String? = when {
        employeeCount >= MAX_EMPLOYEES -> "max_employees limit reached ($MAX_EMPLOYEES)"
        steps > MAX_STEPS -> "max_steps limit reached ($MAX_STEPS)"
        tokens > RUN_TOKEN_BUDGET -> "run_token_budget limit reached ($RUN_TOKEN_BUDGET)"
        else -> null
    }

    fun traceJson(runId: String, steps: List<RunTraceEntity>): String {
        val arr = JSONArray()
        steps.sortedBy { it.stepIndex }.forEach { s ->
            arr.put(JSONObject().put("step", s.stepIndex).put("actor", s.actor).put("action", s.action)
                .put("status", s.status).put("detail", s.detail).put("tokens", s.tokens).put("at", s.createdAt))
        }
        return JSONObject().put("run_id", runId).put("steps", arr)
            .put("max_steps", MAX_STEPS).put("token_budget", RUN_TOKEN_BUDGET).toString()
    }

    fun artifactJson(a: ArtifactEntity): String = JSONObject()
        .put("artifact_id", a.id).put("type", a.type).put("title", a.title)
        .put("visibility", a.visibility).put("version", a.version)
        .put("provenance", a.provenance).put("path", a.path).toString()

    fun publishedCardJson(a: ArtifactEntity): String = JSONObject()
        .put("kind", a.type).put("title", a.title).put("content", a.content)
        .put("url", "").put("artifact_id", a.id).toString()
}
