package com.example

import com.example.data.repository.MermaidDiagram
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MermaidDiagramTest {

    // Shape of the 2026-12-30 screenshot reply (bug 18).
    private val screenshotReply = """
        Here's how I work:
        `mermaid
        flowchart TD
            A[You<br/>Send a request] --> B{Main Agent - Me<br/>Muse Wonder}
            B --> C[1. Understand<br/>Parse goal, context & constraints]
            C --> D[2. Plan<br/>Break task into steps]
            D --> E{Is task complex?}
            E -- No, Simple --> F[Execute Directly<br/>Answer / Write / Code]
            E -- Yes, Complex --> G[plan_pipeline<br/>Split into DAG Task Packs]
            G --> H[run_pipeline / give_task_to_agent<br/>Delegate to Employees in parallel]
            H --> I[Employees<br/>Researcher, Coder, Writer, etc.]
            I --> J[Checker & Validation<br/>Verify output, retry / escalate if needed]
            F --> J
            J --> K{Quality OK?}
            K -- No --> D
            K -- Yes --> L[show_output<br/>Deliver final result to you]
            L --> M[Your Feedback]
            M --> B
            style B fill:#7c3aed,color:#fff,stroke:#5b21b6,stroke-width:2px
            style A fill:#e0e7ff,color:#000

        ### Same diagram in plain text:

        YOU
         |
         ▼
        ┌──────────────────┐
        |  MAIN AGENT      |
        └──────────────────┘

        **Currently in this session:** No employees are configured.
    """.trimIndent()

    @Test fun screenshotReply_parsesToDiagramAndStripsRawDump() {
        assertTrue(MermaidDiagram.containsMermaid(screenshotReply))
        val parsed = MermaidDiagram.parseReply(screenshotReply)
        assertNotNull(parsed)
        parsed!!
        assertEquals(13, parsed.nodes.size)
        assertTrue(parsed.edges.size >= 13)
        assertTrue(parsed.nodes.first { it.id == "E" }.shape == "diamond")
        assertTrue(parsed.edges.any { it.from == "E" && it.to == "F" && it.label.contains("Simple") })
        assertTrue(parsed.edges.any { it.from == "K" && it.to == "D" && it.label == "No" })
        // Visible text: intro + closing kept, mermaid + ASCII duplicate gone.
        assertTrue(parsed.cleanedText.contains("Here's how I work"))
        assertTrue(parsed.cleanedText.contains("Currently in this session"))
        assertFalse(parsed.cleanedText.contains("flowchart"))
        assertFalse(parsed.cleanedText.contains("MAIN AGENT"))
        assertFalse(parsed.cleanedText.contains("style B"))
        val json = MermaidDiagram.toDiagramJson(parsed)
        assertTrue(json.contains("\"kind\":\"diagram\""))
        assertTrue(json.contains("\"nodes\""))
    }

    @Test fun fencedMermaid_parses() {
        val text = "Done:\n```mermaid\ngraph LR\n A[Start] -->|go| B[End]\n```\nAnything else?"
        val parsed = MermaidDiagram.parseReply(text)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.nodes.size)
        assertEquals("go", parsed.edges.single().label)
        assertTrue(parsed.cleanedText.contains("Anything else?"))
    }

    @Test fun toolContent_nodeEdgeLines_parse() {
        val json = MermaidDiagram.diagramJsonFromToolContent(
            "A[Leader|plans work] -->|delegates| B{Complex?}\nB --> C[Employees|parallel]",
            "How I work"
        )
        assertNotNull(json)
        assertTrue(json!!.contains("How I work"))
        assertTrue(json.contains("delegates"))
    }

    @Test fun plainChat_noDiagram() {
        assertFalse(MermaidDiagram.containsMermaid("Hi! How can I help?"))
        assertNull(MermaidDiagram.parseReply("Hi! How can I help?"))
    }
}
