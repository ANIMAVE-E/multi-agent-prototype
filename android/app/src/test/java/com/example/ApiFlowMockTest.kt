package com.example

import com.example.data.local.AgentEntity
import com.example.data.network.EndpointClient
import com.example.data.network.SimpleChatTurn
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ApiFlowMockTest {

    private fun agent(base: String, key: String = "test-key", effort: String = "High") = AgentEntity(
        id = "main-agent", name = "Main Agent", role = "Leader", iconType = "cpu",
        provider = "OpenAI", baseUrl = base, apiKey = key,
        selectedModel = "mock-model", thinkingEffort = effort
    )

    /** Minimal one-shot HTTP mock. Returns port; captured request in [seen]. */
    private fun mockOnce(status: Int, body: String, seen: AtomicReference<String>): Int {
        val server = ServerSocket(0)
        thread(isDaemon = true) {
            server.use { srv ->
                srv.accept().use { sock ->
                    val input = sock.getInputStream()
                    val buf = StringBuilder()
                    val tmp = ByteArray(4096)
                    var contentLength = 0
                    // read headers
                    while (!buf.contains("\r\n\r\n")) {
                        val n = input.read(tmp); if (n <= 0) break
                        buf.append(String(tmp, 0, n, Charsets.UTF_8))
                    }
                    val head = buf.toString()
                    contentLength = Regex("Content-Length: (\\d+)", RegexOption.IGNORE_CASE)
                        .find(head)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    var bodyText = head.substringAfter("\r\n\r\n", "")
                    while (bodyText.toByteArray().size < contentLength) {
                        val n = input.read(tmp); if (n <= 0) break
                        bodyText += String(tmp, 0, n, Charsets.UTF_8)
                    }
                    seen.set(head + bodyText)
                    val bytes = body.toByteArray()
                    val resp = "HTTP/1.1 $status X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    sock.getOutputStream().apply { write(resp.toByteArray()); write(bytes); flush() }
                }
            }
        }
        return server.localPort
    }

    @Test
    fun chat_sendsEffortAndParsesContentArray() = runBlocking {
        val seen = AtomicReference("")
        val port = mockOnce(200, """{"choices":[{"message":{"content":[{"type":"text","text":"hello mock"}]}}],"usage":{"prompt_tokens":3,"completion_tokens":2}}""", seen)
        val base = "http://127.0.0.1:$port/v1/chat/completions"
        val res = EndpointClient().sendChatCompletion(agent(base), listOf(SimpleChatTurn("user", "hi")))
        assertTrue(res.error ?: "", res.success)
        assertEquals("hello mock", res.content)
        assertTrue(seen.get().contains("\"reasoning_effort\":\"high\""))
        assertTrue(seen.get().contains("Authorization: Bearer test-key"))
        assertTrue(seen.get().contains("POST /v1/chat/completions"))
    }

    @Test
    fun chat_blankKey_clearErrorNoCall() = runBlocking {
        val res = EndpointClient().sendChatCompletion(
            agent("https://api.openai.com/v1", key = ""), listOf(SimpleChatTurn("user", "hi"))
        )
        assertTrue(!res.success)
        assertTrue(res.error!!.contains("API key missing"))
    }

    @Test
    fun chat_http401_clearError() = runBlocking {
        val seen = AtomicReference("")
        val port = mockOnce(401, """{"error":{"message":"Incorrect API key provided"}}""", seen)
        val res = EndpointClient().sendChatCompletion(
            agent("http://127.0.0.1:$port/v1"), listOf(SimpleChatTurn("user", "hi"))
        )
        assertTrue(!res.success)
        assertEquals(401, res.statusCode)
        assertTrue(res.error!!.contains("Incorrect API key"))
    }

    @Test
    fun models_fetchParses() = runBlocking {
        val seen = AtomicReference("")
        val port = mockOnce(200, """{"data":[{"id":"mock-a"},{"id":"mock-b"}]}""", seen)
        val res = EndpointClient().fetchModels(agent("http://127.0.0.1:$port/v1"))
        assertEquals(listOf("mock-a", "mock-b"), res.models.map { it.modelId })
    }
}
