package dev.pocketops.core.agent

import dev.pocketops.core.llm.LlmClient
import dev.pocketops.core.model.AgentRunState
import dev.pocketops.core.model.ApprovalDecision
import dev.pocketops.core.model.ApprovalRequest
import dev.pocketops.core.model.AuditEntry
import dev.pocketops.core.model.ConversationMessage
import dev.pocketops.core.model.ConversationRole
import dev.pocketops.core.model.RiskLevel
import dev.pocketops.core.model.ToolCall
import dev.pocketops.core.model.ToolPolicy
import dev.pocketops.core.model.ToolResult
import dev.pocketops.core.model.ToolSource
import dev.pocketops.core.model.TraceStatus
import dev.pocketops.core.model.TraceStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

/**
 * Multi-step Agentic Orchestrator implementing:
 * - Plan -> Tool Call -> Policy Check -> HITL Approval -> Execute -> Observe loop
 * - Guardrails (maxSteps, identical call loop detection, per-tool timeout)
 * - Live observable state & execution trace for Compose UI
 */
class AgentOrchestrator(
    private val llmClientProvider: () -> LlmClient,
    private val toolRegistry: ToolRegistry,
    private val policyEngine: PolicyEngine,
    private val auditLog: AuditLogRepository,
    private val guardrails: AgentGuardrails = AgentGuardrails(),
) {
    private val _messages = MutableStateFlow<List<ConversationMessage>>(emptyList())
    val messages: StateFlow<List<ConversationMessage>> = _messages.asStateFlow()

    private val _traceSteps = MutableStateFlow<List<TraceStep>>(emptyList())
    val traceSteps: StateFlow<List<TraceStep>> = _traceSteps.asStateFlow()

    private val _runState = MutableStateFlow<AgentRunState>(AgentRunState.Idle)
    val runState: StateFlow<AgentRunState> = _runState.asStateFlow()

    @Volatile
    private var pendingApproval: CompletableDeferred<ApprovalDecision>? = null

    suspend fun runMission(
        userGoal: String,
        systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    ): AgentRunState {
        val trimmed = userGoal.trim()
        if (trimmed.isEmpty()) return AgentRunState.Idle

        val userMessage = ConversationMessage(
            id = newId("msg"),
            role = ConversationRole.USER,
            content = trimmed,
        )
        _messages.update { it + userMessage }
        _traceSteps.value = emptyList()

        val callFingerprints = mutableMapOf<String, Int>()
        var stepCount = 0

        return try {
            while (stepCount < guardrails.maxSteps) {
                stepCount++
                _runState.value = AgentRunState.Planning(stepCount)

                val enabledToolDefs = toolRegistry.allDefinitions().filter { def ->
                    policyEngine.policyFor(def) != ToolPolicy.DISABLED
                }

                val response = llmClientProvider().complete(
                    systemPrompt = systemPrompt,
                    history = _messages.value,
                    tools = enabledToolDefs,
                )

                val assistantMsg = ConversationMessage(
                    id = newId("msg"),
                    role = ConversationRole.ASSISTANT,
                    content = response.assistantMessage.orEmpty(),
                    toolCalls = response.toolCalls,
                )
                if (assistantMsg.content.isNotBlank() || assistantMsg.toolCalls.isNotEmpty()) {
                    _messages.update { it + assistantMsg }
                }

                if (response.toolCalls.isEmpty()) {
                    val finalState = AgentRunState.Completed(
                        finalResponse = response.assistantMessage ?: "Done."
                    )
                    _runState.value = finalState
                    return finalState
                }

                for (call in response.toolCalls) {
                    val fingerprint = "${call.toolName}:${call.arguments}"
                    val seenCount = (callFingerprints[fingerprint] ?: 0) + 1
                    callFingerprints[fingerprint] = seenCount

                    val result = if (seenCount > guardrails.maxRepeatedIdenticalCalls) {
                        recordSyntheticFailure(
                            call = call,
                            status = TraceStatus.BLOCKED,
                            reason = "Guardrail blocked repeated identical tool call (${call.toolName}).",
                        )
                    } else {
                        executeToolWithPolicy(call = call, stepIndex = stepCount)
                    }

                    _messages.update {
                        it + ConversationMessage(
                            id = newId("msg"),
                            role = ConversationRole.TOOL,
                            content = result.output,
                            toolResult = result,
                        )
                    }
                }
            }

            val limitError = AgentRunState.Error(
                "Stopped after reaching guardrail limit of ${guardrails.maxSteps} reasoning steps."
            )
            _runState.value = limitError
            limitError
        } catch (ce: CancellationException) {
            pendingApproval?.cancel()
            pendingApproval = null
            _runState.value = AgentRunState.Idle
            throw ce
        } catch (t: Throwable) {
            val err = AgentRunState.Error(t.message ?: "Unexpected agent failure")
            _runState.value = err
            err
        }
    }

    fun submitApprovalDecision(decision: ApprovalDecision) {
        pendingApproval?.complete(decision)
    }

    fun resetSession() {
        pendingApproval?.cancel()
        pendingApproval = null
        _messages.value = emptyList()
        _traceSteps.value = emptyList()
        _runState.value = AgentRunState.Idle
    }

    private suspend fun executeToolWithPolicy(call: ToolCall, stepIndex: Int): ToolResult {
        val tool = toolRegistry.get(call.toolName)
            ?: return recordSyntheticFailure(
                call = call,
                status = TraceStatus.FAILED,
                reason = "Tool '${call.toolName}' is not registered.",
            )

        val def = tool.definition
        val policy = policyEngine.policyFor(def)
        val traceId = newId("trace")

        if (policy == ToolPolicy.DISABLED) {
            val blockedResult = ToolResult(
                toolCallId = call.id,
                toolName = call.toolName,
                isSuccess = false,
                output = "Tool '${call.toolName}' is disabled by user policy.",
            )
            addTraceStep(
                TraceStep(
                    id = traceId,
                    toolName = call.toolName,
                    source = def.source,
                    riskLevel = def.riskLevel,
                    argumentsSummary = summarizeArgs(call.arguments),
                    rawArguments = call.arguments.toString(),
                    status = TraceStatus.BLOCKED,
                    outputSummary = blockedResult.output,
                    durationMs = 0L,
                )
            )
            auditLog.record(
                AuditEntry(
                    id = newId("audit"),
                    timestampMs = System.currentTimeMillis(),
                    toolName = call.toolName,
                    source = def.source,
                    riskLevel = def.riskLevel,
                    argumentsJson = call.arguments.toString(),
                    outcome = TraceStatus.BLOCKED,
                    durationMs = 0L,
                    outputPreview = blockedResult.output,
                )
            )
            return blockedResult
        }

        var effectiveArgs = call.arguments

        if (policy == ToolPolicy.ALWAYS_ASK) {
            addTraceStep(
                TraceStep(
                    id = traceId,
                    toolName = call.toolName,
                    source = def.source,
                    riskLevel = def.riskLevel,
                    argumentsSummary = summarizeArgs(call.arguments),
                    rawArguments = call.arguments.toString(),
                    status = TraceStatus.AWAITING_APPROVAL,
                )
            )

            val approvalDeferred = CompletableDeferred<ApprovalDecision>()
            pendingApproval = approvalDeferred
            _runState.value = AgentRunState.AwaitingApproval(
                ApprovalRequest(
                    call = call,
                    definition = def,
                    humanSummary = buildHumanApprovalSummary(call),
                )
            )

            val decision = try {
                approvalDeferred.await()
            } finally {
                pendingApproval = null
            }

            when (decision) {
                ApprovalDecision.Approve -> Unit
                is ApprovalDecision.ApproveWithEdits -> {
                    effectiveArgs = decision.editedArguments
                }
                is ApprovalDecision.Reject -> {
                    val rejected = ToolResult(
                        toolCallId = call.id,
                        toolName = call.toolName,
                        isSuccess = false,
                        output = decision.reason,
                    )
                    updateTraceStep(traceId) {
                        it.copy(
                            status = TraceStatus.REJECTED,
                            outputSummary = decision.reason,
                            durationMs = 0L,
                        )
                    }
                    auditLog.record(
                        AuditEntry(
                            id = newId("audit"),
                            timestampMs = System.currentTimeMillis(),
                            toolName = call.toolName,
                            source = def.source,
                            riskLevel = def.riskLevel,
                            argumentsJson = call.arguments.toString(),
                            outcome = TraceStatus.REJECTED,
                            durationMs = 0L,
                            outputPreview = decision.reason,
                        )
                    )
                    return rejected
                }
            }

            updateTraceStep(traceId) {
                it.copy(
                    argumentsSummary = summarizeArgs(effectiveArgs),
                    rawArguments = effectiveArgs.toString(),
                    status = TraceStatus.RUNNING,
                )
            }
        } else {
            addTraceStep(
                TraceStep(
                    id = traceId,
                    toolName = call.toolName,
                    source = def.source,
                    riskLevel = def.riskLevel,
                    argumentsSummary = summarizeArgs(effectiveArgs),
                    rawArguments = effectiveArgs.toString(),
                    status = TraceStatus.RUNNING,
                )
            )
        }

        _runState.value = AgentRunState.ExecutingTool(call.toolName, stepIndex)
        val startMs = System.currentTimeMillis()
        val rawResult = try {
            withTimeout(guardrails.toolTimeoutMs) {
                tool.execute(effectiveArgs)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            ToolResult(
                toolCallId = call.id,
                toolName = call.toolName,
                isSuccess = false,
                output = "Tool execution failed: ${t.message ?: t::class.simpleName}",
                durationMs = System.currentTimeMillis() - startMs,
            )
        }

        val finalDuration = if (rawResult.durationMs > 0) rawResult.durationMs else (System.currentTimeMillis() - startMs)
        val finalResult = rawResult.copy(toolCallId = call.id, durationMs = finalDuration)
        val finalStatus = if (finalResult.isSuccess) TraceStatus.COMPLETED else TraceStatus.FAILED

        updateTraceStep(traceId) {
            it.copy(
                status = finalStatus,
                outputSummary = finalResult.output.take(180),
                durationMs = finalDuration,
            )
        }

        auditLog.record(
            AuditEntry(
                id = newId("audit"),
                timestampMs = System.currentTimeMillis(),
                toolName = call.toolName,
                source = def.source,
                riskLevel = def.riskLevel,
                argumentsJson = effectiveArgs.toString(),
                outcome = finalStatus,
                durationMs = finalDuration,
                outputPreview = finalResult.output.take(160),
            )
        )

        return finalResult
    }

    private fun recordSyntheticFailure(
        call: ToolCall,
        status: TraceStatus,
        reason: String,
    ): ToolResult {
        val result = ToolResult(
            toolCallId = call.id,
            toolName = call.toolName,
            isSuccess = false,
            output = reason,
        )
        addTraceStep(
            TraceStep(
                id = newId("trace"),
                toolName = call.toolName,
                source = ToolSource.DEVICE,
                riskLevel = RiskLevel.READ,
                argumentsSummary = summarizeArgs(call.arguments),
                rawArguments = call.arguments.toString(),
                status = status,
                outputSummary = reason,
                durationMs = 0L,
            )
        )
        auditLog.record(
            AuditEntry(
                id = newId("audit"),
                timestampMs = System.currentTimeMillis(),
                toolName = call.toolName,
                source = ToolSource.DEVICE,
                riskLevel = RiskLevel.READ,
                argumentsJson = call.arguments.toString(),
                outcome = status,
                durationMs = 0L,
                outputPreview = reason,
            )
        )
        return result
    }

    private fun addTraceStep(step: TraceStep) {
        _traceSteps.update { it + step }
    }

    private fun updateTraceStep(id: String, transform: (TraceStep) -> TraceStep) {
        _traceSteps.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    private fun summarizeArgs(args: JsonObject): String {
        if (args.isEmpty()) return "no arguments"
        return args.entries.take(3).joinToString(", ") { (k, v) ->
            val valueText = if (v is JsonPrimitive) v.content else v.toString()
            "$k=${valueText.take(32)}"
        }
    }

    private fun buildHumanApprovalSummary(call: ToolCall): String {
        val title = (call.arguments["title"] as? JsonPrimitive)?.content
        val start = (call.arguments["startTime"] as? JsonPrimitive)?.content
            ?: (call.arguments["when"] as? JsonPrimitive)?.content
        return when {
            title != null && start != null -> "$title ($start)"
            title != null -> title
            else -> summarizeArgs(call.arguments)
        }
    }

    private fun newId(prefix: String): String = "${prefix}_${UUID.randomUUID().toString().take(8)}"

    companion object {
        const val DEFAULT_SYSTEM_PROMPT =
            "You are PocketOps, a personal operations AI agent running on Android. " +
                "Always inspect read-only tools before proposing mutations. " +
                "Never fabricate tool outputs, and respect user rejections gracefully."
    }
}
