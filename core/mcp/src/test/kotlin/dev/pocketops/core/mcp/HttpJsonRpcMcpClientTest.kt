package dev.pocketops.core.mcp

import dev.pocketops.core.model.McpServerConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpJsonRpcMcpClientTest {

    @Test
    fun `initialize, listTools, and callTool parse JSON-RPC 2_0 responses`() = runTest {
        val mockEngine = MockEngine { request ->
            val bodyText = request.body.toByteArray().decodeToString()
            val responseJson = when {
                bodyText.contains("\"initialize\"") -> """
                    {"jsonrpc":"2.0","id":"mcp_1","result":{"protocolVersion":"2025-03-26","serverInfo":{"name":"GitHub-MCP","version":"1.2.0"}}}
                """.trimIndent()
                bodyText.contains("\"tools/list\"") -> """
                    {"jsonrpc":"2.0","id":"mcp_2","result":{"tools":[{"name":"list_issues","description":"List open GitHub issues","inputSchema":{"type":"object"}}]}}
                """.trimIndent()
                else -> """
                    {"jsonrpc":"2.0","id":"mcp_3","result":{"content":[{"type":"text","text":"#42 Fix token refresh"}],"isError":false}}
                """.trimIndent()
            }
            respond(
                content = responseJson,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }

        val httpClient = HttpClient(mockEngine) {
            install(ContentNegotiation) {
                json(HttpJsonRpcMcpClient.defaultJson)
            }
        }
        val client = HttpJsonRpcMcpClient(httpClient)
        val server = McpServerConfig(
            id = "gh",
            name = "GitHub",
            endpointUrl = "https://mcp.example.dev/rpc",
            bearerToken = "test-token",
        )

        val init = client.initialize(server)
        assertEquals("GitHub-MCP", init.serverInfo.name)

        val tools = client.listTools(server)
        assertEquals(1, tools.size)
        assertEquals("list_issues", tools.first().name)

        val result = client.callTool(
            server = server,
            toolName = "list_issues",
            arguments = buildJsonObject { put("state", "open") },
        )
        assertFalse(result.isError)
        assertTrue(result.content.first().text.orEmpty().contains("#42"))
    }
}
