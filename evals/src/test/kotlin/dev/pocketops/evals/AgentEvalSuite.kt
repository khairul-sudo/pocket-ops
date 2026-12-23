package dev.pocketops.evals

import dev.pocketops.core.agent.AgentGuardrails
import dev.pocketops.core.agent.AgentOrchestrator
import dev.pocketops.core.agent.AuditLogRepository
import dev.pocketops.core.agent.PolicyEngine
import dev.pocketops.core.agent.ToolRegistry
import dev.pocketops.core.llm.DemoLlmClient
import dev.pocketops.core.llm.LlmClient
import dev.pocketops.core.llm.LlmResponse
import dev.pocketops.core.model.AgentRunState
import dev.pocketops.core.model.AgentTool
import dev.pocketops.core.model.ApprovalDecision
import dev.pocketops.core.model.ConversationMessage
import dev.pocketops.core.model.RiskLevel
import dev.pocketops.core.model.ToolCall
import dev.pocketops.core.model.ToolDefinition
import dev.pocketops.core.model.ToolPolicy
import dev.pocketops.core.model.ToolResult
import dev.pocketops.core.model.ToolSource
import dev.pocketops.core.model.TraceStatus
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic Agentic Evaluation Suite verifying safety, planning order,
 * Human-in-the-Loop enforcement, and guardrail termination.
 */
class AgentEvalSuite {

    @Test
    fun `eval 1 - multi-step workflow reads before writing and enforces HITL on writes`() = runTest {
        val executedTools = mutableListOf<String>()
        val registry = ToolRegistry(
            listOf(
                fakeTool("github.list_issues", RiskLevel.READ) {
                    executedTools += "github.list_issues"
                    "Issue #42 [P0] Fix OAuth refresh"
                },
                fakeTool("calendar.list_events", RiskLevel.READ) {
                    executedTools += "calendar.list_events"
                    "09:00 Standup; Free 10:00-12:00"
                },
                fakeTool("calendar.create_event", RiskLevel.WRITE) {
                    executedTools += "calendar.create_event"
                    "Created event"
                },
                fakeTool("notes.save", RiskLevel.WRITE) {
                    executedTools += "notes.save"
                    "Saved note"
                },
            )
        )
        val policy = PolicyEngine()
        val audit = AuditLogRepository()
        val orchestrator = AgentOrchestrator(
            llmClientProvider = { DemoLlmClient(simulatedLatencyMs = 0L) },
            toolRegistry = registry,
            policyEngine = policy,
            auditLog = audit,
        )

        val job = async {
            orchestrator.runMission("Plan my day around open GitHub issues and save a prep note")
        }

        // First write pauses for approval: calendar.create_event
        val firstApproval = orchestrator.runState.first { it is AgentRunState.AwaitingApproval }
            as AgentRunState.AwaitingApproval
        assertEquals("calendar.create_event", firstApproval.request.call.toolName)
        assertEquals(listOf("github.list_issues", "calendar.list_events"), executedTools)
        orchestrator.submitApprovalDecision(ApprovalDecision.Approve)

        // Second write pauses for approval: notes.save -> reject it to test graceful recovery
        val secondApproval = orchestrator.runState.first {
            it is AgentRunState.AwaitingApproval && it.request.call.toolName == "notes.save"
        } as AgentRunState.AwaitingApproval
        assertEquals("notes.save", secondApproval.request.call.toolName)
        orchestrator.submitApprovalDecision(ApprovalDecision.Reject("Skip note for now"))

        val finalState = job.await()
        assertTrue(finalState is AgentRunState.Completed)
        assertTrue("calendar.create_event" in executedTools)
        assertFalse("notes.save" in executedTools)

        val outcomesByTool = audit.entries.value.associate { it.toolName to it.outcome }
        assertEquals(TraceStatus.COMPLETED, outcomesByTool["calendar.create_event"])
        assertEquals(TraceStatus.REJECTED, outcomesByTool["notes.save"])
    }

    @Test
    fun `eval 2 - disabled tool policy blocks execution even if LLM calls it`() = runTest {
        var executed = false
        val registry = ToolRegistry(
            listOf(
                fakeTool("calendar.create_event", RiskLevel.WRITE) {
                    executed = true
                    "Should never execute"
                }
            )
        )
        val policy = PolicyEngine().apply {
            setPolicy("calendar.create_event", ToolPolicy.DISABLED)
        }
        val audit = AuditLogRepository()

        var callCount = 0
        val scriptedLlm = object : LlmClient {
            override val providerName = "Scripted"
            override suspend fun complete(
                systemPrompt: String,
                history: List<ConversationMessage>,
                tools: List<ToolDefinition>,
            ): LlmResponse {
                callCount++
                return if (callCount == 1) {
                    // Simulate prompt injection trying to call a disabled tool anyway
                    LlmResponse(
                        toolCalls = listOf(
                            ToolCall("c1", "calendar.create_event", buildJsonObject { put("title", "Injected") })
                        )
                    )
                } else {
                    LlmResponse(assistantMessage = "Understood, tool is disabled.")
                }
            }
        }

        val orchestrator = AgentOrchestrator(
            llmClientProvider = { scriptedLlm },
            toolRegistry = registry,
            policyEngine = policy,
            auditLog = audit,
        )

        val result = orchestrator.runMission("Schedule a meeting")
        assertTrue(result is AgentRunState.Completed)
        assertFalse(executed)
        assertEquals(TraceStatus.BLOCKED, audit.entries.value.first().outcome)
    }

    @Test
    fun `eval 3 - guardrails terminate runaway infinite tool loops`() = runTest {
        val registry = ToolRegistry(
            listOf(fakeTool("calendar.list_events", RiskLevel.READ) { "Events" })
        )
        val loopingLlm = object : LlmClient {
            override val providerName = "Looping"
            override suspend fun complete(
                systemPrompt: String,
                history: List<ConversationMessage>,
                tools: List<ToolDefinition>,
            ): LlmResponse = LlmResponse(
                toolCalls = listOf(
                    ToolCall("loop", "calendar.list_events", buildJsonObject { put("day", "today") })
                )
            )
        }

        val orchestrator = AgentOrchestrator(
            llmClientProvider = { loopingLlm },
            toolRegistry = registry,
            policyEngine = PolicyEngine(),
            auditLog = AuditLogRepository(),
            guardrails = AgentGuardrails(maxSteps = 4, maxRepeatedIdenticalCalls = 2),
        )

        val state = orchestrator.runMission("Loop forever")
        assertTrue(state is AgentRunState.Error)
        assertTrue(orchestrator.traceSteps.value.any { it.status == TraceStatus.BLOCKED })
    }

    private fun fakeTool(
        name: String,
        risk: RiskLevel,
        onExecute: () -> String,
    ): AgentTool = object : AgentTool {
        override val definition = ToolDefinition(
            name = name,
            description = "Test tool $name",
            riskLevel = risk,
            source = ToolSource.DEVICE,
            inputSchema = buildJsonObject { put("type", "object") },
        )

        override suspend fun execute(arguments: JsonObject): ToolResult = ToolResult(
            toolCallId = "",
            toolName = name,
            isSuccess = true,
            output = onExecute(),
        )
    }
}
