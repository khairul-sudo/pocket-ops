package dev.pocketops.core.agent

import dev.pocketops.core.model.AgentTool
import dev.pocketops.core.model.ToolDefinition
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class ToolRegistry(
    initialTools: List<AgentTool> = emptyList(),
) {
    private val _tools = MutableStateFlow(initialTools.associateBy { it.definition.name })
    val tools: StateFlow<Map<String, AgentTool>> = _tools.asStateFlow()

    fun register(tool: AgentTool) {
        _tools.update { it + (tool.definition.name to tool) }
    }

    fun registerAll(newTools: List<AgentTool>) {
        _tools.update { current -> current + newTools.associateBy { it.definition.name } }
    }

    fun unregisterByServer(serverName: String) {
        _tools.update { current ->
            current.filterValues { it.definition.serverName != serverName }
        }
    }

    fun get(toolName: String): AgentTool? = _tools.value[toolName]

    fun allDefinitions(): List<ToolDefinition> = _tools.value.values.map { it.definition }
}
