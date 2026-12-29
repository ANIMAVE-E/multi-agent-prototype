package com.example.data.pipeline

import com.example.data.local.AgentEntity
import org.json.JSONArray
import org.json.JSONObject

object PipelinePlanner {

    fun parsePlanJson(rawJson: String): Pair<List<ContractPack>, String?> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList<ContractPack>() to "Empty pipeline JSON."

        return runCatching {
            val arr: JSONArray = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val root = JSONObject(trimmed)
                root.optJSONArray("tasks")
                    ?: root.optJSONArray("cards")
                    ?: root.optJSONArray("packs")
                    ?: root.optJSONArray("pipeline")
                    ?: return@runCatching emptyList<ContractPack>() to "Missing 'tasks' / 'cards' array in pipeline JSON."
            }

            val packs = mutableListOf<ContractPack>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim().ifBlank { "card_${i + 1}" }
                val title = obj.optString("title").trim().ifBlank { id }
                val owner = obj.optString("owner").trim()
                    .ifBlank { obj.optString("agent").trim() }
                    .ifBlank { obj.optString("assignee").trim() }
                val tier = ModelTier.fromStringOrNull(obj.optString("tier"))
                val modelOverride = obj.optString("modelOverride").ifBlank { obj.optString("model") }.trim().ifBlank { null }
                val effortOverride = obj.optString("effortOverride").ifBlank { obj.optString("effort") }.trim().ifBlank { null }
                val area = obj.optString("area").trim()
                val instruction = obj.optString("instruction").trim()
                    .ifBlank { obj.optString("task").trim() }
                    .ifBlank { obj.optString("prompt").trim() }
                val example = obj.optString("example").trim()
                val outputSchema = obj.optString("outputSchema").ifBlank { obj.optString("schema") }.trim()

                val dependsOn = parseStringList(obj.opt("dependsOn") ?: obj.opt("dependencies"))
                val checklist = parseStringList(obj.opt("checklist") ?: obj.opt("checks"))
                val allowedTools = parseStringList(obj.opt("allowedTools") ?: obj.opt("tools"))

