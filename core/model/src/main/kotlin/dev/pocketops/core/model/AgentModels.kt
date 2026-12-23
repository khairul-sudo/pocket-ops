package dev.pocketops.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
enum class RiskLevel {
    READ,
    WRITE,
    DESTRUCTIVE,
}

@Serializable
enum class ToolPolicy {
    AUTO_ALLOW,
    ALWAYS_ASK,
    DISABLED,
}

@Serializable
enum class ToolSource {
    DEVICE,
    MCP_REMOTE,
    DEMO,
}

@Serializable
data class ToolDefinition(
    val name: String,
    val description: String,
    val riskLevel: RiskLevel,
    val source: ToolSource,
    val serverName: String? = null,
    val inputSchema: JsonObject,
)

interface AgentTool {
    val definition: ToolDefinition
    suspend fun execute(arguments: JsonObject): ToolResult
}

@Serializable
data class ToolCall(
    val id: String,
    val toolName: String,
    val arguments: JsonObject,
)

@Serializable
data class ToolResult(
    val toolCallId: String,
    val toolName: String,
    val isSuccess: Boolean,
    val output: String,
    val durationMs: Long = 0L,
)

@Serializable
enum class ConversationRole {
    USER,
    ASSISTANT,
    TOOL,
}

@Serializable
data class ConversationMessage(
    val id: String,
    val role: ConversationRole,
    val content: String = "",
    val toolCalls: List<ToolCall> = emptyList(),
    val toolResult: ToolResult? = null,
    val timestampMs: Long = System.currentTimeMillis(),
)

@Serializable
enum class TraceStatus {
    RUNNING,
    AWAITING_APPROVAL,
    COMPLETED,
    REJECTED,
    BLOCKED,
    FAILED,
}

@Serializable
data class TraceStep(
    val id: String,
    val toolName: String,
    val source: ToolSource,
    val riskLevel: RiskLevel,
    val argumentsSummary: String,
    val rawArguments: String,
    val status: TraceStatus,
    val outputSummary: String? = null,
    val durationMs: Long? = null,
)

data class ApprovalRequest(
    val call: ToolCall,
    val definition: ToolDefinition,
    val humanSummary: String,
)

sealed interface ApprovalDecision {
    data object Approve : ApprovalDecision
    data class ApproveWithEdits(val editedArguments: JsonObject) : ApprovalDecision
    data class Reject(val reason: String = "Rejected by user") : ApprovalDecision
}

@Serializable
data class AuditEntry(
    val id: String,
    val timestampMs: Long,
    val toolName: String,
    val source: ToolSource,
    val riskLevel: RiskLevel,
    val argumentsJson: String,
    val outcome: TraceStatus,
    val durationMs: Long,
    val outputPreview: String,
)

@Serializable
enum class McpConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR,
}

@Serializable
data class McpServerConfig(
    val id: String,
    val name: String,
    val endpointUrl: String,
    val bearerToken: String? = null,
    val status: McpConnectionStatus = McpConnectionStatus.DISCONNECTED,
    val discoveredToolCount: Int = 0,
    val lastError: String? = null,
)

sealed interface AgentRunState {
    data object Idle : AgentRunState
    data class Planning(val stepIndex: Int) : AgentRunState
    data class ExecutingTool(val toolName: String, val stepIndex: Int) : AgentRunState
    data class AwaitingApproval(val request: ApprovalRequest) : AgentRunState
    data class Completed(val finalResponse: String) : AgentRunState
    data class Error(val message: String) : AgentRunState
}
