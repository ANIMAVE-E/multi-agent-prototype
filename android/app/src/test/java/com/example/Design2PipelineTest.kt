package com.example

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AgentEntity
import com.example.data.local.AppDatabase
import com.example.data.local.AppPreferences
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatThreadEntity
import com.example.data.local.McpServerEntity
import com.example.data.local.ModelEntryEntity
import com.example.data.local.PipelineRunEntity
import com.example.data.local.TelemetryEventEntity
import com.example.data.network.EndpointClient
import com.example.data.pipeline.CardExecutionStatus
import com.example.data.pipeline.PipelinePlanner
import com.example.data.pipeline.PipelineRunner
import com.example.data.pipeline.RebalancerEngine
import com.example.data.pipeline.SharedContextCache
import com.example.data.repository.MultiAgentRepository
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.MonitorScreen
import com.example.ui.theme.MultiAgentTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w354dp-h780dp-xhdpi")
class Design2PipelineTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var prefs: AppPreferences

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefs = AppPreferences(context)
    }

    @After
    fun teardown() {
        db.close()
    }

    private fun readBody(request: okhttp3.Request): String {
        val buf = Buffer()
        request.body?.writeTo(buf)
        return buf.readUtf8()
    }

    private fun okOpenAiJson(
        req: okhttp3.Request,
        content: String,
        toolCalls: JSONArray? = null,
        promptTok: Int = 20,
        completionTok: Int = 10
    ): Response {
        val msg = JSONObject().put("role", "assistant")
        if (toolCalls != null) {
            msg.put("content", content.ifBlank { JSONObject.NULL })
            msg.put("tool_calls", toolCalls)
        } else {
            msg.put("content", content)
        }
        val body = JSONObject()
            .put("choices", JSONArray().put(JSONObject().put("message", msg)))
            .put("usage", JSONObject().put("prompt_tokens", promptTok).put("completion_tokens", completionTok))
            .toString()
        return Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    private fun sampleTeam(): List<AgentEntity> = listOf(
        AgentEntity(
            id = "main-agent",
            name = "Main Agent",
            role = "Leader",
            iconType = "cpu",
            provider = "OpenAI",
            baseUrl = "https://mock.main/v1",
            apiKey = "k-main",
            selectedModel = "gpt-main",
            thinkingEffort = "Low",
            sortOrder = 0,
            isDefault = true
        ),
        AgentEntity(
            id = "emp-1",
            name = "Analyst",
            role = "Employee",
            iconType = "sparkle",
            provider = "OpenAI",
            baseUrl = "https://mock.emp1/v1",
            apiKey = "k-1",
            selectedModel = "emp1-default-model",
            thinkingEffort = "Medium",
            persona = "Concise financial analyst",
            customContext = "Focus on numeric summaries",
            sortOrder = 1
        ),
        AgentEntity(
            id = "emp-2",
            name = "Coder",
            role = "Employee",
            iconType = "split",
            provider = "OpenAI",
            baseUrl = "https://mock.emp2/v1",
            apiKey = "k-2",
            selectedModel = "emp2-default-model",
            thinkingEffort = "High",
            persona = "Strict Kotlin reviewer",
            customContext = "Produce valid JSON",
            sortOrder = 2
        )
    )

    @Test
    fun smallTaskBypass_repliesDirectlyWithZeroPipelineOrEmployees() = runTest {
        val employeeCalls = AtomicInteger(0)
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                if (req.url.host.startsWith("mock.emp")) {
                    employeeCalls.incrementAndGet()
                }
                okOpenAiJson(req, "Hello! How can I help?")
            })
            .build()

        val team = sampleTeam()
        db.agentDao().upsertAll(team)
        val thread = ChatThreadEntity("t-small", "New chat", "main-agent", 10L, 10L)
        db.chatDao().upsertThread(thread)

        val repo = MultiAgentRepository(db, prefs, EndpointClient(mockHttp))
        val outcome = repo.sendMessageWithDelegation(thread, team[0], team, "hi")

        assertEquals("AGENT", outcome.replyMessage.senderType)
        assertEquals("Hello! How can I help?", outcome.replyMessage.content)
        assertNull(outcome.replyMessage.diagramJson)
        assertEquals(0, employeeCalls.get())
        assertEquals(0, repo.pipelineRuns.first().size)
    }

    @Test
    fun planner_detectsCyclesMissingDuplicatesAndComputesCriticalPath() {
        val team = sampleTeam()
        val cycleJson = """
            {"tasks":[
              {"id":"a","owner":"Analyst","dependsOn":["b"],"instruction":"Step A"},
              {"id":"b","owner":"Coder","dependsOn":["a"],"instruction":"Step B"}
            ]}
        """.trimIndent()
        val (cyclePacks, _) = PipelinePlanner.parsePlanJson(cycleJson)
        val cycleRes = PipelinePlanner.validateAndAnalyze(cyclePacks, team)
        assertFalse(cycleRes.valid)
        assertTrue(cycleRes.errors.any { it.contains("cycle", ignoreCase = true) })

        val badRefsJson = """
            {"tasks":[
              {"id":"dup","owner":"Analyst","dependsOn":["ghost"],"instruction":"Step 1"},
              {"id":"dup","owner":"UnknownPerson","instruction":"Step 2"}
            ]}
        """.trimIndent()
        val (badPacks, _) = PipelinePlanner.parsePlanJson(badRefsJson)
        val badRes = PipelinePlanner.validateAndAnalyze(badPacks, team)
        assertFalse(badRes.valid)
        assertTrue(badRes.errors.any { it.contains("Duplicate card ID") })
        assertTrue(badRes.errors.any { it.contains("missing card 'ghost'") })
        assertTrue(badRes.errors.any { it.contains("does not match any agent") })

        val goodJson = """
            {"tasks":[
              {"id":"fetch","title":"Fetch Specs","owner":"Analyst","area":"data","instruction":"Gather data"},
              {"id":"lint","title":"Lint Code","owner":"Coder","area":"code","instruction":"Check lint"},
              {"id":"merge","title":"Final Merge","owner":"Coder","dependsOn":["fetch","lint"],"area":"code","instruction":"Merge"}
            ]}
        """.trimIndent()
        val (goodPacks, parseErr) = PipelinePlanner.parsePlanJson(goodJson)
        assertNull(parseErr)
        val goodRes = PipelinePlanner.validateAndAnalyze(goodPacks, team)
        assertTrue(goodRes.valid)
        assertEquals(listOf("fetch", "lint"), goodRes.readyCardIds)
        assertEquals(2, goodRes.layers.size)
        assertEquals(2, goodRes.criticalPathIds.size)
        assertEquals("merge", goodRes.criticalPathIds.last())
    }

    @Test
    fun bigTaskPipeline_executesParallelAcrossAreasAppliesTierOverridesAndPersistsMonitorAndDiagram() = runTest {
        val activeEmpCalls = AtomicInteger(0)
        val observedPeak = AtomicInteger(0)
        val activeByArea = java.util.concurrent.ConcurrentHashMap<String, AtomicInteger>()
        var areaOverlapDetected = false
        val capturedModels = java.util.Collections.synchronizedList(mutableListOf<String>())
        val mainTurnCount = AtomicInteger(0)

        val planTasksJson = """
            {"tasks":[
              {"id":"t1","title":"Research Data","owner":"Analyst","tier":"FAST","area":"research","instruction":"Return concise research notes"},
              {"id":"t2","title":"Build Schema","owner":"Coder","modelOverride":"coder-override-v2","effortOverride":"High","area":"backend","instruction":"Return schema JSON","outputSchema":"{\"table\":\"string\"}"},
              {"id":"t3","title":"Same Area Followup","owner":"Analyst","tier":"POWER","area":"research","instruction":"Extra research task"},
              {"id":"t4","title":"Integrate","owner":"Coder","dependsOn":["t1","t2"],"area":"backend","allowedTools":["Docs MCP"],"instruction":"Integrate both outputs"}
            ]}
        """.trimIndent()

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val host = req.url.host
                val reqJson = JSONObject(readBody(req))

                if (host == "mock.main") {
                    val turn = mainTurnCount.incrementAndGet()
                    when (turn) {
                        1 -> {
                            val tc = JSONArray().put(
                                JSONObject()
                                    .put("id", "call_plan")
                                    .put("type", "function")
                                    .put(
                                        "function",
                                        JSONObject()
                                            .put("name", "plan_pipeline")
                                            .put("arguments", planTasksJson)
                                    )
                            )
                            okOpenAiJson(req, "", tc)
                        }
                        2 -> {
                            val tc = JSONArray().put(
                                JSONObject()
                                    .put("id", "call_run")
                                    .put("type", "function")
                                    .put(
                                        "function",
                                        JSONObject()
                                            .put("name", "run_pipeline")
                                            .put("arguments", """{"maxConcurrency":6}""")
                                    )
                            )
                            okOpenAiJson(req, "", tc)
                        }
                        else -> okOpenAiJson(req, "Pipeline finished and merged all 4 cards cleanly.")
                    }
                } else {
                    val model = reqJson.optString("model")
                    capturedModels.add(model)
                    val sysMsg = reqJson.getJSONArray("messages").getJSONObject(0).getString("content")
                    val usrMsg = reqJson.getJSONArray("messages").getJSONObject(1).getString("content")

                    // Check area lock via "Area: <area>" line
                    val areaMatch = Regex("Area:\\s*(\\S+)").find(usrMsg)?.groupValues?.get(1).orEmpty()
                    val areaCounter = if (areaMatch.isNotEmpty()) activeByArea.computeIfAbsent(areaMatch) { AtomicInteger(0) } else null
                    if (areaCounter != null && areaCounter.incrementAndGet() > 1) {
                        areaOverlapDetected = true
                    }

                    val nowActive = activeEmpCalls.incrementAndGet()
                    observedPeak.updateAndGet { maxOf(it, nowActive) }
                    Thread.sleep(60L)
                    activeEmpCalls.decrementAndGet()
                    areaCounter?.decrementAndGet()

                    val reply = when {
                        usrMsg.contains("Task [t2]") -> """{"table":"users"}"""
                        usrMsg.contains("Task [t4]") -> {
                            // Verify scoped MCP tool was injected for t4
                            assertTrue(sysMsg.contains("Docs MCP"))
                            assertTrue(usrMsg.contains("Upstream dependency results"))
                            "Integrated final output"
                        }
                        else -> "Research ready"
                    }
                    okOpenAiJson(req, reply, promptTok = 30, completionTok = 15)
                }
            })
            .build()

        val team = sampleTeam()
        db.agentDao().upsertAll(team)
        db.modelEntryDao().upsertAll(
            listOf(
                ModelEntryEntity("emp-1", "analyst-fast", "Light & cheap", testStatus = "WORKING", latencyMs = 120L),
                ModelEntryEntity("emp-1", "analyst-power", "Best overall", testStatus = "WORKING", latencyMs = 800L)
            )
        )
        db.mcpDao().upsert(
            McpServerEntity(
                id = "mcp-docs",
                name = "Docs MCP",
                transport = "STREAMABLE_HTTP",
                serverUrl = "https://mcp.docs/rpc",
                isEnabled = true,
                connectionStatus = "CONNECTED",
                discoveredToolsCount = 1,
                discoveredToolsPreview = "search_docs"
            )
        )
        val thread = ChatThreadEntity("t-big", "Big Task", "main-agent", 10L, 10L)
        db.chatDao().upsertThread(thread)

        val repo = MultiAgentRepository(db, prefs, EndpointClient(mockHttp))
        val outcome = repo.sendMessageWithDelegation(thread, team[0], team, "Build complete research and backend module")

        assertEquals("AGENT", outcome.replyMessage.senderType)
        assertTrue(outcome.replyMessage.content.contains("Pipeline finished"))
        assertNotNull(outcome.replyMessage.diagramJson)
        val diagram = JSONObject(outcome.replyMessage.diagramJson!!)
        assertEquals(4, diagram.getJSONArray("nodes").length())

        // Parallel peak >= 2 across different areas, while same-area lock prevented overlap
        assertTrue("Expected parallel peak >= 2, got ${observedPeak.get()}", observedPeak.get() >= 2)
        assertFalse("Area lock should prevent concurrent execution in same area", areaOverlapDetected)

        // Ephemeral tiering & Main override worked without modifying DB agents!
        assertTrue(capturedModels.contains("analyst-fast"))
        assertTrue(capturedModels.contains("analyst-power"))
        assertTrue(capturedModels.contains("coder-override-v2"))
        assertEquals("emp1-default-model", db.agentDao().getById("emp-1")!!.selectedModel)
        assertEquals("emp2-default-model", db.agentDao().getById("emp-2")!!.selectedModel)

        // PipelineRun persisted for Monitor
        val runs = repo.pipelineRuns.first()
        assertEquals(1, runs.size)
        assertEquals(4, runs[0].totalCards)
        assertEquals(4, runs[0].completedCards)
        assertEquals("COMPLETED", runs[0].status)
    }

    @Test
    fun checker_retriesWithFailingCheckUpTo2ThenEscalatesPowerAndNeverRetriesProviderError() = runTest {
        val attemptsByCard = java.util.concurrent.ConcurrentHashMap<String, AtomicInteger>()
        val capturedModelsForRetryCard = mutableListOf<String>()
        val retryPrompts = mutableListOf<String>()

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val reqJson = JSONObject(readBody(req))
                val usrMsg = reqJson.getJSONArray("messages").getJSONObject(1).getString("content")
                val model = reqJson.optString("model")

                when {
                    usrMsg.contains("Task [c_retry]") -> {
                        val n = attemptsByCard.computeIfAbsent("c_retry") { AtomicInteger(0) }.incrementAndGet()
                        capturedModelsForRetryCard.add(model)
                        retryPrompts.add(usrMsg)
                        if (n <= 2) {
                            // Fails JSON schema on initial (1) and retry 1 (2) -> succeeds on retry 2 (3)
                            okOpenAiJson(req, "plain text without json")
                        } else {
                            okOpenAiJson(req, """{"status":"ok"}""")
                        }
                    }
                    usrMsg.contains("Task [c_escalate]") -> {
                        attemptsByCard.computeIfAbsent("c_escalate") { AtomicInteger(0) }.incrementAndGet()
                        capturedModelsForRetryCard.add("esc:$model")
                        if (model == "analyst-power") {
                            okOpenAiJson(req, """{"escalated":true}""")
                        } else {
                            okOpenAiJson(req, "bad draft")
                        }
                    }
                    usrMsg.contains("Task [c_provider_err]") -> {
                        attemptsByCard.computeIfAbsent("c_provider_err") { AtomicInteger(0) }.incrementAndGet()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(500)
                            .message("Internal Server Error")
                            .body("""{"error":{"message":"Provider outage"}}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    else -> okOpenAiJson(req, "ok")
                }
            })
            .build()

        val team = sampleTeam()
        val models = listOf(
            ModelEntryEntity("emp-1", "analyst-fast", "Light & cheap", testStatus = "WORKING", latencyMs = 100L),
            ModelEntryEntity("emp-1", "analyst-power", "Best overall", testStatus = "WORKING", latencyMs = 600L)
        )
        val planJson = """
            {"tasks":[
              {"id":"c_retry","title":"Retry Card","owner":"Analyst","tier":"FAST","area":"a1","instruction":"Produce JSON","outputSchema":"{\"status\":\"ok\"}","checklist":["valid json"]},
              {"id":"c_escalate","title":"Escalate Card","owner":"Analyst","tier":"FAST","area":"a2","instruction":"Escalate if needed","outputSchema":"{\"escalated\":true}"},
              {"id":"c_provider_err","title":"Error Card","owner":"Coder","area":"a3","instruction":"Should fail on 500"}
            ]}
        """.trimIndent()
        val (packs, _) = PipelinePlanner.parsePlanJson(planJson)
        val validation = PipelinePlanner.validateAndAnalyze(packs, team)
        val cache = SharedContextCache()
        val runner = PipelineRunner(EndpointClient(mockHttp), cache)

        val outcome = runner.execute(
            threadId = "t-check",
            leaderName = "Main Agent",
            validation = validation,
            agents = team,
            allModels = models,
            mcpServers = emptyList()
        )

        val retryRes = outcome.summary.cards.first { it.pack.id == "c_retry" }
        assertEquals(CardExecutionStatus.COMPLETED, retryRes.status)
        assertEquals(2, retryRes.retryCount)
        assertFalse(retryRes.escalated)
        assertTrue(retryPrompts[1].contains("PREVIOUS DRAFT FAILED CHECKLIST"))

        val escRes = outcome.summary.cards.first { it.pack.id == "c_escalate" }
        assertEquals(CardExecutionStatus.COMPLETED, escRes.status)
        assertEquals(2, escRes.retryCount)
        assertTrue(escRes.escalated)
        assertEquals("POWER", escRes.tierUsed)
        assertEquals(4, attemptsByCard["c_escalate"]!!.get()) // 1 initial + 2 retries + 1 Power escalation

        val errRes = outcome.summary.cards.first { it.pack.id == "c_provider_err" }
        assertEquals(CardExecutionStatus.FAILED_PROVIDER, errRes.status)
        assertEquals(0, errRes.retryCount)
        assertEquals(1, attemptsByCard["c_provider_err"]!!.get()) // NEVER quality-retried!
    }

    @Test
    fun exactHashLruCache_reusesIdenticalResultAndChatbotRoutesAbout90Percent() = runTest {
        val directCalls = AtomicInteger(0)
        val chatbotCalls = AtomicInteger(0)

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                if (req.url.host == "bot.emp1") {
                    val payload = JSONObject(readBody(req))
                    assertEquals("Main Agent", payload.getString("leader"))
                    chatbotCalls.incrementAndGet()
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"reply":"bot-ok"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    directCalls.incrementAndGet()
                    okOpenAiJson(req, "direct-ok")
                }
            })
            .build()

        val empWithBot = sampleTeam()[1].copy(chatbotLink = "https://bot.emp1/hook", chatbotVerified = true)
        val team = listOf(sampleTeam()[0], empWithBot)
        val cache = SharedContextCache(maxEntries = 16)
        val runner = PipelineRunner(EndpointClient(mockHttp), cache)

        // Run identical card twice -> second run MUST hit exact-hash cache with zero network calls
        val planJson = """{"tasks":[{"id":"cached_1","title":"Cached","owner":"Analyst","instruction":"Same task"}]}"""
        val (packs, _) = PipelinePlanner.parsePlanJson(planJson)
        val validation = PipelinePlanner.validateAndAnalyze(packs, team)

        val firstOutcome = runner.execute("t-cache", "Main Agent", validation, team, emptyList(), emptyList())
        assertEquals(0, firstOutcome.summary.cacheHits)
        assertEquals(1, firstOutcome.summary.cacheMisses)
        assertEquals(1, chatbotCalls.get() + directCalls.get())

        val secondOutcome = runner.execute("t-cache", "Main Agent", validation, team, emptyList(), emptyList())
        assertEquals(1, secondOutcome.summary.cacheHits)
        assertEquals(0, secondOutcome.summary.cacheMisses)
        assertEquals(1, chatbotCalls.get() + directCalls.get()) // zero additional HTTP calls!

        // Now run 10 distinct instructions -> ~90% (9 out of 10) go via chatbot bridge
        chatbotCalls.set(0)
        directCalls.set(0)
        val counter = AtomicInteger(0)
        val runner10 = PipelineRunner(EndpointClient(mockHttp), SharedContextCache(), chatbotAttemptsCounter = counter)
        for (i in 1..10) {
            val single = PipelinePlanner.validateAndAnalyze(
                PipelinePlanner.parsePlanJson("""{"tasks":[{"id":"job_$i","owner":"Analyst","instruction":"Unique task $i"}]}""").first,
                team
            )
            runner10.execute("t-bot", "Main Agent", single, team, emptyList(), emptyList())
        }
        assertEquals(9, chatbotCalls.get())
        assertEquals(1, directCalls.get())
    }

    @Test
    fun monitorAndDiagramUi_showHonestZeroWhenIdleRealMetricsWhenPopulatedAndReadOnlyRebalancer() {
        val team = sampleTeam()
        val emptySuggestions = RebalancerEngine.analyze(team, emptyList(), emptyList(), emptyList())
        assertTrue(emptySuggestions.isEmpty())

        // Render Monitor with 0 events -> honest zeroes & no Rebalancer card
        composeRule.setContent {
            MultiAgentTheme(darkTheme = true) {
                Box(modifier = Modifier.size(width = 354.dp, height = 780.dp)) {
                    MonitorScreen(
                        agents = team,
                        allModels = emptyList(),
                        allMessages = emptyList(),
                        telemetry = emptyList(),
                        pipelineRuns = emptyList(),
                        onOpenDrawer = {},
                        onOpenCall = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("monitor_pipeline_summary_card").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("0x").fetchSemanticsNodes().isNotEmpty())
        assertEquals(0, composeRule.onAllNodesWithText("Rebalancer suggestions (read-only)").fetchSemanticsNodes().size)
    }

    @Test
    fun chatDiagramWindow_rendersDiagramOnlyWithoutEditingOrButtons() {
        val team = sampleTeam()
        val diagramJson = """
            {
              "nodes":[
                {"id":"t1","title":"Fetch","owner":"Analyst","layer":0,"status":"DONE","isCritical":true},
                {"id":"t2","title":"Merge","owner":"Coder","layer":1,"status":"DONE","isCritical":true}
              ],
              "edges":[{"from":"t1","to":"t2"}],
              "criticalPath":["t1","t2"]
            }
        """.trimIndent()
        val messages = listOf(
            ChatMessageEntity("m1", "t1", "USER", "main-agent", content = "Run task", createdAt = 1L),
            ChatMessageEntity(
                id = "m2",
                threadId = "t1",
                senderType = "AGENT",
                agentId = "main-agent",
                agentLabel = "Leader",
                modelId = "gpt-main",
                content = "All done.",
                diagramJson = diagramJson,
                createdAt = 2L
            )
        )
        composeRule.setContent {
            MultiAgentTheme(darkTheme = true) {
                Box(modifier = Modifier.size(width = 354.dp, height = 780.dp)) {
                    ChatScreen(
                        agents = team,
                        activeAgent = team[0],
                        messages = messages,
                        isSending = false,
                        prefillText = null,
                        onPrefillConsumed = {},
                        onOpenDrawer = {},
                        onOpenCall = {},
                        onSelectAgent = {},
                        onOpenAgentSettings = {},
                        onSendMessage = { _, _, _ -> }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_pipeline_diagram_window").assertIsDisplayed()
        composeRule.onNodeWithText("Fetch").assertIsDisplayed()
        composeRule.onNodeWithText("Merge").assertIsDisplayed()
        composeRule.onNodeWithText("All done.").assertIsDisplayed()
    }

    @Test
    fun monitorPopulatedNumbers_showRealPipelineRetriesCacheAndReadOnlyRebalancer() = runTest {
        val team = sampleTeam()
        db.agentDao().upsertAll(team)
        val workingModels = listOf(
            ModelEntryEntity("emp-1", "emp1-better-model", "Best overall", testStatus = "WORKING", latencyMs = 200L)
        )
        val events = listOf(
            TelemetryEventEntity(
                id = 1L,
                agentId = "emp-1",
                modelId = "emp1-default-model",
                callType = "PIPELINE_CARD",
                success = true,
                statusCode = 200,
                latencyMs = 500L,
                promptTokens = 400,
                completionTokens = 150,
                wasDelegated = true,
                retryCount = 2,
                escalated = true,
                cacheHit = false,
                tierUsed = "POWER",
                timestamp = 1000L
            ),
            TelemetryEventEntity(
                id = 2L,
                agentId = "emp-2",
                modelId = "emp2-default-model",
                callType = "PIPELINE_CARD",
                success = true,
                statusCode = 200,
                latencyMs = 0L,
                promptTokens = 0,
                completionTokens = 0,
                wasDelegated = true,
                retryCount = 0,
                cacheHit = true,
                tierUsed = "SPECIALIST",
                timestamp = 1001L
            )
        )
        val runs = listOf(
            PipelineRunEntity(
                id = "run-1",
                threadId = "t-big",
                totalCards = 3,
                completedCards = 3,
                failedCards = 0,
                retriesTotal = 2,
                escalationsTotal = 1,
                cacheHits = 1,
                cacheMisses = 2,
                parallelPeak = 3,
                totalTokens = 550,
                durationMs = 800L,
                status = "COMPLETED",
                createdAt = 1002L
            )
        )

        val suggestions = RebalancerEngine.analyze(team, workingModels, events, runs)
        assertTrue(suggestions.isNotEmpty())
        assertEquals("emp-1", suggestions.first().agentId)
        // Rebalancer MUST NEVER mutate saved agent config
        assertEquals("emp1-default-model", db.agentDao().getById("emp-1")!!.selectedModel)

        composeRule.setContent {
            MultiAgentTheme(darkTheme = true) {
                Box(modifier = Modifier.size(width = 354.dp, height = 780.dp)) {
                    MonitorScreen(
                        agents = team,
                        allModels = workingModels,
                        allMessages = emptyList(),
                        telemetry = events,
                        pipelineRuns = runs,
                        onOpenDrawer = {},
                        onOpenCall = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("monitor_pipeline_summary_card").assertIsDisplayed()
        composeRule.onNodeWithTag("monitor_rebalancer_card").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("3x").fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithText("Rebalancer suggestions (read-only)").fetchSemanticsNodes().isNotEmpty())
    }
}
