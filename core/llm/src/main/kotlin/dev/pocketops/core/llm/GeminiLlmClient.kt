package dev.pocketops.core.llm

import dev.pocketops.core.model.ConversationMessage
import dev.pocketops.core.model.ConversationRole
import dev.pocketops.core.model.ToolCall
import dev.pocketops.core.model.ToolDefinition
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Lightweight Gemini REST client supporting function/tool calling without heavy SDK lock-in.
 */
class GeminiLlmClient(
    private val apiKeyProvider: () -> String,
    private val model: String = "gemini-2.5-flash",
    private val httpClient: HttpClient = HttpClient(CIO) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
    },
) : LlmClient {

    override val providerName: String = "Gemini ($model)"

    override suspend fun complete(
        systemPrompt: String,
        history: List<ConversationMessage>,
        tools: List<ToolDefinition>,
    ): LlmResponse {
        val apiKey = apiKeyProvider().trim()
        require(apiKey.isNotEmpty()) { "Gemini API key is empty. Configure it in Tool Hub or switch to Demo Mode." }

        val requestPayload = buildJsonObject {
            put(
                "systemInstruction",
                buildJsonObject {
                    put(
                        "parts",
                        buildJsonArray {
                            add(buildJsonObject { put("text", systemPrompt) })
                        }
                    )
                }
            )
            put(
                "contents",
                buildJsonArray {
                    for (message in history) {
                        add(message.toGeminiContent())
                    }
                }
            )
            if (tools.isNotEmpty()) {
                put(
                    "tools",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put(
                                    "functionDeclarations",
                                    buildJsonArray {
                                        for (tool in tools) {
                                            add(
                                                buildJsonObject {
                                                    put("name", tool.name)
                                                    put("description", tool.description)
                                                    put("parameters", tool.inputSchema)
                                                }
                                            )
                                        }
                                    }
                                )
                            }
                        )
                    }
                )
            }
        }

        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        val rawResponse: JsonObject = httpClient.post(url) {
            contentType(ContentType.Application.Json)
            setBody(requestPayload)
        }.body()

        val firstCandidate = rawResponse["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: error("Gemini returned no candidates: $rawResponse")
        val parts = firstCandidate["content"]?.jsonObject?.get("parts")?.jsonArray.orEmpty()

        val textBuilder = StringBuilder()
        val toolCalls = mutableListOf<ToolCall>()

        for (partElement in parts) {
            val part = partElement.jsonObject
            part["text"]?.jsonPrimitive?.content?.let { text ->
                if (textBuilder.isNotEmpty()) textBuilder.append("\n")
                textBuilder.append(text)
            }
            part["functionCall"]?.jsonObject?.let { fn ->
                val name = fn["name"]?.jsonPrimitive?.content ?: return@let
                val args = fn["args"]?.jsonObject ?: buildJsonObject { }
                toolCalls += ToolCall(
                    id = "call_${UUID.randomUUID().toString().take(8)}",
                    toolName = name,
                    arguments = args,
                )
            }
        }

        val finishReason = firstCandidate["finishReason"]?.jsonPrimitive?.content ?: "STOP"
        return LlmResponse(
            assistantMessage = textBuilder.toString().takeIf { it.isNotBlank() },
            toolCalls = toolCalls,
            finishReason = finishReason,
        )
    }

    private fun ConversationMessage.toGeminiContent(): JsonObject = when (role) {
        ConversationRole.USER -> buildJsonObject {
            put("role", "user")
            put("parts", buildJsonArray { add(buildJsonObject { put("text", content) }) })
        }

        ConversationRole.ASSISTANT -> buildJsonObject {
            put("role", "model")
            put(
                "parts",
                buildJsonArray {
                    if (content.isNotBlank()) {
                        add(buildJsonObject { put("text", content) })
                    }
                    for (call in toolCalls) {
                        add(
                            buildJsonObject {
                                put(
                                    "functionCall",
                                    buildJsonObject {
                                        put("name", call.toolName)
                                        put("args", call.arguments)
                                    }
                                )
                            }
                        )
                    }
                }
            )
        }

        ConversationRole.TOOL -> {
            val result = toolResult
            buildJsonObject {
                put("role", "user")
                put(
                    "parts",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put(
                                    "functionResponse",
                                    buildJsonObject {
                                        put("name", result?.toolName ?: "unknown_tool")
                                        put(
                                            "response",
                                            buildJsonObject {
                                                put("isSuccess", result?.isSuccess ?: false)
                                                put("output", result?.output ?: content)
                                            }
                                        )
                                    }
                                )
                            }
                        )
                    }
                )
            }
        }
    }
}
