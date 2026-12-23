package dev.pocketops.core.mcp

import dev.pocketops.core.model.McpServerConfig
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicInteger

interface McpClient {
    suspend fun initialize(server: McpServerConfig): McpInitializeResult
    suspend fun listTools(server: McpServerConfig): List<McpToolDescriptor>
    suspend fun callTool(
        server: McpServerConfig,
        toolName: String,
        arguments: JsonObject,
    ): McpCallToolResult
}

/**
 * Streamable HTTP JSON-RPC 2.0 MCP Client supporting `initialize`, `tools/list`, and `tools/call`.
 */
class HttpJsonRpcMcpClient(
    private val httpClient: HttpClient = HttpClient(CIO) {
        install(ContentNegotiation) {
            json(defaultJson)
        }
    },
    private val json: Json = defaultJson,
) : McpClient {

    private val requestCounter = AtomicInteger(1)

    override suspend fun initialize(server: McpServerConfig): McpInitializeResult {
        val params = buildJsonObject {
            put("protocolVersion", "2025-03-26")
            put("capabilities", buildJsonObject { })
            put(
                "clientInfo",
                buildJsonObject {
                    put("name", "PocketOps-Android")
                    put("version", "0.1.0")
                }
            )
        }
        val resultObj = sendRpc(server, method = "initialize", params = params)
        return json.decodeFromJsonElement(resultObj)
    }

    override suspend fun listTools(server: McpServerConfig): List<McpToolDescriptor> {
        val resultObj = sendRpc(server, method = "tools/list")
        val parsed: McpListToolsResult = json.decodeFromJsonElement(resultObj)
        return parsed.tools
    }

    override suspend fun callTool(
        server: McpServerConfig,
        toolName: String,
        arguments: JsonObject,
    ): McpCallToolResult {
        val params = buildJsonObject {
            put("name", toolName)
            put("arguments", arguments)
        }
        val resultObj = sendRpc(server, method = "tools/call", params = params)
        return json.decodeFromJsonElement(resultObj)
    }

    private suspend fun sendRpc(
        server: McpServerConfig,
        method: String,
        params: JsonObject = buildJsonObject { },
    ): JsonObject {
        val rpcRequest = JsonRpcRequest(
            id = "mcp_${requestCounter.getAndIncrement()}",
            method = method,
            params = params,
        )

        val response: JsonRpcResponse = httpClient.post(server.endpointUrl) {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Accept, "application/json")
            server.bearerToken?.takeIf { it.isNotBlank() }?.let { token ->
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            setBody(rpcRequest)
        }.body()

        response.error?.let { err ->
            error("MCP error (${err.code}) from ${server.name}: ${err.message}")
        }
        return response.result ?: error("MCP server ${server.name} returned empty result for $method")
    }

    companion object {
        val defaultJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
