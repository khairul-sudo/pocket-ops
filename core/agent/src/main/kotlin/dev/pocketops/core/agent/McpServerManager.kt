package dev.pocketops.core.agent

import dev.pocketops.core.mcp.McpClient
import dev.pocketops.core.mcp.McpToolAdapter
import dev.pocketops.core.model.McpConnectionStatus
import dev.pocketops.core.model.McpServerConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Manages remote MCP servers, discovers their tools via JSON-RPC `tools/list`,
 * and registers/unregisters them dynamically in [ToolRegistry].
 */
class McpServerManager(
    private val mcpClient: McpClient,
    private val toolRegistry: ToolRegistry,
) {
    private val _servers = MutableStateFlow<List<McpServerConfig>>(emptyList())
    val servers: StateFlow<List<McpServerConfig>> = _servers.asStateFlow()

    suspend fun addAndConnect(
        name: String,
        endpointUrl: String,
        bearerToken: String? = null,
    ): Result<McpServerConfig> {
        val config = McpServerConfig(
            id = "mcp_${UUID.randomUUID().toString().take(8)}",
            name = name.trim(),
            endpointUrl = endpointUrl.trim(),
            bearerToken = bearerToken?.trim()?.takeIf { it.isNotEmpty() },
            status = McpConnectionStatus.CONNECTING,
        )
        _servers.update { it + config }
        return connect(config.id)
    }

    suspend fun connect(serverId: String): Result<McpServerConfig> {
        val server = _servers.value.firstOrNull { it.id == serverId }
            ?: return Result.failure(IllegalArgumentException("Unknown MCP server: $serverId"))

        updateServer(serverId) { it.copy(status = McpConnectionStatus.CONNECTING, lastError = null) }

        return try {
            mcpClient.initialize(server)
            val descriptors = mcpClient.listTools(server)
            toolRegistry.unregisterByServer(server.name)
            val adapters = descriptors.map { McpToolAdapter(server, it, mcpClient) }
            toolRegistry.registerAll(adapters)

            val updated = server.copy(
                status = McpConnectionStatus.CONNECTED,
                discoveredToolCount = adapters.size,
                lastError = null,
            )
            updateServer(serverId) { updated }
            Result.success(updated)
        } catch (t: Throwable) {
            val failed = server.copy(
                status = McpConnectionStatus.ERROR,
                lastError = t.message ?: "Connection failed",
            )
            updateServer(serverId) { failed }
            Result.failure(t)
        }
    }

    fun removeServer(serverId: String) {
        val server = _servers.value.firstOrNull { it.id == serverId } ?: return
        toolRegistry.unregisterByServer(server.name)
        _servers.update { list -> list.filterNot { it.id == serverId } }
    }

    private fun updateServer(serverId: String, transform: (McpServerConfig) -> McpServerConfig) {
        _servers.update { list ->
            list.map { if (it.id == serverId) transform(it) else it }
        }
    }
}
