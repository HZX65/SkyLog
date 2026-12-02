package com.sky.log.mcp

import android.content.Context
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Method
import fi.iki.elonen.NanoHTTPD.Response
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * HTTP transport for SkyLogMCP.
 *
 * - Local mode binds 127.0.0.1.
 * - Remote mode binds 0.0.0.0 and is protected by a bearer token.
 * - POST /mcp is stateless Streamable HTTP with JSON responses (no SSE).
 */
class McpHttpServer private constructor(
    hostname: String,
    port: Int,
    private val tokenProvider: () -> String,
    private val protocol: McpProtocol,
) : NanoHTTPD(hostname, port) {

    constructor(context: Context, hostname: String, port: Int) : this(
        hostname,
        port,
        { McpSettingsRepository.get(context.applicationContext).settings.value.token },
        McpProtocol(context.applicationContext),
    )

    internal constructor(hostname: String, port: Int, token: String, tools: McpToolHandler) : this(
        hostname,
        port,
        { token },
        McpProtocol(tools),
    )

    override fun serve(session: IHTTPSession): Response {
        if (session.method == Method.OPTIONS) {
            return withCors(newFixedLengthResponse(Response.Status.NO_CONTENT, "text/plain", ""))
        }

        val path = session.uri.trimEnd('/').ifEmpty { "/" }
        val origin = session.headers["origin"]
        if (origin != null && !originAllowed(origin, session.headers["host"])) {
            return withCors(close(json(Response.Status.FORBIDDEN, """{"error":"Origin not allowed"}""")))
        }

        if (path.startsWith("/files/")) {
            return serveFile(session, path)
        }
        if (path != "/mcp") {
            return withCors(close(json(Response.Status.NOT_FOUND, """{"error":"Use POST /mcp"}""")))
        }

        if (!authorized(session)) {
            val response = close(json(Response.Status.UNAUTHORIZED, """{"error":"Bearer token required"}"""))
            response.addHeader("WWW-Authenticate", "Bearer realm=\"SkyLogMCP\"")
            return withCors(response)
        }

        if (session.method != Method.POST) {
            val response = close(json(
                Response.Status.METHOD_NOT_ALLOWED,
                """{"error":"SkyLogMCP is stateless; use POST /mcp"}""",
            ))
            response.addHeader("Allow", "POST, OPTIONS")
            return withCors(response)
        }

        val length = session.headers["content-length"]?.toLongOrNull() ?: 0L
        if (length > MAX_BODY_BYTES) {
            return withCors(close(json(Response.Status.PAYLOAD_TOO_LARGE, """{"error":"Request body too large"}""")))
        }

        val body = try {
            val files = HashMap<String, String>()
            session.parseBody(files)
            files["postData"].orEmpty()
        } catch (_: Throwable) {
            return withCors(close(json(Response.Status.BAD_REQUEST, """{"error":"Unable to parse body"}""")))
        }

        val result = try {
            protocol.handle(body)
        } catch (_: Throwable) {
            McpHttpResponse(
                status = 500,
                body = """{"jsonrpc":"2.0","id":null,"error":{"code":-32603,"message":"Internal error"}}""",
            )
        }
        return withCors(
            newFixedLengthResponse(
                Response.Status.lookup(result.status) ?: Response.Status.OK,
                result.contentType,
                result.body,
            )
        )
    }


    private fun serveFile(session: IHTTPSession, path: String): Response {
        if (session.method != Method.GET) {
            return withCors(close(json(Response.Status.METHOD_NOT_ALLOWED, """{"error":"Use GET for file downloads"}""")))
        }
        val id = path.removePrefix("/files/").trim()
        if (id.isEmpty() || id.contains('/')) {
            return withCors(close(json(Response.Status.NOT_FOUND, """{"error":"File not found"}""")))
        }
        val token = session.parameters["token"]?.firstOrNull().orEmpty()
        val entry = McpFileStore.get(id, token)
            ?: return withCors(close(json(Response.Status.NOT_FOUND, """{"error":"File not found or expired"}""")))
        if (!entry.file.exists() || entry.file.length() <= 0L || entry.file.length() > McpFileStore.MAX_FILE_BYTES) {
            return withCors(close(json(Response.Status.GONE, """{"error":"File expired"}""")))
        }
        val response = newFixedLengthResponse(
            Response.Status.OK,
            entry.mimeType,
            FileInputStream(entry.file),
            entry.file.length(),
        )
        response.addHeader("Content-Disposition", "attachment; filename=\"${entry.name}\"")
        return withCors(response)
    }

    private fun authorized(session: IHTTPSession): Boolean {
        val expected = tokenProvider()
        if (expected.isBlank()) return false
        val header = session.headers["authorization"] ?: return false
        val prefix = "Bearer "
        if (!header.startsWith(prefix, ignoreCase = true)) return false
        val provided = header.substring(prefix.length).trim()
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            provided.toByteArray(Charsets.UTF_8),
        )
    }

    private fun originAllowed(origin: String, hostHeader: String?): Boolean {
        val clean = origin.trimEnd('/')
        if (clean.startsWith("http://localhost", ignoreCase = true) ||
            clean.startsWith("http://127.0.0.1", ignoreCase = true)
        ) {
            return true
        }
        if (hostHeader.isNullOrBlank()) return false
        return clean.equals("http://$hostHeader", ignoreCase = true)
    }

    private fun close(response: Response): Response {
        response.closeConnection(true)
        return response
    }

    private fun withCors(response: Response): Response {
        response.addHeader("Access-Control-Allow-Origin", "*")
        response.addHeader(
            "Access-Control-Allow-Headers",
            "Authorization, Content-Type, Accept, MCP-Protocol-Version, Mcp-Session-Id",
        )
        response.addHeader("Access-Control-Allow-Methods", "POST, OPTIONS")
        response.addHeader("Access-Control-Expose-Headers", "Mcp-Session-Id")
        response.addHeader("Access-Control-Max-Age", "86400")
        response.addHeader("Mcp-Session-Id", protocol.sessionId)
        response.addHeader("Cache-Control", "no-store")
        return response
    }

    private fun json(status: Response.Status, body: String): Response =
        newFixedLengthResponse(status, "application/json; charset=utf-8", body)

    private companion object {
        const val MAX_BODY_BYTES = 1_048_576L
    }
}
