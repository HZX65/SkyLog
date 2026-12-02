package com.sky.log.mcp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpProtocolTest {

    private val fakeTools = object : McpToolHandler {
        override fun execute(name: String, args: JSONObject): McpToolResult =
            McpToolResult("tool=$name arg=${args.optString("x")}")
    }

    private val protocol = McpProtocol(fakeTools)

    @Test
    fun initializesWithSkyLogMcpIdentity() {
        val response = protocol.handle(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}"""
        )
        assertEquals(200, response.status)
        val result = JSONObject(response.body).getJSONObject("result")
        assertEquals("SkyLogMCP", result.getJSONObject("serverInfo").getString("name"))
        assertEquals("2025-06-18", result.getString("protocolVersion"))
        assertTrue(result.getJSONObject("capabilities").has("tools"))
    }

    @Test
    fun listsSkyLogTools() {
        val response = protocol.handle("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")
        val tools = JSONObject(response.body).getJSONObject("result").getJSONArray("tools")
        val names = buildSet {
            for (i in 0 until tools.length()) add(tools.getJSONObject(i).getString("name"))
        }
        assertTrue("skylog_get_logs" in names)
        assertTrue("skylog_start_capture" in names)
        assertTrue("skylog_list_apps" in names)
        assertTrue("skylog_status" in names)
        assertTrue("skylog_export_logs" in names)
    }

    @Test
    fun callsToolsAndReturnsTextContent() {
        val response = protocol.handle(
            """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"skylog_status","arguments":{"x":"y"}}}"""
        )
        val content = JSONObject(response.body).getJSONObject("result").getJSONArray("content")
        assertEquals("tool=skylog_status arg=y", content.getJSONObject(0).getString("text"))
    }

    @Test
    fun notificationsReturn202WithoutBody() {
        val response = protocol.handle("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        assertEquals(202, response.status)
        assertEquals("", response.body)
    }

    @Test
    fun batchRequestsReturnOnlyResponses() {
        val response = protocol.handle(
            """[{"jsonrpc":"2.0","method":"notifications/initialized"},{"jsonrpc":"2.0","id":9,"method":"ping"}]"""
        )
        val array = JSONArray(response.body)
        assertEquals(1, array.length())
        assertEquals(9, array.getJSONObject(0).getInt("id"))
        assertNotNull(array.getJSONObject(0).optJSONObject("result"))
    }

    @Test
    fun toolResultCanIncludeAResourceLink() {
        val protocol = McpProtocol(object : McpToolHandler {
            override fun execute(name: String, args: JSONObject): McpToolResult =
                McpToolResult(
                    text = "file ready",
                    resourceUri = "http://127.0.0.1:8765/files/abc?token=def",
                    resourceName = "logs.txt",
                    resourceMimeType = "text/plain",
                    resourceSize = 123,
                )
        })
        val response = protocol.handle(
            """{"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"skylog_export_logs","arguments":{}}}"""
        )
        val content = JSONObject(response.body).getJSONObject("result").getJSONArray("content")
        assertEquals("text", content.getJSONObject(0).getString("type"))
        assertEquals("resource_link", content.getJSONObject(1).getString("type"))
        assertEquals("logs.txt", content.getJSONObject(1).getString("name"))
    }

    @Test
    fun unknownMethodUsesJsonRpcError() {
        val response = protocol.handle("""{"jsonrpc":"2.0","id":7,"method":"nope"}""")
        val error = JSONObject(response.body).getJSONObject("error")
        assertEquals(-32601, error.getInt("code"))
    }
}
