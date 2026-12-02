package com.sky.log.mcp

import android.content.Context
import com.sky.log.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.UUID

data class McpHttpResponse(
    val status: Int,
    val body: String,
    val contentType: String = "application/json; charset=utf-8",
)

/**
 * A stateless Streamable HTTP MCP server (JSON responses, no SSE).
 * Supports initialize, ping, tools/list and tools/call.
 */
class McpProtocol(private val tools: McpToolHandler) {

    constructor(context: Context) : this(McpTools(context))

    val sessionId: String = UUID.randomUUID().toString()

    fun handle(rawBody: String): McpHttpResponse {
        val parsed = try {
            JSONTokener(rawBody).nextValue()
        } catch (_: Throwable) {
            return json(errorResponse(null, -32700, "Parse error"))
        }
        return when (parsed) {
            is JSONArray -> handleBatch(parsed)
            is JSONObject -> {
                val response = handleMessage(parsed)
                if (response == null) {
                    McpHttpResponse(202, "")
                } else {
                    json(response)
                }
            }

            else -> json(errorResponse(null, -32600, "Invalid Request"))
        }
    }

    private fun handleBatch(batch: JSONArray): McpHttpResponse {
        val responses = JSONArray()
        for (i in 0 until batch.length()) {
            val item = batch.optJSONObject(i)
            if (item == null) {
                responses.put(errorResponse(null, -32600, "Invalid Request"))
            } else {
                handleMessage(item)?.let(responses::put)
            }
        }
        if (responses.length() == 0) return McpHttpResponse(202, "")
        return json(responses)
    }

    private fun handleMessage(request: JSONObject): JSONObject? {
        val hasId = request.has("id")
        val id = if (hasId) request.opt("id") else null
        val method = request.optString("method", "")
        if (method.isBlank()) {
            return if (hasId) errorResponse(id, -32600, "Invalid Request") else null
        }
        // Notifications (including notifications/initialized) never receive a body.
        if (!hasId) return null

        return when (method) {
            "initialize" -> {
                val params = request.optJSONObject("params") ?: JSONObject()
                val requested = params.optString("protocolVersion", DEFAULT_PROTOCOL)
                    .ifBlank { DEFAULT_PROTOCOL }
                val negotiated = if (requested in SUPPORTED_PROTOCOLS) requested else DEFAULT_PROTOCOL
                success(
                    id,
                    JSONObject()
                        .put("protocolVersion", negotiated)
                        .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                        .put("serverInfo", JSONObject()
                            .put("name", "SkyLogMCP")
                            .put("title", "SkyLogMCP")
                            .put("version", BuildConfig.VERSION_NAME))
                        .put("instructions", INSTRUCTIONS),
                )
            }

            "ping" -> success(id, JSONObject())

            "tools/list" -> success(id, JSONObject().put("tools", toolDefinitions()))

            "tools/call" -> {
                val params = request.optJSONObject("params")
                    ?: return errorResponse(id, -32602, "Missing params")
                val name = params.optString("name", "")
                if (name.isBlank()) return errorResponse(id, -32602, "Missing tool name")
                val args = params.optJSONObject("arguments") ?: JSONObject()
                val result = try {
                    tools.execute(name, args)
                } catch (t: Throwable) {
                    McpToolResult(
                        "Tool failed: ${t.message ?: t.javaClass.simpleName}",
                        isError = true,
                    )
                }
                val content = JSONArray().put(JSONObject()
                    .put("type", "text")
                    .put("text", result.text))
                if (result.resourceUri != null) {
                    content.put(JSONObject()
                        .put("type", "resource_link")
                        .put("uri", result.resourceUri)
                        .put("name", result.resourceName ?: "SkyLog export")
                        .put("mimeType", result.resourceMimeType ?: "text/plain")
                        .put("size", result.resourceSize ?: JSONObject.NULL))
                }
                success(
                    id,
                    JSONObject()
                        .put("content", content)
                        .put("isError", result.isError),
                )
            }

            else -> errorResponse(id, -32601, "Method not found: $method")
        }
    }

