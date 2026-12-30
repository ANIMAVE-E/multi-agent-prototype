package com.example.data.repository

/**
 * Mermaid / flowchart text -> structured diagram (nodes + labelled edges).
 *
 * Hard fallback for bug 18: when a model answers a diagram request with raw
 * mermaid / ASCII text instead of calling draw_diagram, the app parses that
 * text and renders it in the in-chat diagram window, stripping the raw dump
 * from the visible message. Pure Kotlin (no Android / org.json) so it is
 * unit-testable and reusable from repository + UI (old stored messages).
 */
object MermaidDiagram {

    data class Node(val id: String, val title: String, val detail: String, val shape: String, val layer: Int)
    data class Edge(val from: String, val to: String, val label: String)
    data class Parsed(val nodes: List<Node>, val edges: List<Edge>, val cleanedText: String)

    private val nodeToken = Regex(
        """([A-Za-z][A-Za-z0-9_-]*)\s*(?:\[\[(.*?)\]\]|\[\((.*?)\)\]|\[(.*?)\]|\{\{(.*?)\}\}|\{(.*?)\}|\(\((.*?)\)\)|\((.*?)\)|>(.*?)\])?""",
        RegexOption.DOT_MATCHES_ALL
    )
    // Edge operators, longest first. Captures optional label in group 1/2/3.
    private val edgeOp = Regex(
        """(?:--\s*([^->|][^-]*?)\s*-->|-\.\s*([^-.][^-]*?)\s*\.->|==\s*([^=>][^=]*?)\s*==>|-->|---|-\.->|==>|===|->)\s*(?:\|([^|]*)\|)?"""
    )
    private val ignoreLine = Regex(
        """^(style|classDef|class|click|linkStyle|subgraph|end|direction|accTitle|accDescr|%%)""",
        RegexOption.IGNORE_CASE
    )

    fun containsMermaid(text: String): Boolean {
        if (text.contains("```mermaid", true)) return true
        if (Regex("""(?m)^\s*`{0,3}\s*mermaid\s*$""").containsMatchIn(text)) return true
        return Regex("""(?m)^\s*(flowchart|graph)\s+(TD|TB|LR|RL|BT)\b""").containsMatchIn(text)
    }

