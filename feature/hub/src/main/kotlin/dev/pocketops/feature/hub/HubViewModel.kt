package dev.pocketops.feature.hub

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.pocketops.core.agent.AuditLogRepository
import dev.pocketops.core.agent.McpServerManager
import dev.pocketops.core.agent.PolicyEngine
import dev.pocketops.core.agent.ToolRegistry
import dev.pocketops.core.model.AuditEntry
import dev.pocketops.core.model.McpServerConfig
import dev.pocketops.core.model.ToolDefinition
import dev.pocketops.core.model.ToolPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ToolPolicyItem(
    val definition: ToolDefinition,
    val policy: ToolPolicy,
)

data class HubUiState(
    val tools: List<ToolPolicyItem> = emptyList(),
    val servers: List<McpServerConfig> = emptyList(),
    val auditEntries: List<AuditEntry> = emptyList(),
    val useGeminiLive: Boolean = false,
    val geminiApiKey: String = "",
    val mcpStatusMessage: String? = null,
)

class HubViewModel(
    private val toolRegistry: ToolRegistry,
    private val policyEngine: PolicyEngine,
    private val mcpServerManager: McpServerManager,
    private val auditLog: AuditLogRepository,
    private val useGeminiFlow: MutableStateFlow<Boolean>,
    private val geminiApiKeyFlow: MutableStateFlow<String>,
) : ViewModel() {

    private val mcpStatusMessage = MutableStateFlow<String?>(null)

    private val toolsAndPolicies = combine(
        toolRegistry.tools,
        policyEngine.overrides,
    ) { toolsMap, _ ->
        toolsMap.values
            .map { tool ->
                ToolPolicyItem(
                    definition = tool.definition,
                    policy = policyEngine.policyFor(tool.definition),
                )
            }
            .sortedBy { it.definition.name }
    }

    private val providerState = combine(
        useGeminiFlow,
        geminiApiKeyFlow,
        mcpStatusMessage,
    ) { useGemini, apiKey, status ->
        Triple(useGemini, apiKey, status)
    }

    val uiState: StateFlow<HubUiState> = combine(
        toolsAndPolicies,
        mcpServerManager.servers,
        auditLog.entries,
        providerState,
    ) { tools, servers, audit, (useGemini, apiKey, status) ->
        HubUiState(
            tools = tools,
            servers = servers,
            auditEntries = audit,
            useGeminiLive = useGemini,
            geminiApiKey = apiKey,
            mcpStatusMessage = status,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HubUiState(),
    )

    fun setToolPolicy(toolName: String, policy: ToolPolicy) {
        policyEngine.setPolicy(toolName, policy)
    }

    fun setUseGeminiLive(enabled: Boolean) {
        useGeminiFlow.value = enabled
    }

    fun setGeminiApiKey(key: String) {
        geminiApiKeyFlow.value = key
    }

    fun addMcpServer(name: String, endpointUrl: String, bearerToken: String) {
        if (name.isBlank() || endpointUrl.isBlank()) {
            mcpStatusMessage.value = "Server name and endpoint URL are required."
            return
        }
        viewModelScope.launch {
            mcpStatusMessage.value = "Connecting to $name..."
            val result = mcpServerManager.addAndConnect(name, endpointUrl, bearerToken)
            mcpStatusMessage.value = result.fold(
                onSuccess = { "Connected to ${it.name} (${it.discoveredToolCount} tools discovered)." },
                onFailure = { "Failed: ${it.message}" },
            )
        }
    }

    fun removeMcpServer(serverId: String) {
        mcpServerManager.removeServer(serverId)
    }

    fun clearAuditLog() {
        auditLog.clear()
    }
}