    private fun toolDefinitions(): JSONArray {
        val all = JSONArray()
        all.put(tool(
            "skylog_status",
            "SkyLog status",
            "Get the active capture, target app, backend, PID/UID, log buffer statistics, privileged access state and MCP server state.",
            JSONObject(),
        ))
        all.put(tool(
            "skylog_device_info",
            "Device information",
            "Get Android version, API level, manufacturer, model, ABI, security patch and SkyLog version.",
            JSONObject(),
        ))
        all.put(tool(
            "skylog_list_apps",
            "List installed applications",
            "List installed apps with package name, label, UID, system flag, active capture and pinned state.",
            JSONObject()
                .put("query", prop("string", "Filter by app name or package."))
                .put("section", prop("string", "Filter by section: all, user or system.", listOf("all", "user", "system")))
                .put("limit", prop("integer", "Maximum applications to return (1-500).", default = 100))
                .put("offset", prop("integer", "Pagination offset.", default = 0))
                .put("pinned_only", prop("boolean", "Only return apps pinned in Active.", default = false)),
            required = listOf(),
        ))
        all.put(tool(
            "skylog_get_logs",
            "Read Logcat",
            "Read the current SkyLog buffer. Poll with next_since_id to fetch only new lines. Logs may contain sensitive data.",
            JSONObject()
                .put("limit", prop("integer", "Maximum lines to return (1-2000).", default = 200))
                .put("since_id", prop("integer", "Return only lines with id greater than this value.", default = 0))
                .put("query", prop("string", "Filter by text in tag, message, PID, UID or raw line."))
                .put("levels", JSONObject()
                    .put("type", "array")
                    .put("description", "Log levels to include. Defaults to all.")
                    .put("items", JSONObject()
                        .put("type", "string")
                        .put("enum", JSONArray(listOf("verbose", "debug", "info", "warn", "error", "fatal", "unknown")))))
                .put("format", prop("string", "text for raw lines, json for structured lines.", listOf("text", "json"), "text")),
            required = listOf(),
        ))
        all.put(tool(
            "skylog_get_http_logs",
            "Read HTTP/S requests",
            "Read captured HTTP requests and HTTPS connections for the selected app. HTTPS exposes host/SNI, bytes and duration; TLS is not decrypted.",
            JSONObject()
                .put("limit", prop("integer", "Maximum entries (1-2000).", default = 200))
                .put("since_id", prop("integer", "Only entries with id greater than this.", default = 0))
                .put("query", prop("string", "Filter by host, path, method, status or note."))
                .put("format", prop("string", "text or json.", listOf("text", "json"), "text"))
                .put("details", prop("boolean", "Include captured headers/body/TLS details. Can be large.", default = false)),
            required = listOf(),
        ))
        all.put(tool(
            "skylog_clear_http_logs",
            "Clear HTTP/S buffer",
            "Remove all captured HTTP/S entries. Log capture and HTTP/S interception keep running.",
            JSONObject(),
        ))
        all.put(tool(
            "skylog_set_http_capture",
            "Enable or disable HTTP/S capture",
            "Enable or disable HTTP/S interception for an installed app. Enabling requires Root and applies immediately if that app is being captured.",
            JSONObject()
                .put("package", prop("string", "Installed app package."))
                .put("enabled", prop("boolean", "true to enable, false to disable.", default = true)),
            required = listOf("package", "enabled"),
        ))
        all.put(tool(
            "skylog_get_log_stats",
            "Log buffer statistics",
            "Get line counts per level, buffer usage, dropped lines, target and first/last line IDs and timestamps.",
            JSONObject(),
        ))
        all.put(tool(
            "skylog_get_crashes",
            "Read crashes and lifecycle",
            "Read recent FATAL/ERROR lines plus AndroidRuntime, crash_dump, ANR, process death and low-memory kill context.",
            JSONObject()
                .put("limit", prop("integer", "Maximum lines (1-2000).", default = 200))
                .put("since_id", prop("integer", "Only lines with id greater than this.", default = 0))
                .put("query", prop("string", "Filter by text in tag, message, PID, UID or raw line.")),
            required = listOf(),
        ))
        all.put(tool(
            "skylog_wait_for_logs",
            "Wait for new logs",
            "Long-poll for new matching lines (max 15 seconds). Useful after starting a capture.",
            JSONObject()
                .put("since_id", prop("integer", "Only lines with id greater than this.", default = 0))
                .put("timeout_ms", prop("integer", "Maximum wait in milliseconds (500-15000).", default = 5000))
                .put("limit", prop("integer", "Maximum lines (1-2000).", default = 200))
                .put("query", prop("string", "Filter by text in tag, message, PID, UID or raw line."))
                .put("levels", JSONObject()
                    .put("type", "array")
                    .put("description", "Log levels to include. Defaults to all.")
                    .put("items", JSONObject()
                        .put("type", "string")
                        .put("enum", JSONArray(listOf("verbose", "debug", "info", "warn", "error", "fatal", "unknown"))))),
            required = listOf(),
        ))
        all.put(tool(
            "skylog_get_current_activity",
            "Get foreground activity",
            "Read the currently resumed activity package using Root/Shizuku. Returns package and raw dumpsys line.",
            JSONObject(),
        ))
        all.put(tool(
            "skylog_get_app_info",
            "Get app info",
            "Get label, version, UID, system flag, launchable state, pinned state, Service TAG and current PID for an installed app.",
            JSONObject().put("package", prop("string", "Installed app package.")),
            required = listOf("package"),
        ))
        all.put(tool(
            "skylog_get_pid",
            "Get app PID",
            "Resolve the current main process PID and UID for an installed app.",
            JSONObject().put("package", prop("string", "Installed app package.")),
            required = listOf("package"),
        ))
        all.put(tool(
            "skylog_pin_app",
            "Pin or unpin app",
            "Add or remove an app from the Active quick-access list.",
            JSONObject()
                .put("package", prop("string", "Installed app package."))
                .put("pinned", prop("boolean", "true to pin, false to unpin.", default = true)),
            required = listOf("package"),
        ))
        all.put(tool(
            "skylog_set_service_tag",
            "Set Service TAG",
            "Set or clear the per-app Service TAG without starting capture. Empty tag restores PID mode.",
            JSONObject()
                .put("package", prop("string", "Installed app package."))
                .put("tag", prop("string", "Log tag, or empty to clear.", default = "")),
            required = listOf("package"),
        ))
        all.put(tool(
            "skylog_start_capture",
            "Enable log service",
            "Start capturing Logcat for an installed app, optionally narrowed to a TAG. Omit package to capture all logs.",
            JSONObject()
                .put("package", prop("string", "Installed app package. Omit or leave empty for all logs."))
                .put("tag", prop("string", "Optional Android log tag. Empty means all lines from the app.")),
            required = listOf(),
        ))
        all.put(tool(
            "skylog_stop_capture",
            "Stop log service",
            "Stop the active Logcat capture.",
            JSONObject(),
        ))
        all.put(tool(
            "skylog_clear_logs",
            "Clear log buffer",
            "Remove all lines from the in-memory SkyLog buffer. Capture keeps running.",
            JSONObject(),
        ))
        all.put(tool(
            "skylog_export_logs",
            "Export Logcat to a file",
            "Create a downloadable text log file up to 5 MB. Returns a one-time URL valid for 10 minutes, plus MCP resource_link content. Use since_id/query/levels to reduce size.",
            JSONObject()
                .put("limit", prop("integer", "Maximum lines in the export (1-50000).", default = 20000))
                .put("since_id", prop("integer", "Export only lines with id greater than this.", default = 0))
                .put("query", prop("string", "Filter by text in tag, message, PID, UID or raw line."))
                .put("levels", JSONObject()
                    .put("type", "array")
                    .put("description", "Log levels to include. Defaults to all.")
                    .put("items", JSONObject()
                        .put("type", "string")
                        .put("enum", JSONArray(listOf("verbose", "debug", "info", "warn", "error", "fatal", "unknown"))))),
            required = listOf(),
        ))
        all.put(tool(
            "skylog_export_http",
            "Export HTTP/S to SkyHTTP.txt",
            "Create a downloadable SkyHTTP.txt file up to 5 MB with captured HTTP requests and HTTPS/QUIC metadata. Returns a one-time URL valid for 10 minutes.",
            JSONObject()
                .put("limit", prop("integer", "Maximum entries (1-5000).", default = 2000))
                .put("since_id", prop("integer", "Export only entries with id greater than this.", default = 0))
                .put("query", prop("string", "Filter by host, path, method, status or note.")),
            required = listOf(),
        ))
        all.put(tool(
            "skylog_force_stop_app",
            "Force stop app",
            "Force-stop an installed app. Requires 'Allow app actions' enabled in SkyLog settings and confirm=true.",
            JSONObject()
                .put("package", prop("string", "Installed app package."))
                .put("confirm", prop("boolean", "Must be true to execute the destructive action.", default = false)),
            required = listOf("package", "confirm"),
        ))
        all.put(tool(
            "skylog_restart_app",
            "Restart app",
            "Force-stop and relaunch an installed app. Requires 'Allow app actions' enabled and confirm=true.",
            JSONObject()
                .put("package", prop("string", "Installed app package."))
                .put("confirm", prop("boolean", "Must be true to execute the destructive action.", default = false)),
            required = listOf("package", "confirm"),
        ))
        all.put(tool(
            "skylog_open_app",
            "Open app",
            "Launch an installed app's main activity.",
            JSONObject().put("package", prop("string", "Installed app package.")),
            required = listOf("package"),
        ))
        return all
    }

