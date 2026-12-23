package dev.pocketops.tools.device

import dev.pocketops.core.model.AgentTool
import dev.pocketops.core.model.RiskLevel
import dev.pocketops.core.model.ToolDefinition
import dev.pocketops.core.model.ToolResult
import dev.pocketops.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class LocalNote(
    val id: String,
    val title: String,
    val body: String,
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class LocalCalendarEvent(
    val title: String,
    val startTime: String,
    val durationMinutes: Int,
    val notes: String = "",
)

data class LocalReminder(
    val title: String,
    val triggerWhen: String,
)

/**
 * In-memory local device data store used by built-in tools.
 * Swap with Room + Android CalendarContract / WorkManager in Phase 2 persistence.
 */
class DeviceWorkspaceStore {
    val notes = mutableListOf(
        LocalNote(
            id = "note_1",
            title = "Q4 Mobile Architecture Goals",
            body = "Migrate networking to Ktor 3, adopt Compose Multiplatform for shared core.",
        ),
        LocalNote(
            id = "note_2",
            title = "Standup Follow-ups",
            body = "Verify OAuth refresh token concurrency bug reported by QA.",
        ),
    )

    val calendarEvents = mutableListOf(
        LocalCalendarEvent(
            title = "Morning Team Standup",
            startTime = "Tomorrow 09:00",
            durationMinutes = 30,
        ),
        LocalCalendarEvent(
            title = "Design System Review",
            startTime = "Tomorrow 14:00",
            durationMinutes = 60,
        ),
    )

    val reminders = mutableListOf<LocalReminder>()
}

class ListCalendarEventsTool(
    private val store: DeviceWorkspaceStore,
) : AgentTool {
    override val definition = ToolDefinition(
        name = "calendar.list_events",
        description = "Read upcoming calendar events for a given day to find free focus slots.",
        riskLevel = RiskLevel.READ,
        source = ToolSource.DEVICE,
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "day",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "Target day, e.g. 'today' or 'tomorrow'")
                        }
                    )
                }
            )
        },
    )

    override suspend fun execute(arguments: JsonObject): ToolResult {
        val day = (arguments["day"] as? JsonPrimitive)?.content ?: "tomorrow"
        val formatted = store.calendarEvents.joinToString("\n") { event ->
            "- ${event.startTime} (${event.durationMinutes}m): ${event.title}"
        }
        return ToolResult(
            toolCallId = "",
            toolName = definition.name,
            isSuccess = true,
            output = "Events for $day:\n$formatted\nFree slots: 10:00–13:30, 15:30–17:30",
        )
    }
}

class CreateCalendarEventTool(
    private val store: DeviceWorkspaceStore,
) : AgentTool {
    override val definition = ToolDefinition(
        name = "calendar.create_event",
        description = "Create a new event on the user's calendar. Requires explicit user approval.",
        riskLevel = RiskLevel.WRITE,
        source = ToolSource.DEVICE,
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("title", buildJsonObject { put("type", "string") })
                    put("startTime", buildJsonObject { put("type", "string") })
                    put("durationMinutes", buildJsonObject { put("type", "integer") })
                    put("notes", buildJsonObject { put("type", "string") })
                }
            )
            put("required", buildJsonArray { add(JsonPrimitive("title")); add(JsonPrimitive("startTime")) })
        },
    )

    override suspend fun execute(arguments: JsonObject): ToolResult {
        val title = (arguments["title"] as? JsonPrimitive)?.content ?: "Focus Block"
        val startTime = (arguments["startTime"] as? JsonPrimitive)?.content ?: "Tomorrow 10:00"
        val duration = (arguments["durationMinutes"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 60
        val notes = (arguments["notes"] as? JsonPrimitive)?.content.orEmpty()

        store.calendarEvents += LocalCalendarEvent(title, startTime, duration, notes)
        return ToolResult(
            toolCallId = "",
            toolName = definition.name,
            isSuccess = true,
            output = "Created calendar event '$title' at $startTime ($duration min).",
        )
    }
}

class SearchNotesTool(
    private val store: DeviceWorkspaceStore,
) : AgentTool {
    override val definition = ToolDefinition(
        name = "notes.search",
        description = "Search local device notes by keyword.",
        riskLevel = RiskLevel.READ,
        source = ToolSource.DEVICE,
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("query", buildJsonObject { put("type", "string") })
                }
            )
        },
    )

    override suspend fun execute(arguments: JsonObject): ToolResult {
        val query = (arguments["query"] as? JsonPrimitive)?.content.orEmpty().lowercase()
        val matches = store.notes.filter {
            query.isBlank() || it.title.lowercase().contains(query) || it.body.lowercase().contains(query)
        }
        val output = if (matches.isEmpty()) {
            "No matching notes found for '$query'."
        } else {
            matches.joinToString("\n") { "- [${it.title}] ${it.body}" }
        }
        return ToolResult(
            toolCallId = "",
            toolName = definition.name,
            isSuccess = true,
            output = output,
        )
    }
}

