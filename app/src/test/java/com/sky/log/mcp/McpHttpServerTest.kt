package com.sky.log.mcp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files

class McpHttpServerTest {

    private val fakeTools = object : McpToolHandler {
        override fun execute(name: String, args: JSONObject): McpToolResult =
            McpToolResult("ok:$name")
    }

    @Test
    fun servesAOneTimeFileDownload() {
        val server = McpHttpServer("127.0.0.1", 0, "test-token-1234567890", fakeTools)
        server.start(5_000, true)
        val file = Files.createTempFile("skylog-mcp-download", ".txt").toFile()
        file.writeText("hello from skylog")
        try {
            val registered = McpFileStore.register(file, "logs.txt", "text/plain")
                ?: error("unable to register file")
            val (id, token) = registered
            val url = "http://127.0.0.1:${server.listeningPort}/files/$id?token=$token"
            val response = get(url)
            assertEquals(200, response.first)
            assertEquals("hello from skylog", response.second)
        } finally {
            server.stop()
            file.delete()
        }
    }

    @Test
    fun enforcesBearerTokenAndServesMcpJson() {
        val server = McpHttpServer(
            hostname = "127.0.0.1",
            port = 0,
            token = "test-token-1234567890",
            tools = fakeTools,
        )
        server.start(5_000, true)
        try {
            val url = "http://127.0.0.1:${server.listeningPort}/mcp"
            val initialize = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}"""

            val unauthorized = post(url, null, initialize)
            assertEquals(401, unauthorized.first)

            val authorized = post(url, "Bearer test-token-1234567890", initialize)
            assertEquals("body=${authorized.second}", 200, authorized.first)
            assertTrue(authorized.second.contains("SkyLogMCP"))

            val notification = post(
                url,
                "Bearer test-token-1234567890",
                """{"jsonrpc":"2.0","method":"notifications/initialized"}""",
            )
            assertEquals(202, notification.first)
            assertEquals("", notification.second)
        } finally {
            server.stop()
        }
    }

    private fun post(
        url: String,
        authorization: String?,
        body: String,
    ): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "application/json, text/event-stream")
            if (authorization != null) {
                connection.setRequestProperty("Authorization", authorization)
            }
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            code to text
        } finally {
            connection.disconnect()
        }
    }

    private fun get(url: String): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            code to text
        } finally {
            connection.disconnect()
        }
    }

}
