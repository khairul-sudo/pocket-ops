package dev.pocketops.core.mcp

import dev.pocketops.core.model.AgentTool
import dev.pocketops.core.model.McpServerConfig
import dev.pocketops.core.model.RiskLevel
import dev.pocketops.core.model.ToolDefinition
import dev.pocketops.core.model.ToolResult
import dev.pocketops.core.model.ToolSource
import kotlinx.serialization.json.JsonObject

/**
 * Adapts a dynamically discovered remote MCP tool into a unified [AgentTool]
 * so it participates in PolicyEngine checks, HITL approvals, and Audit Logging.
 */
class McpToolAdapter(
    private val server: McpServerConfig,
    private val descriptor: McpToolDescriptor,
    private val mcpClient: McpClient,
) : AgentTool {

    private val namespacedName: String =
        "${server.name.lowercase().replace(Regex("[^a-z0-9]+"), "_")}.${descriptor.name}"

    override val definition: ToolDefinition = ToolDefinition(
        name = namespacedName,
        description = descriptor.description.ifBlank { "Remote MCP tool from ${server.name}" },
        riskLevel = inferRiskLevel(descriptor.name),
        source = ToolSource.MCP_REMOTE,
        serverName = server.name,
        inputSchema = descriptor.inputSchema,
    )

    override suspend fun execute(arguments: JsonObject): ToolResult {
        val start = System.currentTimeMillis()
        return try {
            val result = mcpClient.callTool(
                server = server,
                toolName = descriptor.name,
                arguments = arguments,
            )
            val text = result.content.mapNotNull { it.text }.joinToString("\n")
                .ifBlank { "(empty MCP response)" }
            ToolResult(
                toolCallId = "",
                toolName = definition.name,
                isSuccess = !result.isError,
                output = text,
                durationMs = System.currentTimeMillis() - start,
            )
        } catch (t: Throwable) {
            ToolResult(
                toolCallId = "",
                toolName = definition.name,
                isSuccess = false,
                output = "MCP call failed: ${t.message ?: t::class.simpleName}",
                durationMs = System.currentTimeMillis() - start,
            )
        }
    }

    companion object {
        /**
         * Conservative default: treat remote tools as WRITE unless their name clearly signals read-only.
         */
        fun inferRiskLevel(rawName: String): RiskLevel {
            val lower = rawName.lowercase()
            return when {
                lower.contains("delete") || lower.contains("remove") || lower.contains("drop") ->
                    RiskLevel.DESTRUCTIVE
                lower.startsWith("get") || lower.startsWith("list") || lower.startsWith("search") ||
                    lower.startsWith("read") || lower.startsWith("fetch") || lower.startsWith("find") ->
                    RiskLevel.READ
                else -> RiskLevel.WRITE
            }
        }
    }
}
