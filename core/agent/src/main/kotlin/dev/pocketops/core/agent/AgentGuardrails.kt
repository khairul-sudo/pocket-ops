package dev.pocketops.core.agent

data class AgentGuardrails(
    val maxSteps: Int = 8,
    val maxRepeatedIdenticalCalls: Int = 2,
    val toolTimeoutMs: Long = 15_000L,
)
