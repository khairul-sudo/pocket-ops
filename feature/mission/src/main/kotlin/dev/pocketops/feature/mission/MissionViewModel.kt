package dev.pocketops.feature.mission

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.pocketops.core.agent.AgentOrchestrator
import dev.pocketops.core.model.AgentRunState
import dev.pocketops.core.model.ApprovalDecision
import dev.pocketops.core.model.ConversationMessage
import dev.pocketops.core.model.TraceStep
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MissionUiState(
    val messages: List<ConversationMessage> = emptyList(),
    val traceSteps: List<TraceStep> = emptyList(),
    val runState: AgentRunState = AgentRunState.Idle,
    val promptInput: String = "",
    val providerLabel: String = "Demo Mode (Offline)",
)

class MissionViewModel(
    private val orchestrator: AgentOrchestrator,
    private val providerLabelFlow: StateFlow<String>,
) : ViewModel() {

    private val promptInput = MutableStateFlow("")
    private var activeMissionJob: Job? = null

    val uiState: StateFlow<MissionUiState> = combine(
        orchestrator.messages,
        orchestrator.traceSteps,
        orchestrator.runState,
        promptInput,
        providerLabelFlow,
    ) { messages, traceSteps, runState, input, providerLabel ->
        MissionUiState(
            messages = messages,
            traceSteps = traceSteps,
            runState = runState,
            promptInput = input,
            providerLabel = providerLabel,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MissionUiState(),
    )

    fun onPromptChanged(value: String) {
        promptInput.value = value
    }

    fun submitMission(overridePrompt: String? = null) {
        val text = (overridePrompt ?: promptInput.value).trim()
        if (text.isEmpty()) return
        promptInput.value = ""

        activeMissionJob?.cancel()
        activeMissionJob = viewModelScope.launch {
            orchestrator.runMission(text)
        }
    }

    fun approvePendingAction() {
        orchestrator.submitApprovalDecision(ApprovalDecision.Approve)
    }

    fun rejectPendingAction(reason: String = "User rejected this action.") {
        orchestrator.submitApprovalDecision(ApprovalDecision.Reject(reason))
    }

    fun stopMission() {
        activeMissionJob?.cancel()
        activeMissionJob = null
    }

    fun resetSession() {
        activeMissionJob?.cancel()
        activeMissionJob = null
        orchestrator.resetSession()
    }
}
