package dev.pocketops.core.mcp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

@Serializable
data class JsonRpcRequest(
    val jsonrpc: String = "2.0",
    val id: String,
    val method: String,
    val params: JsonObject = buildJsonObject { },
)

@Serializable
data class JsonRpcError(
    val code: Int,
    val message: String,
    val data: JsonElement? = null,
)

@Serializable
data class JsonRpcResponse(
    val jsonrpc: String = "2.0",
    val id: String? = null,
    val result: JsonObject? = null,
    val error: JsonRpcError? = null,
)

@Serializable
data class McpServerInfo(
    val name: String = "unknown",
    val version: String = "0.0.0",
)

@Serializable
data class McpInitializeResult(
    val protocolVersion: String = "2025-03-26",
    val serverInfo: McpServerInfo = McpServerInfo(),
)

@Serializable
data class McpToolDescriptor(
    val name: String,
    val description: String = "",
    val inputSchema: JsonObject = buildJsonObject { },
)

@Serializable
data class McpListToolsResult(
    val tools: List<McpToolDescriptor> = emptyList(),
)

@Serializable
data class McpContentBlock(
    val type: String = "text",
    val text: String? = null,
)

@Serializable
data class McpCallToolResult(
    val content: List<McpContentBlock> = emptyList(),
    val isError: Boolean = false,
)
