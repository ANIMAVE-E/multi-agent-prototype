package com.example.data.pipeline

import com.example.data.local.AgentEntity
import com.example.data.local.McpServerEntity
import com.example.data.local.ModelEntryEntity
import com.example.data.local.PipelineRunEntity
import com.example.data.local.TelemetryEventEntity
import com.example.data.network.ChatCompletionResult
import com.example.data.network.EndpointClient
import com.example.data.network.SimpleChatTurn
import com.example.data.repository.AgentRuntime
import com.example.data.repository.ArchCore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class CardRunTelemetry(
    val telemetryEvent: TelemetryEventEntity,
    val result: CardExecutionResult
)

data class PipelineRunOutcome(
    val summary: PipelineExecutionSummary,
    val runEntity: PipelineRunEntity,
    val telemetryEvents: List<TelemetryEventEntity>
)

class PipelineRunner(
    private val client: EndpointClient,
    private val cache: SharedContextCache,
    maxConcurrency: Int = 6,
    batchSize: Int = 20,
    private val cardTimeoutMs: Long = 45_000L,
    private val pipelineTimeoutMs: Long = 180_000L,
    private val tokenBudget: Int = 100_000,
    private val timeBudgetMs: Long = 180_000L,
    private val chatbotAttemptsCounter: AtomicInteger = AtomicInteger(0)
) {
    // Capacity-based, no fixed cap: Leader may raise concurrency; waves queue.
    val effectiveConcurrency: Int = maxConcurrency.coerceAtLeast(1)
    val effectiveBatchSize: Int = batchSize.coerceAtLeast(1)

    suspend fun execute(
        threadId: String,
        leaderName: String,
        validation: PlanValidationResult,
        agents: List<AgentEntity>,
        allModels: List<ModelEntryEntity>,
        mcpServers: List<McpServerEntity>
    ): PipelineRunOutcome = coroutineScope {
        val runId = UUID.randomUUID().toString()
        val startMs = System.currentTimeMillis()
        val effectiveDeadlineMs = startMs + minOf(pipelineTimeoutMs, timeBudgetMs)

        if (!validation.valid || validation.packs.isEmpty()) {
            val errMsg = validation.errors.joinToString("; ").ifBlank { "Invalid pipeline plan." }
            val run = PipelineRunEntity(
                id = runId,
                threadId = threadId,
                totalCards = validation.packs.size,
                completedCards = 0,
                failedCards = validation.packs.size,
                retriesTotal = 0,
                escalationsTotal = 0,
                cacheHits = 0,
                cacheMisses = 0,
                parallelPeak = 0,
                totalTokens = 0,
                durationMs = System.currentTimeMillis() - startMs,
                status = "FAILED",
                createdAt = startMs
            )
            val summary = PipelineExecutionSummary(
                runId = runId,
                cards = emptyList(),
                mergedContent = "Pipeline plan failed validation: $errMsg",
                diagramJson = MergeCoordinator.buildDiagramJson(validation, emptyList()),
                totalCards = validation.packs.size,
                completedCards = 0,
                failedCards = validation.packs.size,
                retriesTotal = 0,
                escalationsTotal = 0,
                cacheHits = 0,
                cacheMisses = 0,
                parallelPeak = 0,
                totalTokens = 0,
                durationMs = run.durationMs,
                status = "FAILED"
            )
            return@coroutineScope PipelineRunOutcome(summary, run, emptyList())
        }

        val packById = validation.packs.associateBy { it.id }
        val resultsById = ConcurrentHashMap<String, CardExecutionResult>()
        val telemetryEvents = java.util.Collections.synchronizedList(mutableListOf<TelemetryEventEntity>())

        val areaMutexes = ConcurrentHashMap<String, Mutex>()
        val concurrencySemaphore = Semaphore(effectiveConcurrency)
        val activeCounter = AtomicInteger(0)
        val peakCounter = AtomicInteger(0)
        val tokensCounter = AtomicInteger(0)

        // Circuit breaker per provider+baseUrl (trips after 3 consecutive provider failures)
        val breakerMutex = Mutex()
        val consecutiveFailures = mutableMapOf<String, Int>()
        val trippedProviders = mutableSetOf<String>()

        suspend fun checkCircuitTripped(providerKey: String): Boolean = breakerMutex.withLock {
            trippedProviders.contains(providerKey)
        }

        suspend fun recordProviderSuccess(providerKey: String) = breakerMutex.withLock {
            consecutiveFailures[providerKey] = 0
        }

        suspend fun recordProviderFailure(providerKey: String): Boolean = breakerMutex.withLock {
            val next = (consecutiveFailures[providerKey] ?: 0) + 1
            consecutiveFailures[providerKey] = next
            if (next >= 3) {
                trippedProviders.add(providerKey)
                true
            } else {
                false
            }
        }

        val pendingIds = validation.packs.map { it.id }.toMutableSet()

        while (pendingIds.isNotEmpty()) {
            // Check dependency blocking before dispatching next ready batch
            val newlyBlocked = pendingIds.filter { id ->
                val deps = packById[id]?.dependsOn.orEmpty()
                deps.any { depId ->
                    val depRes = resultsById[depId]
                    depRes != null && depRes.status != CardExecutionStatus.COMPLETED
                }
            }
            newlyBlocked.forEach { blockedId ->
                val pack = packById.getValue(blockedId)
                resultsById[blockedId] = CardExecutionResult(
                    pack = pack,
                    status = CardExecutionStatus.BLOCKED_DEPENDENCY,
                    errorMessage = "Upstream dependency failed."
                )
                pendingIds.remove(blockedId)
            }

            if (pendingIds.isEmpty()) break

            val readyBatch = pendingIds
                .filter { id ->
                    val deps = packById[id]?.dependsOn.orEmpty()
                    deps.all { depId -> resultsById[depId]?.status == CardExecutionStatus.COMPLETED }
                }
                .sorted()
                .take(effectiveBatchSize)

            if (readyBatch.isEmpty()) {
                // Unresolvable remainder (safety net)
                pendingIds.toList().forEach { remId ->
                    val pack = packById.getValue(remId)
                    resultsById[remId] = CardExecutionResult(
                        pack = pack,
                        status = CardExecutionStatus.BLOCKED_DEPENDENCY,
                        errorMessage = "Card dependencies could not be satisfied."
                    )
                    pendingIds.remove(remId)
                }
                break
            }

            readyBatch.forEach { pendingIds.remove(it) }

            readyBatch.map { cardId ->
                async {
                    val pack = packById.getValue(cardId)
                    val upstreamOutputs = pack.dependsOn.mapNotNull { depId ->
                        resultsById[depId]?.let { depId to it.output }
                    }
                    val areaKey = pack.area.trim().lowercase()
                    val areaMutex = if (areaKey.isNotEmpty()) {
                        areaMutexes.computeIfAbsent(areaKey) { Mutex() }
                    } else null

                    val runCard: suspend () -> CardExecutionResult = {
                        concurrencySemaphore.withPermit {
                            val currentActive = activeCounter.incrementAndGet()
                            peakCounter.updateAndGet { prev -> maxOf(prev, currentActive) }
                            try {
                                executeSingleCard(
                                    pack = pack,
                                    leaderName = leaderName,
                                    upstreamOutputs = upstreamOutputs,
                                    agents = agents,
                                    allModels = allModels,
                                    mcpServers = mcpServers,
                                    effectiveDeadlineMs = effectiveDeadlineMs,
                                    tokensCounter = tokensCounter,
                                    checkCircuitTripped = ::checkCircuitTripped,
                                    recordProviderSuccess = ::recordProviderSuccess,
                                    recordProviderFailure = ::recordProviderFailure,
                                    onTelemetryEvent = { ev -> telemetryEvents.add(ev) }
                                )
                            } finally {
                                activeCounter.decrementAndGet()
                            }
                        }
                    }

                    val outcome = if (areaMutex != null) {
                        areaMutex.withLock { runCard() }
                    } else {
                        runCard()
                    }
                    resultsById[cardId] = outcome
                }
            }.awaitAll()
        }

        val orderedResults = validation.packs.mapNotNull { resultsById[it.id] }
        val durationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
        val completed = orderedResults.count { it.status == CardExecutionStatus.COMPLETED }
        val failed = orderedResults.size - completed
        val retriesTotal = orderedResults.sumOf { it.retryCount }
        val escalationsTotal = orderedResults.count { it.escalated }
        val cacheHits = orderedResults.count { it.cacheHit }
        val cacheMisses = orderedResults.count { !it.cacheHit && it.status != CardExecutionStatus.BLOCKED_DEPENDENCY }
        val peak = peakCounter.get()
        val totalTokens = orderedResults.sumOf { it.promptTokens + it.completionTokens }
        val status = when {
            completed == orderedResults.size -> "COMPLETED"
            completed > 0 -> "PARTIAL"
            else -> "FAILED"
        }
        val trippedList = breakerMutex.withLock { trippedProviders.toList().sorted() }

        val mergedContent = MergeCoordinator.buildMergedSummary(
            validation = validation,
            results = orderedResults,
            durationMs = durationMs,
            parallelPeak = peak,
            circuitTrippedProviders = trippedList
        )
        val diagramJson = MergeCoordinator.buildDiagramJson(validation, orderedResults)

        val runEntity = PipelineRunEntity(
            id = runId,
            threadId = threadId,
            totalCards = orderedResults.size,
            completedCards = completed,
            failedCards = failed,
            retriesTotal = retriesTotal,
            escalationsTotal = escalationsTotal,
            cacheHits = cacheHits,
            cacheMisses = cacheMisses,
            parallelPeak = peak,
            totalTokens = totalTokens,
            durationMs = durationMs,
            status = status,
            createdAt = System.currentTimeMillis()
        )
        val summary = PipelineExecutionSummary(
            runId = runId,
            cards = orderedResults,
            mergedContent = mergedContent,
            diagramJson = diagramJson,
            totalCards = orderedResults.size,
            completedCards = completed,
            failedCards = failed,
            retriesTotal = retriesTotal,
            escalationsTotal = escalationsTotal,
            cacheHits = cacheHits,
            cacheMisses = cacheMisses,
            parallelPeak = peak,
            totalTokens = totalTokens,
            durationMs = durationMs,
            status = status,
            circuitTrippedProviders = trippedList
        )
        PipelineRunOutcome(summary, runEntity, telemetryEvents.toList())
    }

    private suspend fun executeSingleCard(
        pack: ContractPack,
        leaderName: String,
        upstreamOutputs: List<Pair<String, String>>,
        agents: List<AgentEntity>,
        allModels: List<ModelEntryEntity>,
        mcpServers: List<McpServerEntity>,
        effectiveDeadlineMs: Long,
        tokensCounter: AtomicInteger,
        checkCircuitTripped: suspend (String) -> Boolean,
        recordProviderSuccess: suspend (String) -> Unit,
        recordProviderFailure: suspend (String) -> Boolean,
        onTelemetryEvent: (TelemetryEventEntity) -> Unit
    ): CardExecutionResult {
        val ownerAgent = PipelinePlanner.resolveOwnerAgent(pack.owner, agents)
            ?: return CardExecutionResult(
                pack = pack,
                status = CardExecutionStatus.FAILED_PROVIDER,
                errorMessage = "Owner '${pack.owner}' not found."
            )

        if (!ownerAgent.isConfigured) {
            return CardExecutionResult(
                pack = pack,
                status = CardExecutionStatus.FAILED_PROVIDER,
                errorMessage = "Owner '${ownerAgent.name}' is not configured."
            )
        }

        val initialResolution = resolveEphemeralAgent(
            baseAgent = ownerAgent,
            requestedTier = pack.tier,
            modelOverride = pack.modelOverride,
            effortOverride = pack.effortOverride,
            agentModels = allModels.filter { it.agentId == ownerAgent.id }
        )
        val ephemeralAgent = initialResolution.agent
        val tierLabel = initialResolution.tierLabel

        val scopedTools = mcpServers.filter { server ->
            server.isEnabled && pack.allowedTools.any { allowed ->
                val target = allowed.trim()
                target.isNotEmpty() && (
                    server.name.contains(target, ignoreCase = true) ||
                        server.discoveredToolsPreview.contains(target, ignoreCase = true)
                    )
            }
        }

        val exactHash = SharedContextCache.computeExactHash(
            pack = pack,
            effectiveModel = ephemeralAgent.selectedModel,
            effectiveEffort = ephemeralAgent.thinkingEffort,
            upstreamOutputs = upstreamOutputs
        )
        val cached = cache.get(exactHash)
        if (cached != null) {
            onTelemetryEvent(
                TelemetryEventEntity(
                    agentId = ownerAgent.id,
                    modelId = cached.effectiveModel,
                    callType = "PIPELINE_CARD",
                    success = true,
                    statusCode = 200,
                    latencyMs = 0L,
                    promptTokens = 0,
                    completionTokens = 0,
                    wasDelegated = true,
                    viaChatbot = false,
                    retryCount = 0,
                    escalated = false,
                    cacheHit = true,
                    tierUsed = tierLabel,
                    timestamp = System.currentTimeMillis()
                )
            )
            return CardExecutionResult(
                pack = pack,
                status = CardExecutionStatus.COMPLETED,
                output = cached.output,
                effectiveModel = cached.effectiveModel,
                effectiveEffort = cached.effectiveEffort,
                tierUsed = tierLabel,
                retryCount = 0,
                escalated = false,
                cacheHit = true,
                viaChatbot = false,
                promptTokens = 0,
                completionTokens = 0,
                latencyMs = 0L,
                outputHash = exactHash
            )
        }

        val providerKey = "${ephemeralAgent.provider.trim()}|${ephemeralAgent.baseUrl.trim()}"
        if (checkCircuitTripped(providerKey)) {
            return CardExecutionResult(
                pack = pack,
                status = CardExecutionStatus.FAILED_PROVIDER,
                effectiveModel = ephemeralAgent.selectedModel,
                effectiveEffort = ephemeralAgent.thinkingEffort,
                tierUsed = tierLabel,
                errorMessage = "Circuit breaker open for ${ephemeralAgent.provider} (${ephemeralAgent.baseUrl})."
            )
        }

        val remainingMs = effectiveDeadlineMs - System.currentTimeMillis()
        if (AgentRuntime.guardMode == "pause" && remainingMs <= 0L) {
            return CardExecutionResult(
                pack = pack,
                status = CardExecutionStatus.CANCELLED_BUDGET,
                effectiveModel = ephemeralAgent.selectedModel,
                effectiveEffort = ephemeralAgent.thinkingEffort,
                tierUsed = tierLabel,
                errorMessage = "Pipeline time budget exhausted."
            )
        }
        if (AgentRuntime.guardMode == "pause" && tokensCounter.get() >= tokenBudget) {
            return CardExecutionResult(
                pack = pack,
                status = CardExecutionStatus.CANCELLED_BUDGET,
                effectiveModel = ephemeralAgent.selectedModel,
                effectiveEffort = ephemeralAgent.thinkingEffort,
                tierUsed = tierLabel,
                errorMessage = "Pipeline token budget ($tokenBudget) exhausted."
            )
        }

        var retryCount = 0
        var escalated = false
        var totalPromptTok = 0
        var totalCompletionTok = 0
        var totalLatencyMs = 0L
        var anyViaChatbot = false
        var activeModel = ephemeralAgent.selectedModel
        var activeEffort = ephemeralAgent.thinkingEffort
        var activeTier = tierLabel
        var lastOutput = ""
        var lastFailingChecks = emptyList<String>()

        suspend fun runAttempt(
            targetAgent: AgentEntity,
            failingChecks: List<String>,
            previousOutput: String,
            isRetry: Boolean,
            isEscalation: Boolean
        ): Pair<ChatCompletionResult, Boolean> {
            val useChatbot = targetAgent.chatbotLink.isNotBlank() &&
                (chatbotAttemptsCounter.getAndIncrement() % 10 != 9)

            val turns = buildEmployeeCardTurns(
                employee = targetAgent,
                leaderName = leaderName,
                pack = pack,
                upstreamOutputs = upstreamOutputs,
                scopedTools = scopedTools,
                failingChecks = failingChecks,
                previousOutput = previousOutput
            )

            val timeoutForCall = minOf(cardTimeoutMs, (effectiveDeadlineMs - System.currentTimeMillis()).coerceAtLeast(1L))
            val started = System.currentTimeMillis()
            val callOutcome = kotlinx.coroutines.withContext(Dispatchers.IO) {
                withTimeoutOrNull(timeoutForCall) {
                    if (useChatbot) {
                        val botPayload = JSONObject()
                            .put("leader", leaderName)
                            .put("employee", targetAgent.name)
                            .put("role", targetAgent.role)
                            .put("persona", targetAgent.persona)
                            .put("context", targetAgent.customContext)
                            .put("model", targetAgent.selectedModel)
                            .put("effort", targetAgent.thinkingEffort)
                            .put("cardId", pack.id)
                            .put("task", turns.lastOrNull { it.role == "user" }?.content.orEmpty())
                        client.callChatbotBridge(targetAgent.chatbotLink, botPayload)
                    } else {
                        client.sendChatCompletion(targetAgent, turns)
                    }
                }
            }

            val elapsed = System.currentTimeMillis() - started
            val resolvedRes = callOutcome ?: ChatCompletionResult(
                success = false,
                latencyMs = elapsed,
                error = "Card watchdog timeout after ${timeoutForCall}ms"
            )
            return resolvedRes to useChatbot
        }

        // Attempt 0 (initial) + up to 2 targeted quality retries + 1 optional POWER escalation
        var currentAgent = ephemeralAgent
        var maxLoops = 4 // initial (0), retry1 (1), retry2 (2), escalate POWER (3)
        var loopIndex = 0

        while (loopIndex < maxLoops) {
            if (AgentRuntime.guardMode == "pause" && (System.currentTimeMillis() >= effectiveDeadlineMs || tokensCounter.get() >= tokenBudget)) {
                return CardExecutionResult(
                    pack = pack,
                    status = CardExecutionStatus.CANCELLED_BUDGET,
                    output = lastOutput,
                    effectiveModel = activeModel,
                    effectiveEffort = activeEffort,
                    tierUsed = activeTier,
                    retryCount = retryCount,
                    escalated = escalated,
                    viaChatbot = anyViaChatbot,
                    promptTokens = totalPromptTok,
                    completionTokens = totalCompletionTok,
                    latencyMs = totalLatencyMs,
                    failingChecks = lastFailingChecks,
                    errorMessage = "Budget/watchdog stopped execution."
                )
            }

            val isRetry = loopIndex in 1..2
            val isEscalation = loopIndex == 3

            val (res, usedBot) = runAttempt(
                targetAgent = currentAgent,
                failingChecks = lastFailingChecks,
                previousOutput = lastOutput,
                isRetry = isRetry,
                isEscalation = isEscalation
            )

            anyViaChatbot = anyViaChatbot || usedBot
            totalPromptTok += res.promptTokens
            totalCompletionTok += res.completionTokens
            totalLatencyMs += res.latencyMs
            tokensCounter.addAndGet(res.promptTokens + res.completionTokens)

            if (!res.success) {
                // CRITICAL RULE: Provider errors are NEVER quality-retried, and never silently retried!
                recordProviderFailure(providerKey)
                onTelemetryEvent(
                    TelemetryEventEntity(
                        agentId = ownerAgent.id,
                        modelId = currentAgent.selectedModel,
                        callType = "PIPELINE_CARD",
                        success = false,
                        statusCode = res.statusCode,
                        latencyMs = res.latencyMs,
                        promptTokens = res.promptTokens,
                        completionTokens = res.completionTokens,
                        wasDelegated = true,
                        viaChatbot = usedBot,
                        retryCount = retryCount,
                        escalated = escalated,
                        cacheHit = false,
                        tierUsed = activeTier,
                        timestamp = System.currentTimeMillis()
                    )
                )
                return CardExecutionResult(
                    pack = pack,
                    status = CardExecutionStatus.FAILED_PROVIDER,
                    output = lastOutput,
                    effectiveModel = currentAgent.selectedModel,
                    effectiveEffort = currentAgent.thinkingEffort,
                    tierUsed = activeTier,
                    retryCount = retryCount,
                    escalated = escalated,
                    viaChatbot = anyViaChatbot,
                    promptTokens = totalPromptTok,
                    completionTokens = totalCompletionTok,
                    latencyMs = totalLatencyMs,
                    errorMessage = res.error ?: "Provider call failed"
                )
            }

            recordProviderSuccess(providerKey)
            lastOutput = res.content

            val checkOutcome = PipelineChecker.verifyCardOutput(pack, lastOutput)
            if (checkOutcome.passed || AgentRuntime.checkerMode != "enforce") {
                // Advisory default: failing checks are recorded, work continues.
                if (!checkOutcome.passed) lastFailingChecks = checkOutcome.failingChecks
                onTelemetryEvent(
                    TelemetryEventEntity(
                        agentId = ownerAgent.id,
                        modelId = currentAgent.selectedModel,
                        callType = "PIPELINE_CARD",
                        success = true,
                        statusCode = res.statusCode ?: 200,
                        latencyMs = totalLatencyMs,
                        promptTokens = totalPromptTok,
                        completionTokens = totalCompletionTok,
                        wasDelegated = true,
                        viaChatbot = anyViaChatbot,
                        retryCount = retryCount,
                        escalated = escalated,
                        cacheHit = false,
                        tierUsed = activeTier,
                        timestamp = System.currentTimeMillis()
                    )
                )
                cache.put(
                    CachedCardValue(
                        hash = exactHash,
                        output = lastOutput,
                        effectiveModel = currentAgent.selectedModel,
                        effectiveEffort = currentAgent.thinkingEffort,
                        tierUsed = activeTier,
                        promptTokens = totalPromptTok,
                        completionTokens = totalCompletionTok
                    )
                )
                return CardExecutionResult(
                    pack = pack,
                    status = CardExecutionStatus.COMPLETED,
                    output = lastOutput,
                    effectiveModel = currentAgent.selectedModel,
                    effectiveEffort = currentAgent.thinkingEffort,
                    tierUsed = activeTier,
                    retryCount = retryCount,
                    escalated = escalated,
                    cacheHit = false,
                    viaChatbot = anyViaChatbot,
                    promptTokens = totalPromptTok,
                    completionTokens = totalCompletionTok,
                    latencyMs = totalLatencyMs,
                    outputHash = exactHash
                )
            }

            // Checklist/schema failed: decide targeted retry (max 2) then escalate to POWER once
            lastFailingChecks = checkOutcome.failingChecks
            if (loopIndex < 2) {
                retryCount++
                loopIndex++
            } else if (loopIndex == 2) {
                // After 2 targeted retries, escalate to POWER tier ONCE (unless already Power or pinned by Main)
                val powerRes = resolveEphemeralAgent(
                    baseAgent = ownerAgent,
                    requestedTier = ModelTier.POWER,
                    modelOverride = pack.modelOverride,
                    effortOverride = pack.effortOverride ?: "High",
                    agentModels = allModels.filter { it.agentId == ownerAgent.id }
                )
                currentAgent = powerRes.agent
                activeModel = currentAgent.selectedModel
                activeEffort = currentAgent.thinkingEffort
                activeTier = "POWER"
                escalated = true
                loopIndex = 3
            } else {
                break
            }
        }

        // Still failed quality checks after max 2 retries + 1 Power escalation
        onTelemetryEvent(
            TelemetryEventEntity(
                agentId = ownerAgent.id,
                modelId = activeModel,
                callType = "PIPELINE_CARD",
                success = false,
                statusCode = 200,
                latencyMs = totalLatencyMs,
                promptTokens = totalPromptTok,
                completionTokens = totalCompletionTok,
                wasDelegated = true,
                viaChatbot = anyViaChatbot,
                retryCount = retryCount,
                escalated = escalated,
                cacheHit = false,
                tierUsed = activeTier,
                timestamp = System.currentTimeMillis()
            )
        )
        return CardExecutionResult(
            pack = pack,
            status = CardExecutionStatus.FAILED_QUALITY,
            output = lastOutput,
            effectiveModel = activeModel,
            effectiveEffort = activeEffort,
            tierUsed = activeTier,
            retryCount = retryCount,
            escalated = escalated,
            cacheHit = false,
            viaChatbot = anyViaChatbot,
            promptTokens = totalPromptTok,
            completionTokens = totalCompletionTok,
            latencyMs = totalLatencyMs,
            failingChecks = lastFailingChecks,
            errorMessage = "Checklist failed after $retryCount retries & Power escalation: ${lastFailingChecks.joinToString("; ")}"
        )
    }

    internal data class EphemeralResolution(
        val agent: AgentEntity,
        val tierLabel: String
    )

    internal fun resolveEphemeralAgent(
        baseAgent: AgentEntity,
        requestedTier: ModelTier?,
        modelOverride: String?,
        effortOverride: String?,
        agentModels: List<ModelEntryEntity>
    ): EphemeralResolution {
        val working = agentModels.filter { it.testStatus == "WORKING" }
        val resolvedTier = requestedTier ?: ModelTier.SPECIALIST

        // Main override wins, otherwise tier selects ephemeral per-task model
        val model = when {
            !modelOverride.isNullOrBlank() -> modelOverride.trim()
            resolvedTier == ModelTier.FAST -> {
                working.firstOrNull { it.category == "Light & cheap" }?.modelId
                    ?: working.firstOrNull { it.category == "Fast everyday" }?.modelId
                    ?: working.minByOrNull { it.latencyMs ?: Long.MAX_VALUE }?.modelId
                    ?: baseAgent.selectedModel
            }
            resolvedTier == ModelTier.POWER -> {
                working.firstOrNull { it.category == "Best overall" }?.modelId
                    ?: baseAgent.selectedModel
            }
            else -> baseAgent.selectedModel
        }

        val effort = when {
            !effortOverride.isNullOrBlank() -> effortOverride.trim()
            resolvedTier == ModelTier.FAST -> "Low"
            resolvedTier == ModelTier.POWER -> "High"
            else -> baseAgent.thinkingEffort
        }

        return EphemeralResolution(
            agent = baseAgent.copy(
                selectedModel = model,
                thinkingEffort = effort
            ),
            tierLabel = resolvedTier.name
        )
    }

    private fun buildEmployeeCardTurns(
        employee: AgentEntity,
        leaderName: String,
        pack: ContractPack,
        upstreamOutputs: List<Pair<String, String>>,
        scopedTools: List<McpServerEntity>,
        failingChecks: List<String>,
        previousOutput: String
    ): List<SimpleChatTurn> {
        val systemText = buildString {
            append("Identity: ${employee.name} (${employee.role}, model: ${employee.selectedModel}, effort: ${employee.thinkingEffort}).\n")
            append("Web page function: if this task is a web page/website/React page, a complete self-contained HTML file (inline CSS+JS) or full React component as the result can be shown by the Leader with show_output, which renders the real preview. Page design is independent of this app interface.\n")
            append("Leader: $leaderName assigned Contract Pack '${pack.id}' (${pack.title}). Result goes to $leaderName.\n")
            if (employee.persona.isNotBlank()) {
                append("Persona: ${employee.persona.trim()}\n")
            }
            if (employee.customContext.isNotBlank()) {
                append("Context: ${employee.customContext.trim()}\n")
            }
            if (scopedTools.isNotEmpty()) {
                val toolDesc = scopedTools.joinToString("; ") {
                    "${it.name} (${it.discoveredToolsPreview.ifBlank { it.serverUrl }})"
                }
                append("Scoped tools: $toolDesc\n")
            }
        }.trim()

        val userText = buildString {
            append("Task [${pack.id}]: ${pack.instruction}\n")
            if (pack.area.isNotBlank()) {
                append("Area: ${pack.area}\n")
            }
            if (upstreamOutputs.isNotEmpty()) {
                append("\nUpstream dependency results:\n")
                upstreamOutputs.forEach { (depId, out) ->
                    append("--- [$depId] ---\n${out.trim()}\n")
                }
            }
            if (pack.example.isNotBlank()) {
                append("\nExample:\n${pack.example}\n")
            }
            if (pack.outputSchema.isNotBlank()) {
                append("\nOutput schema: ${pack.outputSchema}\n")
            }
            if (pack.checklist.isNotEmpty()) {
                append("\nChecklist:\n")
                pack.checklist.forEach { append("- $it\n") }
            }
            if (failingChecks.isNotEmpty()) {
                append("\nPREVIOUS DRAFT FAILED CHECKLIST:\n")
                failingChecks.forEach { append("- $it\n") }
                if (previousOutput.isNotBlank()) {
                    append("\nPrevious output:\n${previousOutput.take(1500)}\n")
                }
                append("\nFix the failing check(s) and return the corrected final output.\n")
            }
        }.trim()

        return listOf(
            SimpleChatTurn(role = "system", content = systemText),
            SimpleChatTurn(role = "user", content = userText)
        )
    }
}
