package dev.pocketops.core.llm

import dev.pocketops.core.model.ConversationMessage
import dev.pocketops.core.model.ConversationRole
import dev.pocketops.core.model.ToolCall
import dev.pocketops.core.model.ToolDefinition
import kotlinx.coroutines.delay
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Deterministic offline LLM simulator so reviewers and HR can run the complete
 * multi-step agentic loop, tool execution trace, and HITL approval flow without an API key.
 */
class DemoLlmClient(
    private val simulatedLatencyMs: Long = 350L,
) : LlmClient {

    override val providerName: String = "Demo Mode (Offline)"

    override suspend fun complete(
        systemPrompt: String,
        history: List<ConversationMessage>,
        tools: List<ToolDefinition>,
    ): LlmResponse {
        if (simulatedLatencyMs > 0) delay(simulatedLatencyMs)

        val lastUserIndex = history.indexOfLast { it.role == ConversationRole.USER }
        val userPrompt = history.getOrNull(lastUserIndex)?.content.orEmpty().lowercase()
        val turnToolResults = if (lastUserIndex >= 0) {
            history.subList(lastUserIndex + 1, history.size)
                .mapNotNull { it.toolResult }
        } else {
            emptyList()
        }
        val calledTools = turnToolResults.map { it.toolName }.toSet()
        val availableTools = tools.map { it.name }.toSet()

        // Workflow 1: GitHub issues + Calendar deep-work planning + Prep note
        if (userPrompt.contains("github") || userPrompt.contains("issue") || userPrompt.contains("plan my day")) {
            if ("github.list_issues" in availableTools && "github.list_issues" !in calledTools) {
                return LlmResponse(
                    toolCalls = listOf(
                        ToolCall(
                            id = newId(),
                            toolName = "github.list_issues",
                            arguments = buildJsonObject {
                                put("state", "open")
                                put("limit", 5)
                            },
                        )
                    )
                )
            }
            if ("calendar.list_events" in availableTools && "calendar.list_events" !in calledTools) {
                return LlmResponse(
                    toolCalls = listOf(
                        ToolCall(
                            id = newId(),
                            toolName = "calendar.list_events",
                            arguments = buildJsonObject {
                                put("day", "tomorrow")
                            },
                        )
                    )
                )
            }
            if ("calendar.create_event" in availableTools && "calendar.create_event" !in calledTools) {
                return LlmResponse(
                    toolCalls = listOf(
                        ToolCall(
                            id = newId(),
                            toolName = "calendar.create_event",
                            arguments = buildJsonObject {
                                put("title", "Deep Work: Fix OAuth Token Refresh (#42)")
                                put("startTime", "Tomorrow 10:00")
                                put("durationMinutes", 90)
                                put("notes", "Highest-priority open issue from GitHub. Free slot verified against calendar.")
                            },
                        )
                    )
                )
            }
            if ("notes.save" in availableTools && "notes.save" !in calledTools) {
                return LlmResponse(
                    toolCalls = listOf(
                        ToolCall(
                            id = newId(),
                            toolName = "notes.save",
                            arguments = buildJsonObject {
                                put("title", "Prep Checklist: Issue #42")
                                put(
                                    "body",
                                    "1. Reproduce token expiry after 401\n2. Add mutex lock around refresh interceptor\n3. Run regression tests in :core:auth"
                                )
                            },
                        )
                    )
                )
            }

            val calendarOutcome = turnToolResults.firstOrNull { it.toolName == "calendar.create_event" }
            val noteOutcome = turnToolResults.firstOrNull { it.toolName == "notes.save" }
            return LlmResponse(
                assistantMessage = buildString {
                    appendLine("Mission complete. Here is your focus plan:")
                    appendLine()
                    appendLine("- **Top Priority:** Issue #42 — Fix OAuth Token Refresh crash (P0)")
                    appendLine(
                        "- **Calendar Block:** ${
                            if (calendarOutcome?.isSuccess == true) {
                                "Scheduled for Tomorrow 10:00–11:30 AM (approved)."
                            } else {
                                "Skipped (${calendarOutcome?.output ?: "not scheduled"})."
                            }
                        }"
                    )
                    appendLine(
                        "- **Prep Note:** ${
                            if (noteOutcome?.isSuccess == true) {
                                "Saved to local notes."
                            } else {
                                "Skipped (${noteOutcome?.output ?: "not saved"})."
                            }
                        }"
                    )
                }.trim()
            )
        }

        // Workflow 2: Reminder / Note workflow
        if (userPrompt.contains("remind") || userPrompt.contains("note")) {
            if ("notes.search" in availableTools && "notes.search" !in calledTools) {
                return LlmResponse(
                    toolCalls = listOf(
                        ToolCall(
                            id = newId(),
                            toolName = "notes.search",
                            arguments = buildJsonObject {
                                put("query", userPrompt.take(40))
                            },
                        )
                    )
                )
            }
            if ("reminders.schedule" in availableTools && "reminders.schedule" !in calledTools) {
                return LlmResponse(
                    toolCalls = listOf(
                        ToolCall(
                            id = newId(),
                            toolName = "reminders.schedule",
                            arguments = buildJsonObject {
                                put("title", "Follow up on personal ops task")
                                put("when", "Tomorrow 09:00")
                            },
                        )
                    )
                )
            }
            val reminderOutcome = turnToolResults.firstOrNull { it.toolName == "reminders.schedule" }
            return LlmResponse(
                assistantMessage = if (reminderOutcome?.isSuccess == true) {
                    "Checked your existing notes for duplicates and scheduled your reminder for Tomorrow at 09:00."
                } else {
                    "Checked your notes. The reminder was not scheduled (${reminderOutcome?.output ?: "rejected"})."
                }
            )
        }

        // Default workflow: inspect calendar + summarize capabilities
        if ("calendar.list_events" in availableTools && "calendar.list_events" !in calledTools) {
            return LlmResponse(
                toolCalls = listOf(
                    ToolCall(
                        id = newId(),
                        toolName = "calendar.list_events",
                        arguments = buildJsonObject { put("day", "today") },
                    )
                )
            )
        }

        return LlmResponse(
            assistantMessage = buildString {
                appendLine("I checked your current schedule in **Demo Mode**.")
                appendLine()
                appendLine("Try a multi-step mission like:")
                appendLine("• *\"Plan my day around open GitHub issues and save a prep note\"*")
                appendLine("• *\"Check my notes and set a reminder for tomorrow\"*")
                appendLine()
                append("To connect a live LLM, enter a Gemini API key in the **Tool Hub** tab.")
            }
        )
    }

    private fun newId(): String = "call_${UUID.randomUUID().toString().take(8)}"
}
