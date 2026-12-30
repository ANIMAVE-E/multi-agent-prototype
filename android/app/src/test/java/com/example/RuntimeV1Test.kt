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
        assertTrue(m.contains("max_employees=20"))
        assertTrue(m.contains("truncated, full via site_access"))
        val words = m.split(Regex("\\s+")).size
        assertTrue("leader manifest words=$words", words in 60..260)
        val e = AgentRuntime.employeeManifest(emp("helper"), "Main Agent")
        assertFalse(e.contains("app_action"))
        assertTrue(e.contains("internal artifacts"))
    }

    @Test fun datasheetAndReasoningVisibility() {
        val d = AgentRuntime.modelDatasheet(emp())
        assertTrue(d.contains("reasoning_visibility=summary"))
        assertTrue(d.contains("effort=High"))
        assertEquals("none", AgentRuntime.reasoningVisibility("Meta"))
    }

    @Test fun consentAndLimits() {
        assertTrue(AgentRuntime.consentRequired("delete_employee", false))
        assertFalse(AgentRuntime.consentRequired("delete_employee", true))
        assertFalse(AgentRuntime.consentRequired("open_section", false))
        assertNotNull(AgentRuntime.limitError(20, 0, 0))
        assertNotNull(AgentRuntime.limitError(0, 13, 0))
        assertNotNull(AgentRuntime.limitError(0, 0, 200001))
        assertNull(AgentRuntime.limitError(1, 1, 100))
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