class SaveNoteTool(
    private val store: DeviceWorkspaceStore,
) : AgentTool {
    override val definition = ToolDefinition(
        name = "notes.save",
        description = "Save a structured note to the local device store.",
        riskLevel = RiskLevel.WRITE,
        source = ToolSource.DEVICE,
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("title", buildJsonObject { put("type", "string") })
                    put("body", buildJsonObject { put("type", "string") })
                }
            )
            put("required", buildJsonArray { add(JsonPrimitive("title")); add(JsonPrimitive("body")) })
        },
    )

    override suspend fun execute(arguments: JsonObject): ToolResult {
        val title = (arguments["title"] as? JsonPrimitive)?.content ?: "Untitled Note"
        val body = (arguments["body"] as? JsonPrimitive)?.content.orEmpty()
        store.notes += LocalNote(id = "note_${store.notes.size + 1}", title = title, body = body)
        return ToolResult(
            toolCallId = "",
            toolName = definition.name,
            isSuccess = true,
            output = "Saved note '$title' (${body.length} chars).",
        )
    }
}

class ScheduleReminderTool(
    private val store: DeviceWorkspaceStore,
) : AgentTool {
    override val definition = ToolDefinition(
        name = "reminders.schedule",
        description = "Schedule a local reminder notification on the device.",
        riskLevel = RiskLevel.WRITE,
        source = ToolSource.DEVICE,
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("title", buildJsonObject { put("type", "string") })
                    put("when", buildJsonObject { put("type", "string") })
                }
            )
            put("required", buildJsonArray { add(JsonPrimitive("title")); add(JsonPrimitive("when")) })
        },
    )

    override suspend fun execute(arguments: JsonObject): ToolResult {
        val title = (arguments["title"] as? JsonPrimitive)?.content ?: "Reminder"
        val triggerWhen = (arguments["when"] as? JsonPrimitive)?.content ?: "Tomorrow 09:00"
        store.reminders += LocalReminder(title, triggerWhen)
        return ToolResult(
            toolCallId = "",
            toolName = definition.name,
            isSuccess = true,
            output = "Scheduled reminder '$title' for $triggerWhen.",
        )
    }
}

/**
 * Built-in demo GitHub tool so out-of-the-box demos showcase cross-domain planning
 * before the user connects a real remote MCP server in Tool Hub.
 */
class DemoGitHubIssuesTool : AgentTool {
    override val definition = ToolDefinition(
        name = "github.list_issues",
        description = "List open GitHub issues assigned to the user (Demo MCP connector).",
        riskLevel = RiskLevel.READ,
        source = ToolSource.DEMO,
        serverName = "GitHub (Demo)",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("state", buildJsonObject { put("type", "string") })
                    put("limit", buildJsonObject { put("type", "integer") })
                }
            )
        },
    )

    override suspend fun execute(arguments: JsonObject): ToolResult {
        return ToolResult(
            toolCallId = "",
            toolName = definition.name,
            isSuccess = true,
            output = """
                Open Issues:
                1. #42 [P0] Fix OAuth token refresh race condition on 401 retry
                2. #39 [P1] Add Compose preview tests for HITL approval bottom sheet
                3. #34 [P2] Export agent audit log as JSON
            """.trimIndent(),
        )
    }
}

object DefaultDeviceTools {
    fun createAll(store: DeviceWorkspaceStore = DeviceWorkspaceStore()): List<AgentTool> = listOf(
        ListCalendarEventsTool(store),
        CreateCalendarEventTool(store),
        SearchNotesTool(store),
        SaveNoteTool(store),
        ScheduleReminderTool(store),
        DemoGitHubIssuesTool(),
    )
}