    /** Extract the mermaid source block (fenced, backtick-headed, or bare flowchart lines). */
    private fun extractBlock(text: String): Pair<String, IntRange>? {
        Regex("""```mermaid\s*\n(.*?)```""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .find(text)?.let { return it.groupValues[1] to it.range }
        // `mermaid  (single backtick, as in the 2026-12-30 screenshot) or plain "mermaid" line
        Regex("""(?m)^\s*`{1,3}\s*mermaid\s*\n""").find(text)?.let { head ->
            val rest = text.substring(head.range.last + 1)
            val end = blockEnd(rest)
            return rest.substring(0, end) to (head.range.first until head.range.last + 1 + end)
        }
        Regex("""(?m)^\s*(flowchart|graph)\s+(TD|TB|LR|RL|BT)\b.*$""").find(text)?.let { head ->
            val rest = text.substring(head.range.first)
            val end = blockEnd(rest)
            return rest.substring(0, end) to (head.range.first until head.range.first + end)
        }
        return null
    }

    /** End offset of a bare mermaid block: first blank line after content, or a markdown heading. */
    private fun blockEnd(rest: String): Int {
        var offset = 0
        var sawContent = false
        for (line in rest.lineSequence()) {
            val t = line.trim()
            if (sawContent && (t.isEmpty() || t.startsWith("#") || t.startsWith("**"))) break
            if (t.isNotEmpty()) sawContent = true
            offset += line.length + 1
            if (offset > rest.length) break
        }
        return offset.coerceAtMost(rest.length)
    }

    private fun cleanLabel(raw: String): String = raw
        .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("""<[^>]+>"""), "")
        .replace("&quot;", "\"").replace("&amp;", "&")
        .replace(Regex("""^["']|["']$"""), "")
        .lines().map { it.trim() }.filter { it.isNotEmpty() }
        .joinToString("\n")
        .trim()

    fun parseSource(source: String): Pair<List<Node>, List<Edge>>? {
        val titles = linkedMapOf<String, Pair<String, String>>() // id -> title to shape
        val edges = mutableListOf<Edge>()

        fun register(id: String, label: String?, shape: String) {
            val clean = label?.let { cleanLabel(it) }.orEmpty()
            val prev = titles[id]
            if (prev == null || (prev.first == id && clean.isNotBlank())) {
                titles[id] = (clean.ifBlank { prev?.first ?: id }) to shape
            }
        }

        for (rawLine in source.lines()) {
            var line = rawLine.trim().trimEnd(';')
            if (line.isEmpty() || ignoreLine.containsMatchIn(line)) continue
            if (Regex("""^(flowchart|graph)\s+""", RegexOption.IGNORE_CASE).containsMatchIn(line)) continue
            // Strip trailing style/class assignment like A:::cls
            line = line.replace(Regex(""":::[A-Za-z0-9_-]+"""), "")

            // Split line into node tokens separated by edge operators.
            val ops = edgeOp.findAll(line).toList()
            if (ops.isEmpty()) {
                nodeToken.find(line)?.let { m ->
                    val label = (2..9).firstNotNullOfOrNull { g -> m.groupValues.getOrNull(g)?.takeIf { it.isNotBlank() } }
                    register(m.groupValues[1], label, shapeOf(m))
                }
                continue
            }
            var prevId: String? = null
            var cursor = 0
            val segments = mutableListOf<Pair<String, String>>() // nodeText to edgeLabelFromPrev
            for (op in ops) {
                val label = listOf(1, 2, 3, 4).firstNotNullOfOrNull { g ->
                    op.groupValues.getOrNull(g)?.trim()?.takeIf { it.isNotBlank() }
                }.orEmpty()
                segments.add(line.substring(cursor, op.range.first) to label)
                cursor = op.range.last + 1
            }
            segments.add(line.substring(cursor) to "")
            // labels sit on the operator *before* the following node; shift them
            val nodeTexts = segments.map { it.first }
            val edgeLabels = segments.drop(1).map { "" } // placeholder, replaced below
            val labels = ops.map { op ->
                listOf(1, 2, 3, 4).firstNotNullOfOrNull { g ->
                    op.groupValues.getOrNull(g)?.trim()?.takeIf { it.isNotBlank() }
                }.orEmpty()
            }
            nodeTexts.forEachIndexed { idx, nodeText ->
                val m = nodeToken.find(nodeText.trim()) ?: return@forEachIndexed
                val id = m.groupValues[1]
                val label = (2..9).firstNotNullOfOrNull { g -> m.groupValues.getOrNull(g)?.takeIf { it.isNotBlank() } }
                register(id, label, shapeOf(m))
                if (prevId != null && prevId != id) {
                    edges.add(Edge(prevId!!, id, cleanLabel(labels.getOrElse(idx - 1) { "" })))
                }
                prevId = id
            }
            @Suppress("UNUSED_EXPRESSION") edgeLabels
        }
        if (titles.size < 2 || edges.isEmpty()) return null

        // Layering: longest path from roots, cycle-safe (bounded relaxation).
        val layer = titles.keys.associateWith { 0 }.toMutableMap()
        repeat(titles.size) {
            var changed = false
            for (e in edges) {
                val want = (layer[e.from] ?: 0) + 1
                if (want > (layer[e.to] ?: 0) && want <= titles.size) {
                    layer[e.to] = want; changed = true
                }
            }
            if (!changed) return@repeat
        }
        val nodes = titles.map { (id, titleShape) ->
            val parts = titleShape.first.lines()
            Node(
                id = id,
                title = parts.firstOrNull().orEmpty().ifBlank { id },
                detail = parts.drop(1).joinToString(" · "),
                shape = titleShape.second,
                layer = layer[id] ?: 0
            )
        }
        return nodes to edges.distinct()
    }

    private fun shapeOf(m: MatchResult): String = when {
        m.groupValues.getOrNull(5)?.isNotBlank() == true || m.groupValues.getOrNull(6)?.isNotBlank() == true -> "diamond"
        m.groupValues.getOrNull(7)?.isNotBlank() == true -> "circle"
        m.groupValues.getOrNull(8)?.isNotBlank() == true -> "round"
        else -> "box"
    }

    /** Parse a full chat reply: diagram + visible text with mermaid/ASCII duplicate stripped. */
    fun parseReply(text: String): Parsed? {
        val (source, range) = extractBlock(text) ?: return null
        val (nodes, edges) = parseSource(source) ?: return null
        var cleaned = (text.substring(0, range.first) + "\n" + text.substring((range.last + 1).coerceAtMost(text.length)))
        cleaned = stripAsciiDuplicate(cleaned)
        return Parsed(nodes, edges, cleaned.trim())
    }

    private fun stripAsciiDuplicate(text: String): String {
        val out = mutableListOf<String>()
        var inAscii = false
        for (line in text.lines()) {
            val t = line.trim()
            val isAsciiHeading = Regex("""(?i)same diagram|plain text|ascii""").containsMatchIn(t) &&
                (t.startsWith("#") || t.endsWith(":"))
            if (isAsciiHeading) { inAscii = true; continue }
            val asciiChars = t.count { it in "|▼▲┌┐└┘├┤┬┴┼─│_/\\<>+-" }
            val isAsciiLine = t.isNotEmpty() && asciiChars >= 2 && asciiChars * 2 >= t.length
            if (inAscii) {
                // ASCII block ends at a real prose line (bold lead-in or sentence).
                if (t.isNotEmpty() && !isAsciiLine && !t.startsWith("|") &&
                    (t.startsWith("**") || t.length > 40 && t.contains(' ') && asciiChars == 0)
                ) {
                    inAscii = false; out.add(line)
                }
                continue
            }
            if (isAsciiLine && t.length > 3) continue
            out.add(line)
        }
        return out.joinToString("\n").replace(Regex("""\n{3,}"""), "\n\n")
    }

    fun toDiagramJson(parsed: Parsed, title: String = ""): String =
        toDiagramJson(parsed.nodes, parsed.edges, title)

    fun toDiagramJson(nodes: List<Node>, edges: List<Edge>, title: String = ""): String {
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "")
        val n = nodes.joinToString(",") { node ->
            """{"id":"${esc(node.id)}","title":"${esc(node.title)}","detail":"${esc(node.detail)}","shape":"${node.shape}","layer":${node.layer}}"""
        }
        val e = edges.joinToString(",") { edge ->
            """{"from":"${esc(edge.from)}","to":"${esc(edge.to)}","label":"${esc(edge.label)}"}"""
        }
        return """{"kind":"diagram","title":"${esc(title)}","content":"","url":"","nodes":[$n],"edges":[$e]}"""
    }

    /** Tool-content variant: model may pass mermaid or "A[Title] --> B[Title]" lines directly. */
    fun diagramJsonFromToolContent(content: String, title: String): String? {
        val parsed = parseReply(content) ?: parseSource(content)?.let { (n, e) -> Parsed(n, e, "") }
        return parsed?.let { toDiagramJson(it, title) }
    }
}
