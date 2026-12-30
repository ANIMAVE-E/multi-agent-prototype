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
        if (Regex("""(?m)^\s*(flowchart|graph)\s+(TD|TB|LR|RL|BT)\b""").containsMatchIn(text)) return true
        return containsArrowChain(text)
    }

    // Arrow-chain text, e.g. "Users \u2192 Route 53 \u2192 WAF \u2192 CloudFront \u2192 ALB \u2192 EC2 \u2192 RDS"
    // (2026-12-30 phone screenshot: model claimed "rendered in the output
    // window" but only wrote a Traffic Flow arrow chain, no diagram card).
    private val arrowOp = Regex("""\s*(?:\u2192|\u27f6|\u279c|\u2794|->|=>)\s*""")

    fun containsArrowChain(text: String): Boolean = extractArrowChain(text) != null

    /**
     * Find an arrow-chain block: contiguous lines carrying arrows (wrapped
     * chains included). Returns chain source to its char range in [text].
     * Guards against prose: needs >=3 arrows, or >=2 with diagram/flow/
     * architecture context nearby; every node segment must be short.
     */
    private fun extractArrowChain(text: String): Pair<String, IntRange>? {
        val lines = text.lines()
        val starts = mutableListOf<Int>()
        var off = 0
        for (line in lines) { starts.add(off); off += line.length + 1 }
        fun arrowsIn(s: String) = arrowOp.findAll(s).count()
        var best: Pair<String, IntRange>? = null
        var bestArrows = 0
        var i = 0
        while (i < lines.size) {
            if (arrowsIn(lines[i]) == 0) { i++; continue }
            var j = i
            // Extend over wrapped lines: next line has an arrow, or this
            // line ends with an arrow and the next line continues the chain.
            while (j + 1 < lines.size) {
                val cur = lines[j].trim()
                val nxt = lines[j + 1].trim()
                val continues = arrowsIn(lines[j + 1]) > 0 ||
                    (arrowOp.containsMatchIn(cur.takeLast(4)) && nxt.isNotEmpty() && nxt.length <= 80)
                if (!continues) break
                j++
            }
            val block = lines.subList(i, j + 1).joinToString("\n")
            val arrows = arrowsIn(block)
            val context = Regex("(?i)diagram|dia\\s*gram|flow|architecture|output window|traffic")
                .containsMatchIn(text)
            if ((arrows >= 3 || (arrows >= 2 && context)) && arrows > bestArrows &&
                parseArrowChain(block) != null
            ) {
                // Include a directly preceding short heading line ("**Traffic Flow:**").
                var first = i
                if (i > 0) {
                    val prev = lines[i - 1].trim()
                    if (prev.length in 1..40 && (prev.endsWith(":") || prev.endsWith(":**")) &&
                        Regex("(?i)flow|diagram|architecture").containsMatchIn(prev)
                    ) first = i - 1
                }
                val start = starts[first]
                val end = (starts[j] + lines[j].length - 1).coerceAtMost(text.length - 1)
                best = block to (start..end)
                bestArrows = arrows
            }
            i = j + 1
        }
        return best
    }

    /** Parse "A \u2192 B + C \u2192 D" into nodes/edges; "+" = parallel branch nodes. */
    fun parseArrowChain(source: String): Pair<List<Node>, List<Edge>>? {
        var s = source.replace("**", "").replace("`", "")
        // Drop a leading "Traffic Flow:" style label before the first node.
        Regex("""^[^\u2192\n]{0,40}?:\s*(?=[A-Za-z0-9])""").find(s.trim())?.let { m ->
            val head = m.value
            if (!head.contains("\u2192") && Regex("(?i)flow|diagram|architecture|path|route").containsMatchIn(head)) {
                s = s.trim().substring(m.range.last + 1)
            }
        }
        val segments = arrowOp.split(s.replace("\n", " "))
            .map { it.trim().trim('.', ',', ';', ':') }
            .filter { it.isNotEmpty() }
        if (segments.size < 3) return null
        val titles = linkedMapOf<String, Pair<String, String>>() // id -> title+detail to shape
        val details = mutableMapOf<String, String>()
        val edges = mutableListOf<Edge>()
        fun register(raw: String): String? {
            var name = raw.trim().trim('.', ',', ';', ':', '-', '*', '#', ' ')
            if (name.isEmpty() || name.length > 56) return null
            if (name.split(Regex("\\s+")).size > 7) return null
            if (Regex("(?i)^(then|and then|after that|so|because|which|that)\\b").containsMatchIn(name)) return null
            var detail = ""
            Regex("""^(.*?)\s*\(([^()]{1,40})\)\s*$""").find(name)?.let { m ->
                name = m.groupValues[1].trim()
                detail = m.groupValues[2].trim()
            }
            if (name.isEmpty()) return null
            // Same title with different detail = different node
            // (S3 (static) vs S3 (Data Tier)); avoids a fake cycle.
            val baseId = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
            val detailId = detail.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
            val id = (when {
                baseId.isBlank() -> ""
                baseId !in titles -> baseId
                details[baseId] == detail -> baseId
                detailId.isBlank() -> baseId
                else -> "${baseId}_$detailId"
            }).ifBlank { return null }
            if (id !in titles) {
                titles[id] = name to if (name.endsWith("?")) "diamond" else "box"
                details[id] = detail
            }
            return id
        }
        var prev: List<String> = emptyList()
        for (segment in segments) {
            val ids = segment.split(Regex("""\s+\+\s+""")).mapNotNull { register(it) }
            if (ids.isEmpty()) return null
            for (a in prev) for (b in ids) if (a != b) edges.add(Edge(a, b, ""))
            prev = ids
        }
        if (titles.size < 3 || edges.isEmpty()) return null
        val nodes = layerNodes(titles, details, edges)
        return nodes to edges.distinct()
    }

    private fun layerNodes(
        titles: Map<String, Pair<String, String>>,
        details: Map<String, String>,
        edges: List<Edge>
    ): List<Node> {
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
        return titles.map { (id, titleShape) ->
            Node(id, titleShape.first, details[id].orEmpty(), titleShape.second, layer[id] ?: 0)
        }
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
        val block = extractBlock(text)
        if (block == null) {
            val (source, range) = extractArrowChain(text) ?: return null
            val (nodes, edges) = parseArrowChain(source) ?: return null
            var cleaned = (text.substring(0, range.first) + "\n" +
                text.substring((range.last + 1).coerceAtMost(text.length)))
            cleaned = stripAsciiDuplicate(cleaned)
            return Parsed(nodes, edges, cleaned.trim())
        }
        val (source, range) = block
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
            ?: parseArrowChain(content)?.let { (n, e) -> Parsed(n, e, "") }
        return parsed?.let { toDiagramJson(it, title) }
    }
}
