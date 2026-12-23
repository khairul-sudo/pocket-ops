package dev.pocketops.core.llm

import dev.pocketops.core.model.ConversationMessage
import dev.pocketops.core.model.ToolCall
import dev.pocketops.core.model.ToolDefinition

data class LlmResponse(
    val assistantMessage: String? = null,
    val toolCalls: List<ToolCall> = emptyList(),
    val finishReason: String = "STOP",
)

interface LlmClient {
    val providerName: String

    suspend fun complete(
        systemPrompt: String,
        history: List<ConversationMessage>,
        tools: List<ToolDefinition>,
    ): LlmResponse
}
