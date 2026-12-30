package com.example

import com.example.data.local.AgentEntity
import com.example.data.local.ArtifactEntity
import com.example.data.local.RunTraceEntity
import com.example.data.repository.AgentRuntime
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RuntimeV1Test {
    private fun leader() = AgentEntity("main-agent","Main Agent","Leader","cpu","Meta","https://api.meta.ai/v1","k","muse-spark-1.1","Low")
    private fun emp(persona: String = "x".repeat(100)) =
        AgentEntity("e1","Alex","Employee","sparkle","Google Gemini","https://x","k","gemini-2.5-flash","High",persona=persona)

    @Test fun manifestIsInformationNotStrictRules() {
        val m = AgentRuntime.leaderManifest(leader(), listOf(emp()), emptyList())
        assertTrue(m.contains("Capability & Access Manifest"))
        assertFalse(m.contains("Use when"))
        assertFalse(m.contains("Work information"))
        assertFalse(m.lowercase().contains("you must"))
        assertTrue(m.contains("no token limit"))
        assertTrue(m.contains("no fixed maximum agents"))
        assertTrue(m.contains("truncated, full via site_access"))
        val words = m.split(Regex("\\s+")).size
        assertTrue("leader manifest words=$words", words in 60..260)
        val e = AgentRuntime.employeeManifest(emp("helper"), "Main Agent")
        assertFalse(e.contains("app_action"))
        assertTrue(e.contains("blackboard"))
    }

    @Test fun datasheetAndReasoningVisibility() {
        val d = AgentRuntime.modelDatasheet(emp())
        assertTrue(d.contains("reasoning_visibility=summary"))
        assertTrue(d.contains("effort=High"))
        assertEquals("none", AgentRuntime.reasoningVisibility("Meta"))
    }

    @Test fun noLimitsGuardWarnDefault() {
        // No token limit / max agents / consent gate; Guard warn-only default.
        assertEquals("warn", AgentRuntime.guardMode)
        assertEquals("advisory", AgentRuntime.checkerMode)
        val m = AgentRuntime.leaderManifest(leader(), listOf(emp()), emptyList())
        assertFalse(m.contains("max_employees="))
        assertFalse(m.contains("run_token_budget"))
        assertFalse(m.contains("consent"))
    }

    @Test fun traceAndArtifactPublish() {
        val steps = listOf(
            RunTraceEntity(runId="run-1",threadId="t",stepIndex=2,actor="Alex",action="artifact_internal",status="stored",createdAt=2),
            RunTraceEntity(runId="run-1",threadId="t",stepIndex=1,actor="Main",action="run_start",status="started",createdAt=1)
        )
        val json = JSONObject(AgentRuntime.traceJson("run-1", steps))
        assertEquals(1, json.getJSONArray("steps").getJSONObject(0).getInt("step"))
        val art = ArtifactEntity("art-1","t","html","Page","<html>hi</html>",provenance="Alex",visibility="internal",createdAt=1,updatedAt=1)
        assertEquals("internal", JSONObject(AgentRuntime.artifactJson(art)).getString("visibility"))
        val card = JSONObject(AgentRuntime.publishedCardJson(art.copy(visibility="published")))
        assertEquals("<html>hi</html>", card.getString("content"))
        assertEquals("art-1", card.getString("artifact_id"))
    }
}