                packs.add(
                    ContractPack(
                        id = id,
                        title = title,
                        owner = owner,
                        tier = tier,
                        modelOverride = modelOverride,
                        effortOverride = effortOverride,
                        dependsOn = dependsOn,
                        area = area,
                        instruction = instruction,
                        example = example,
                        checklist = checklist,
                        outputSchema = outputSchema,
                        allowedTools = allowedTools
                    )
                )
            }
            packs to null
        }.getOrElse { err ->
            emptyList<ContractPack>() to "Invalid pipeline JSON: ${err.message}"
        }
    }

    private fun parseStringList(raw: Any?): List<String> {
        return when (raw) {
            is JSONArray -> buildList {
                for (i in 0 until raw.length()) {
                    val item = raw.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
            is String -> raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            else -> emptyList()
        }
    }

    fun resolveOwnerAgent(owner: String, agents: List<AgentEntity>): AgentEntity? {
        val target = owner.trim()
        if (target.isEmpty()) return null
        return agents.firstOrNull { it.id.equals(target, ignoreCase = true) }
            ?: agents.firstOrNull { it.name.equals(target, ignoreCase = true) }
            ?: agents.firstOrNull { it.name.contains(target, ignoreCase = true) }
    }

    fun validateAndAnalyze(
        packs: List<ContractPack>,
        availableAgents: List<AgentEntity>
    ): PlanValidationResult {
        val errors = mutableListOf<String>()
        if (packs.isEmpty()) {
            return PlanValidationResult(
                valid = false,
                packs = emptyList(),
                errors = listOf("Pipeline has no Contract Packs."),
                readyCardIds = emptyList(),
                criticalPathIds = emptyList(),
                layers = emptyList()
            )
        }

        // 1. Check duplicate IDs & blank instructions / owners
        val seenIds = mutableSetOf<String>()
        val duplicateIds = mutableSetOf<String>()
        packs.forEach { pack ->
            if (!seenIds.add(pack.id)) {
                duplicateIds.add(pack.id)
            }
            if (pack.instruction.isBlank()) {
                errors.add("Card '${pack.id}' has empty instruction.")
            }
            if (pack.owner.isBlank()) {
                errors.add("Card '${pack.id}' has no owner assigned.")
            } else {
                val resolved = resolveOwnerAgent(pack.owner, availableAgents)
                if (resolved == null) {
                    errors.add("Card '${pack.id}' owner '${pack.owner}' does not match any agent.")
                } else if (!resolved.isConfigured) {
                    errors.add("Card '${pack.id}' owner '${resolved.name}' is not configured.")
                }
            }
        }
        duplicateIds.forEach { dup ->
            errors.add("Duplicate card ID '$dup'.")
        }

        val packById = packs.associateBy { it.id }

        // 2. Check missing dependencies & self-dependencies
        packs.forEach { pack ->
            pack.dependsOn.forEach { dep ->
                if (dep == pack.id) {
                    errors.add("Card '${pack.id}' cannot depend on itself.")
                } else if (!packById.containsKey(dep)) {
                    errors.add("Card '${pack.id}' depends on missing card '$dep'.")
                }
            }
        }

        // 3. Cycle detection + Topological layering (Kahn's algorithm)
        val inDegree = mutableMapOf<String, Int>()
        val dependents = mutableMapOf<String, MutableList<String>>()
        packById.keys.forEach { id ->
            inDegree[id] = 0
            dependents[id] = mutableListOf()
        }
        packById.values.forEach { pack ->
            pack.dependsOn.distinct().forEach { dep ->
                if (packById.containsKey(dep) && dep != pack.id) {
                    inDegree[pack.id] = (inDegree[pack.id] ?: 0) + 1
                    dependents[dep]?.add(pack.id)
                }
            }
        }

        val layers = mutableListOf<List<String>>()
        val remainingInDegree = inDegree.toMutableMap()
        var currentReady = remainingInDegree.filterValues { it == 0 }.keys.sorted()
        val orderedTopo = mutableListOf<String>()

        while (currentReady.isNotEmpty()) {
            layers.add(currentReady)
            orderedTopo.addAll(currentReady)
            val nextReady = mutableSetOf<String>()
            currentReady.forEach { id ->
                dependents[id]?.forEach { child ->
                    val updated = (remainingInDegree[child] ?: 0) - 1
                    remainingInDegree[child] = updated
                    if (updated == 0) nextReady.add(child)
                }
            }
            currentReady = nextReady.sorted()
        }

        if (orderedTopo.size < packById.size) {
            val cycleNodes = (packById.keys - orderedTopo.toSet()).sorted()
            errors.add("Dependency cycle detected involving: ${cycleNodes.joinToString(", ")}.")
        }

        // 4. Critical path calculation on DAG nodes
        val criticalPathIds = if (orderedTopo.size == packById.size && orderedTopo.isNotEmpty()) {
            val longestDist = mutableMapOf<String, Int>()
            val predecessor = mutableMapOf<String, String?>()
            orderedTopo.forEach { id ->
                val deps = packById[id]?.dependsOn?.filter { packById.containsKey(it) && it != id }.orEmpty()
                if (deps.isEmpty()) {
                    longestDist[id] = 1
                    predecessor[id] = null
                } else {
                    val bestDep = deps.maxByOrNull { longestDist[it] ?: 0 }
                    longestDist[id] = (longestDist[bestDep] ?: 0) + 1
                    predecessor[id] = bestDep
                }
            }
            var endNode = longestDist.maxByOrNull { it.value }?.key
            val path = mutableListOf<String>()
            while (endNode != null) {
                path.add(endNode)
                endNode = predecessor[endNode]
            }
            path.reverse()
            path
        } else {
            emptyList()
        }

        val readyCardIds = layers.firstOrNull().orEmpty()

        return PlanValidationResult(
            valid = errors.isEmpty(),
            packs = packs,
            errors = errors.distinct(),
            readyCardIds = readyCardIds,
            criticalPathIds = criticalPathIds,
            layers = layers
        )
    }

    fun toPlanResponseJson(result: PlanValidationResult): String {
        val root = JSONObject()
            .put("valid", result.valid)
            .put("totalCards", result.packs.size)
            .put("readyCardIds", JSONArray(result.readyCardIds))
            .put("criticalPathIds", JSONArray(result.criticalPathIds))
            .put("errors", JSONArray(result.errors))

        val layersArr = JSONArray()
        result.layers.forEach { layer -> layersArr.put(JSONArray(layer)) }
        root.put("layers", layersArr)

        val tasksArr = JSONArray()
        result.packs.forEach { pack ->
            tasksArr.put(
                JSONObject()
                    .put("id", pack.id)
                    .put("title", pack.title)
                    .put("owner", pack.owner)
                    .put("tier", pack.tier?.name ?: "")
                    .put("modelOverride", pack.modelOverride ?: "")
                    .put("effortOverride", pack.effortOverride ?: "")
                    .put("dependsOn", JSONArray(pack.dependsOn))
                    .put("area", pack.area)
                    .put("instruction", pack.instruction)
                    .put("example", pack.example)
                    .put("checklist", JSONArray(pack.checklist))
                    .put("outputSchema", pack.outputSchema)
                    .put("allowedTools", JSONArray(pack.allowedTools))
            )
        }
        root.put("tasks", tasksArr)
        return root.toString()
    }
}