    private fun tool(
        name: String,
        title: String,
        description: String,
        properties: JSONObject,
        required: List<String> = emptyList(),
    ): JSONObject = JSONObject()
        .put("name", name)
        .put("title", title)
        .put("description", description)
        .put("inputSchema", JSONObject()
            .put("type", "object")
            .put("properties", properties)
            .put("required", JSONArray(required))
            .put("additionalProperties", false))

    private fun prop(
        type: String,
        description: String,
        enumValues: List<String>? = null,
        default: Any? = null,
    ): JSONObject {
        val json = JSONObject().put("type", type).put("description", description)
        if (enumValues != null) json.put("enum", JSONArray(enumValues))
        if (default != null) json.put("default", default)
        return json
    }

    private fun json(value: Any): McpHttpResponse =
        McpHttpResponse(200, value.toString())

    private fun success(id: Any?, result: JSONObject): JSONObject = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id ?: JSONObject.NULL)
        .put("result", result)

    private fun errorResponse(id: Any?, code: Int, message: String): JSONObject = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id ?: JSONObject.NULL)
        .put("error", JSONObject().put("code", code).put("message", message))

    companion object {
        const val DEFAULT_PROTOCOL = "2025-06-18"
        private val SUPPORTED_PROTOCOLS = setOf("2025-03-26", "2025-06-18")

        private const val INSTRUCTIONS =
            "SkyLogMCP controls SkyLog on this Android device. " +
                    "Use skylog_start_capture to enable the Logcat service for an app, " +
                    "then poll skylog_get_logs with next_since_id. " +
                    "Logs can contain sensitive data. Destructive app actions require allow_actions and confirm=true."
    }
}
