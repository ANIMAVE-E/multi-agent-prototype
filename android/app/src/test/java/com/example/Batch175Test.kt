package com.example

import com.example.data.local.ChatMessageEntity
import com.example.ui.screens.contextUsageFraction
import com.example.ui.screens.extractCodeBlocks
import com.example.ui.screens.previewLinesFromCode
import com.example.ui.screens.stripCodeBlocks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Batch175Test {
    @Test fun contextRingUsesReportedTokens() {
        val msg = ChatMessageEntity(id="1", threadId="t", senderType="AGENT", content="hi", promptTokens=64000, createdAt=0)
        assertEquals(0.5f, contextUsageFraction(listOf(msg), "", "some-model"), 0.001f)
        assertEquals(0f, contextUsageFraction(emptyList(), "", "some-model"), 0.001f)
    }
    @Test fun codeBlockExtractAndPreview() {
        val content = "Here:\n```jsx\nexport default function App(){ return (<div><h1>Hello React</h1><p>Welcome page</p><button>Start</button></div>) }\n```\nDone"
        val blocks = extractCodeBlocks(content)
        assertEquals(1, blocks.size); assertEquals("jsx", blocks[0].language)
        val lines = previewLinesFromCode(blocks[0].code)
        assertTrue(lines.any { it.second == "Hello React" })
        assertTrue(lines.any { it.first == "button" && it.second == "Start" })
        assertTrue(!stripCodeBlocks(content).contains("Hello React"))
    }
}
