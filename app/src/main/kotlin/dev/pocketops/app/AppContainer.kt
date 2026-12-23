package dev.pocketops.app

import dev.pocketops.core.agent.AgentGuardrails
import dev.pocketops.core.agent.AgentOrchestrator
import dev.pocketops.core.agent.AuditLogRepository
import dev.pocketops.core.agent.McpServerManager
import dev.pocketops.core.agent.PolicyEngine
import dev.pocketops.core.agent.ToolRegistry
import dev.pocketops.core.llm.DemoLlmClient
import dev.pocketops.core.llm.GeminiLlmClient
import dev.pocketops.core.llm.LlmClient
import dev.pocketops.core.mcp.HttpJsonRpcMcpClient
import dev.pocketops.feature.hub.HubViewModel
import dev.pocketops.feature.mission.MissionViewModel
import dev.pocketops.tools.device.DefaultDeviceTools
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Lightweight manual dependency graph keeping core modules framework-free.
 */
class AppContainer {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val useGeminiLive = MutableStateFlow(false)
    val geminiApiKey = MutableStateFlow("")

    private val demoLlmClient = DemoLlmClient()
    private val geminiLlmClient = GeminiLlmClient(apiKeyProvider = { geminiApiKey.value })

    val activeLlmClient: () -> LlmClient = {
        if (useGeminiLive.value && geminiApiKey.value.isNotBlank()) {
            geminiLlmClient
        } else {
            demoLlmClient
        }
    }

    val providerLabel: StateFlow<String> = useGeminiLive
        .map { live -> if (live) geminiLlmClient.providerName else demoLlmClient.providerName }
        .stateIn(appScope, SharingStarted.Eagerly, demoLlmClient.providerName)

    val toolRegistry = ToolRegistry(DefaultDeviceTools.createAll())
    val policyEngine = PolicyEngine()
    val auditLog = AuditLogRepository()
    val mcpClient = HttpJsonRpcMcpClient()
    val mcpServerManager = McpServerManager(mcpClient, toolRegistry)

    val orchestrator = AgentOrchestrator(
        llmClientProvider = activeLlmClient,
        toolRegistry = toolRegistry,
        policyEngine = policyEngine,
        auditLog = auditLog,
        guardrails = AgentGuardrails(),
    )

    val missionViewModel = MissionViewModel(
        orchestrator = orchestrator,
        providerLabelFlow = providerLabel,
    )

    val hubViewModel = HubViewModel(
        toolRegistry = toolRegistry,
        policyEngine = policyEngine,
        mcpServerManager = mcpServerManager,
        auditLog = auditLog,
        useGeminiFlow = useGeminiLive,
        geminiApiKeyFlow = geminiApiKey,
    )
}
