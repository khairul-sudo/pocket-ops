package dev.pocketops.core.agent

import dev.pocketops.core.model.RiskLevel
import dev.pocketops.core.model.ToolDefinition
import dev.pocketops.core.model.ToolPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Enforces runtime tool permissions independently of LLM instructions.
 * Safe default: READ -> AUTO_ALLOW; WRITE / DESTRUCTIVE -> ALWAYS_ASK.
 */
class PolicyEngine {
    private val _overrides = MutableStateFlow<Map<String, ToolPolicy>>(emptyMap())
    val overrides: StateFlow<Map<String, ToolPolicy>> = _overrides.asStateFlow()

    fun policyFor(definition: ToolDefinition): ToolPolicy {
        return _overrides.value[definition.name] ?: defaultPolicyFor(definition.riskLevel)
    }

    fun setPolicy(toolName: String, policy: ToolPolicy) {
        _overrides.update { it + (toolName to policy) }
    }

    fun defaultPolicyFor(riskLevel: RiskLevel): ToolPolicy = when (riskLevel) {
        RiskLevel.READ -> ToolPolicy.AUTO_ALLOW
        RiskLevel.WRITE, RiskLevel.DESTRUCTIVE -> ToolPolicy.ALWAYS_ASK
    }
}
