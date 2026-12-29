package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AgentEntity
import com.example.data.local.AppDatabase
import com.example.data.local.AppPreferences
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatThreadEntity
import com.example.data.network.ApiFormat
import com.example.data.network.EndpointClient
import com.example.data.network.SimpleChatTurn
import com.example.data.repository.MultiAgentRepository
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatPayloadBuilderTest {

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

    private fun readRequestBody(request: okhttp3.Request): String {
        val buffer = Buffer()
        request.body?.writeTo(buffer)
        return buffer.readUtf8()
    }

    @Test
    fun sendingHiToMainAgentMetaMuse_buildsValidRuleFreePayloadWithUserRole() = runTest {
        var capturedUrl = ""
        var capturedJson: JSONObject? = null

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                capturedUrl = req.url.toString()
                capturedJson = JSONObject(readRequestBody(req))
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        """{"id":"resp-1","output_text":"Hello!","output":[{"type":"message","content":[{"type":"output_text","text":"Hello!"}]}],"usage":{"input_tokens":12,"output_tokens":2}}"""
                            .toResponseBody("application/json".toMediaType())
                    )
                    .build()
            })
            .build()

        val client = EndpointClient(baseClient = mockHttp)
        val repo = MultiAgentRepository(db = db, prefs = prefs, client = client)

        val mainAgent = AgentEntity(
            id = "main-agent",
            name = "Main Agent",
            role = "Leader",
            iconType = "cpu",
            provider = "Meta",
            baseUrl = "https://api.meta.ai/v1",
            apiKey = "test-key",
            selectedModel = "muse",
            thinkingEffort = "Low",
            sortOrder = 0,
            isDefault = true
        )
        val employee1 = AgentEntity(
            id = "agent-1",
            name = "Agent 1",
            role = "Employee",
            iconType = "sparkle",
            provider = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            apiKey = "emp-key",
            selectedModel = "gpt-4o-mini",
            thinkingEffort = "Low",
            sortOrder = 1
        )
        db.agentDao().upsertAll(listOf(mainAgent, employee1))

        val thread = ChatThreadEntity(
            id = "thread-hi",
            title = "New chat",
            targetAgentId = mainAgent.id,
            createdAt = 1000L,
            updatedAt = 1000L
        )
        db.chatDao().upsertThread(thread)

        val outcome = repo.sendMessageWithDelegation(
            thread = thread,
            activeAgent = mainAgent,
            allAgents = listOf(mainAgent, employee1),
            promptText = "hi"
        )

        assertEquals("AGENT", outcome.replyMessage.senderType)
        assertEquals("Hello!", outcome.replyMessage.content)
        assertEquals("https://api.meta.ai/v1/responses", capturedUrl)

        val payload = capturedJson!!
        assertEquals("muse", payload.getString("model"))
        val messages = payload.getJSONArray("input")
        assertEquals(2, messages.length())

        val roles = (0 until messages.length()).map { messages.getJSONObject(it).getString("role") }
        assertEquals(listOf("system", "user"), roles)
        assertEquals("hi", messages.getJSONObject(1).getString("content"))

        // Verify Main Agent system prompt stays rule-free (identity + access info only)
        val systemContent = messages.getJSONObject(0).getString("content")
        assertTrue(systemContent.contains("Identity: Main Agent"))
        assertTrue(systemContent.contains("Access:"))
        assertFalse(systemContent.contains("Answer clearly"))
        assertFalse(systemContent.contains("concisely"))
        assertFalse(systemContent.contains("orchestrating"))
    }

    @Test
    fun sendingHiWithCorruptedOrFilteredHistory_keepsOrderDropsEmptyAndIncludesCurrentUser() = runTest {
        var capturedJson: JSONObject? = null
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                capturedJson = JSONObject(readRequestBody(req))
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        """{"choices":[{"message":{"role":"assistant","content":"Ready."}}]}"""
                            .toResponseBody("application/json".toMediaType())
                    )
                    .build()
            })
            .build()

        val repo = MultiAgentRepository(db = db, prefs = prefs, client = EndpointClient(mockHttp))
        val empAgent = AgentEntity(
            id = "agent-1",
            name = "Agent 1",
            role = "Employee",
            iconType = "sparkle",
            provider = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            apiKey = "test-key",
            selectedModel = "gpt-4o-mini",
            thinkingEffort = "Low",
            sortOrder = 1
        )
        db.agentDao().upsert(empAgent)

        val thread = ChatThreadEntity("t-hist", "Chat", empAgent.id, 100L, 100L)
        db.chatDao().upsertThread(thread)
        db.chatDao().insertMessage(ChatMessageEntity("h1", thread.id, "USER", empAgent.id, content = "first", createdAt = 200L))
        db.chatDao().insertMessage(ChatMessageEntity("h2", thread.id, "AGENT", empAgent.id, content = "   ", createdAt = 300L)) // blank -> dropped
        db.chatDao().insertMessage(ChatMessageEntity("h3", thread.id, "ERROR", empAgent.id, content = "HTTP 400", createdAt = 400L)) // error -> dropped
        db.chatDao().insertMessage(ChatMessageEntity("h4", thread.id, "AGENT", empAgent.id, content = "first reply", createdAt = 500L))

        val outcome = repo.sendMessageWithDelegation(
            thread = thread,
            activeAgent = empAgent,
            allAgents = listOf(empAgent),
            promptText = "hi"
        )

        assertEquals("AGENT", outcome.replyMessage.senderType)
        val messages = capturedJson!!.getJSONArray("messages")
        val rolesAndContents = (0 until messages.length()).map {
            messages.getJSONObject(it).getString("role") to messages.getJSONObject(it).getString("content")
        }
        assertEquals(listOf("system", "user", "assistant", "user"), rolesAndContents.map { it.first })
        assertEquals("first", rolesAndContents[1].second)
        assertEquals("first reply", rolesAndContents[2].second)
        assertEquals("hi", rolesAndContents[3].second)
    }

    @Test
    fun allProviders_rejectSystemOnlyToolOnlyAndEmptyMessages() = runTest {
        var httpCalled = false
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                httpCalled = true
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()
        val client = EndpointClient(mockHttp)

        // Direct builder verification across all 3 formats
        for (format in ApiFormat.entries) {
            assertNull(client.buildPayloadForFormat(format, "m", emptyList(), 256))
            assertNull(
                client.buildPayloadForFormat(
                    format,
                    "m",
                    listOf(SimpleChatTurn("system", "Identity: Main Agent")),
                    256
                )
            )
            assertNull(
                client.buildPayloadForFormat(
                    format,
                    "m",
                    listOf(
                        SimpleChatTurn("system", "Identity"),
                        SimpleChatTurn("tool", "tool output"),
                        SimpleChatTurn("user", "   ")
                    ),
                    256
                )
            )
        }

        // Sending system-only or tool-only through sendChatCompletion must fail before hitting network
        val agent = AgentEntity(
            id = "main-agent",
            name = "Main Agent",
            role = "Leader",
            iconType = "cpu",
            provider = "Meta",
            baseUrl = "https://api.meta.ai/v1",
            apiKey = "k",
            selectedModel = "muse",
            thinkingEffort = "Low"
        )
        val sysOnlyRes = client.sendChatCompletion(agent, listOf(SimpleChatTurn("system", "Identity: Main Agent")))
        assertFalse(sysOnlyRes.success)
        assertFalse(httpCalled)

        val toolOnlyRes = client.sendChatCompletion(agent, listOf(SimpleChatTurn("tool", "result")))
        assertFalse(toolOnlyRes.success)
        assertFalse(httpCalled)

        // Valid payload for Anthropic & Gemini drops blanks and keeps user turn
        val anthropicPayload = client.buildPayloadForFormat(
            ApiFormat.ANTHROPIC,
            "claude-sonnet-4-20250514",
            listOf(
                SimpleChatTurn("system", "Identity: Agent"),
                SimpleChatTurn("user", "   "),
                SimpleChatTurn("user", "hi")
            ),
            512
        )!!
        assertEquals(1, anthropicPayload.getJSONArray("messages").length())
        assertEquals("user", anthropicPayload.getJSONArray("messages").getJSONObject(0).getString("role"))

        val geminiPayload = client.buildPayloadForFormat(
            ApiFormat.GEMINI_NATIVE,
            "gemini-2.5-flash",
            listOf(
                SimpleChatTurn("system", "Identity: Agent"),
                SimpleChatTurn("assistant", ""),
                SimpleChatTurn("user", "hi")
            ),
            512
        )!!
        assertEquals(1, geminiPayload.getJSONArray("contents").length())
        assertEquals("user", geminiPayload.getJSONArray("contents").getJSONObject(0).getString("role"))
    }
}
