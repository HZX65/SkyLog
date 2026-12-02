package com.sky.log.mcp

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.sky.log.BuildConfig
import com.sky.log.data.AccessPreference
import com.sky.log.data.BackendType
import com.sky.log.data.CaptureRepository
import com.sky.log.data.HttpRepository
import com.sky.log.data.LogLevel
import com.sky.log.data.LogRepository
import com.sky.log.data.LogTarget
import com.sky.log.data.SettingsRepository
import com.sky.log.http.TrafficController
import com.sky.log.data.TargetStore
import com.sky.log.privileged.AccessManager
import com.sky.log.privileged.ShellCommand
import com.sky.log.service.LogCaptureService
import com.sky.log.util.AppActions
import com.sky.log.util.LogParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class McpToolResult(
    val text: String,
    val isError: Boolean = false,
    val resourceUri: String? = null,
    val resourceName: String? = null,
    val resourceMimeType: String? = null,
    val resourceSize: Long? = null,
)

interface McpToolHandler {
    fun execute(name: String, args: JSONObject): McpToolResult
}

/**
 * All MCP tools operate on the same in-process state used by the UI.
 * Long privileged operations are bounded so an MCP client cannot hang a worker forever.
 */
class McpTools(context: Context) : McpToolHandler {

    private val appContext = context.applicationContext

    override fun execute(name: String, args: JSONObject): McpToolResult = when (name) {
        "skylog_status" -> status()
        "skylog_device_info" -> deviceInfo()
        "skylog_list_apps" -> listApps(args)
        "skylog_get_logs" -> getLogs(args)
        "skylog_get_http_logs" -> getHttpLogs(args)
        "skylog_clear_http_logs" -> clearHttpLogs()
        "skylog_set_http_capture" -> setHttpCapture(args)
        "skylog_get_log_stats" -> getLogStats()
        "skylog_get_crashes" -> getCrashes(args)
        "skylog_wait_for_logs" -> waitForLogs(args)
        "skylog_get_current_activity" -> getCurrentActivity()
        "skylog_get_app_info" -> getAppInfo(args)
        "skylog_get_pid" -> getPid(args)
        "skylog_pin_app" -> pinApp(args)
        "skylog_set_service_tag" -> setServiceTag(args)
        "skylog_start_capture" -> startCapture(args)
        "skylog_stop_capture" -> stopCapture()
        "skylog_clear_logs" -> clearLogs()
        "skylog_export_logs" -> exportLogs(args)
        "skylog_export_http" -> exportHttp(args)
        "skylog_force_stop_app" -> forceStop(args)
        "skylog_restart_app" -> restartApp(args)
        "skylog_open_app" -> openApp(args)
        else -> McpToolResult("Unknown tool: $name", isError = true)
    }

    private fun status(): McpToolResult {
        val capture = CaptureRepository.state.value
        val stats = LogRepository.stats.value
        val access = AccessManager.get(appContext).state.value
        val mcp = McpSettingsRepository.get(appContext).settings.value
        val runtime = McpRuntime.state.value
        val endpoint = McpNetwork.endpoint(runtime.mode, runtime.port, mcp.interfacePreference)
        val target = capture.target ?: TargetStore.get(appContext).target.value

        val json = JSONObject()
            .put("server", "SkyLogMCP")
            .put("version", BuildConfig.VERSION_NAME)
            .put("capture", JSONObject()
                .put("phase", capture.phase.name.lowercase(Locale.ROOT))
                .put("package", target.packageName ?: JSONObject.NULL)
                .put("label", target.label ?: JSONObject.NULL)
                .put("tag", target.tag)
                .put("mode", target.modeLabel())
                .put("backend", capture.backend?.label ?: JSONObject.NULL)
                .put("pid", capture.pid ?: JSONObject.NULL)
                .put("uid", capture.uid ?: JSONObject.NULL)
                .put("started_at", capture.startedAt)
                .put("message", capture.message ?: JSONObject.NULL))
            .put("buffer", JSONObject()
                .put("captured", stats.captured)
                .put("dropped", stats.dropped)
                .put("buffered", stats.buffered)
                .put("max_lines", stats.maxLines))
            .put("access", JSONObject()
                .put("root_detected", access.rootDetected)
                .put("root_verified", access.rootVerified)
                .put("shizuku_binder", access.shizukuBinder)
                .put("shizuku_permission", access.shizukuPermission)
                .put("shizuku_ready", access.shizukuReady)
                .put("active_service", access.activeServiceLabel)
                .put("uid", access.shizukuUid)
                .put("sui", access.isSui)
                .put("shizuku_next", access.isShizukuNext)
                .put("shizuku_plus", access.isShizukuPlus))
            .put("mcp", JSONObject()
                .put("running", runtime.running)
                .put("mode", runtime.mode.label.lowercase(Locale.ROOT))
                .put("port", runtime.port)
                .put("transport", "http")
                .put("interface", mcp.interfacePreference.label.lowercase(Locale.ROOT))
                .put("allow_actions", mcp.allowActions)
                .put("endpoint", endpoint ?: JSONObject.NULL))
            .put("http_capture", JSONObject()
                .put("running", com.sky.log.data.HttpRepository.state.value.running)
                .put("package", com.sky.log.data.HttpRepository.state.value.packageName ?: JSONObject.NULL)
                .put("mode", com.sky.log.data.HttpRepository.state.value.mode ?: JSONObject.NULL)
                .put("requests", com.sky.log.data.HttpRepository.state.value.requests)
                .put("error", com.sky.log.data.HttpRepository.state.value.error ?: JSONObject.NULL))
        return McpToolResult(json.toString(2))
    }

    private fun deviceInfo(): McpToolResult {
        val json = JSONObject()
            .put("manufacturer", Build.MANUFACTURER)
            .put("model", Build.MODEL)
            .put("android", Build.VERSION.RELEASE)
            .put("sdk", Build.VERSION.SDK_INT)
            .put("security_patch", Build.VERSION.SECURITY_PATCH)
            .put("abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown")
            .put("build", Build.DISPLAY)
            .put("app_version", BuildConfig.VERSION_NAME)
        return McpToolResult(json.toString(2))
    }

    private fun listApps(args: JSONObject): McpToolResult {
        val query = args.optString("query", "").trim()
        val section = args.optString("section", "all").trim().lowercase(Locale.ROOT)
        val limit = args.optInt("limit", 100).coerceIn(1, 500)
        val offset = args.optInt("offset", 0).coerceAtLeast(0)
        val pinnedOnly = args.optBoolean("pinned_only", false)

        val apps = runBlocking(Dispatchers.IO) {
            com.sky.log.data.AppRepository.loadInstalledApps(appContext)
        }
        val needle = query.lowercase(Locale.ROOT)
        val pinned = TargetStore.get(appContext).activated.value
        val filtered = apps.filter { app ->
            val matchesPinned = !pinnedOnly || app.packageName in pinned
            val matchesSection = when (section) {
                "user" -> !app.isSystem
                "system" -> app.isSystem
                else -> true
            }
            val matchesQuery = needle.isBlank() ||
                    app.label.lowercase(Locale.ROOT).contains(needle) ||
                    app.packageName.lowercase(Locale.ROOT).contains(needle)
            matchesPinned && matchesSection && matchesQuery
        }
        val page = filtered.drop(offset).take(limit)
        val activePackage = CaptureRepository.state.value.target?.packageName
        val activated = TargetStore.get(appContext).activated.value
        val httpApps = TargetStore.get(appContext).httpApps.value
        val items = JSONArray()
        page.forEach { app ->
            items.put(JSONObject()
                .put("package", app.packageName)
                .put("label", app.label)
                .put("system", app.isSystem)
                .put("uid", app.uid)
                .put("version", app.versionName ?: JSONObject.NULL)
                .put("active", app.packageName == activePackage)
                .put("pinned", app.packageName in activated)
                .put("http_capture", app.packageName in httpApps))
        }
        val result = JSONObject()
            .put("total", filtered.size)
            .put("offset", offset)
            .put("count", page.size)
            .put("apps", items)
        return McpToolResult(result.toString(2))
    }

    private fun getLogs(args: JSONObject): McpToolResult {
        val limit = args.optInt("limit", 200).coerceIn(1, 2000)
        val sinceId = args.optLong("since_id", 0L).coerceAtLeast(0L)
        val query = args.optString("query", "")
        val format = args.optString("format", "text")
        val levels = parseLevels(args)
        val snapshot = LogRepository.lines.value
        val maxId = snapshot.lastOrNull()?.id ?: 0L
        val effectiveSince = if (sinceId > maxId) 0L else sinceId
        val after = if (effectiveSince > 0) snapshot.filter { it.id > effectiveSince } else snapshot
        val filtered = LogParser.filter(after, levels, query, limit)
        return formatLogs("SkyLog logs", filtered, maxId, levels, query, format)
    }

    private fun getHttpLogs(args: JSONObject): McpToolResult {
        val limit = args.optInt("limit", 200).coerceIn(1, 2000)
        val sinceId = args.optLong("since_id", 0L).coerceAtLeast(0L)
        val query = args.optString("query", "").trim().lowercase(Locale.ROOT)
        val format = args.optString("format", "text")
        val includeDetails = args.optBoolean("details", false)
        val snapshot = HttpRepository.entries.value
        val maxId = snapshot.lastOrNull()?.id ?: 0L
        val effectiveSince = if (sinceId > maxId) 0L else sinceId
        val filtered = snapshot.asSequence()
            .filter { it.id > effectiveSince }
            .filter {
                query.isBlank() ||
                    it.host.lowercase(Locale.ROOT).contains(query) ||
                    it.path.orEmpty().lowercase(Locale.ROOT).contains(query) ||
                    it.method.lowercase(Locale.ROOT).contains(query) ||
                    it.status?.toString() == query
            }
            .toList()
            .takeLast(limit)
            .let { list -> if (includeDetails) list else list.map { it.copy(details = null) } }
        if (format.equals("json", ignoreCase = true)) {
            val array = JSONArray()
            filtered.forEach { entry ->
                array.put(JSONObject()
                    .put("id", entry.id)
                    .put("timestamp", entry.timestamp)
                    .put("protocol", entry.protocol)
                    .put("method", entry.method)
                    .put("host", entry.host)
                    .put("port", entry.port)
                    .put("path", entry.path ?: JSONObject.NULL)
                    .put("status", entry.status ?: JSONObject.NULL)
                    .put("request_bytes", entry.requestBytes)
                    .put("response_bytes", entry.responseBytes)
                    .put("duration_ms", entry.durationMs)
                    .put("note", entry.note ?: JSONObject.NULL)
                    .put("request_headers", entry.requestHeaders ?: JSONObject.NULL)
                    .put("request_body", entry.requestBody ?: JSONObject.NULL)
                    .put("response_headers", entry.responseHeaders ?: JSONObject.NULL)
                    .put("response_body", entry.responseBody ?: JSONObject.NULL)
                    .put("details", entry.details ?: JSONObject.NULL)
                    .put("block", entry.exportBlock()))

            }
            return McpToolResult(JSONObject()
                .put("count", filtered.size)
                .put("next_since_id", maxId)
                .put("requests", array)
                .toString())
        }
        val text = buildString {
            appendLine("SkyLog HTTP/S requests")
            appendLine("count: ${filtered.size}")
            appendLine("next_since_id: $maxId")
            appendLine("---")
            filtered.forEach { append(it.exportBlock()) }
        }
        return McpToolResult(text.trimEnd())
    }

    private fun clearHttpLogs(): McpToolResult {
        val state = HttpRepository.state.value
        HttpRepository.clear()
        if (state.running && state.packageName != null) {
            HttpRepository.begin(state.packageName, state.mode ?: "vpn")
        }
        return McpToolResult(JSONObject().put("cleared", true).toString(2))
    }

    private fun setHttpCapture(args: JSONObject): McpToolResult {
        val pkg = args.optString("package", "").trim()
        if (!ShellCommand.isValidPackage(pkg)) {
            return McpToolResult("Invalid package name.", isError = true)
        }
        val enabled = args.optBoolean("enabled", true)
        return try {
            appContext.packageManager.getApplicationInfo(pkg, 0)
            val snapshot = AccessManager.get(appContext).state.value
            val rootReady = snapshot.rootVerified
            if (enabled && !rootReady && android.net.VpnService.prepare(appContext) != null) {
                return McpToolResult(
                    "VPN permission is not granted. Open SkyLog on the device, enable traffic capture once and accept the Android VPN prompt. Root mode does not need this permission.",
                    isError = true,
                )
            }
            if (enabled) {
                TargetStore.get(appContext).httpApps.value
                    .filter { it != pkg }
                    .forEach { TargetStore.get(appContext).setHttpCaptureEnabled(it, false) }
                TargetStore.get(appContext).setHttpCaptureEnabled(pkg, true)
                TrafficController.start(appContext, pkg)
            } else {
                TargetStore.get(appContext).setHttpCaptureEnabled(pkg, false)
                TrafficController.stopIfActive(appContext, pkg)
            }
            McpToolResult(
                JSONObject()
                    .put("package", pkg)
                    .put("http_capture", enabled)
                    .put("independent_from_log_service", true)
                    .toString(2),
            )
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            McpToolResult("Package is not installed: $pkg", isError = true)
        }
    }

    private fun getLogStats(): McpToolResult {
        val lines = LogRepository.lines.value
        val stats = LogRepository.stats.value
        val capture = CaptureRepository.state.value
        val target = capture.target ?: TargetStore.get(appContext).target.value
        val byLevel = JSONObject()
        LogLevel.entries.forEach { level ->
            byLevel.put(level.name.lowercase(Locale.ROOT), lines.count { it.level == level })
        }
        val json = JSONObject()
            .put("capture_phase", capture.phase.name.lowercase(Locale.ROOT))
            .put("target", target.displayName())
            .put("mode", target.modeLabel())
            .put("buffer", JSONObject()
                .put("lines", lines.size)
                .put("captured", stats.captured)
                .put("dropped", stats.dropped)
                .put("buffered", stats.buffered)
                .put("max_lines", stats.maxLines)
                .put("last_line_at", stats.lastLineAt))
            .put("first_id", lines.firstOrNull()?.id ?: JSONObject.NULL)
            .put("last_id", lines.lastOrNull()?.id ?: JSONObject.NULL)
            .put("first_timestamp", lines.firstOrNull()?.timestamp ?: JSONObject.NULL)
            .put("last_timestamp", lines.lastOrNull()?.timestamp ?: JSONObject.NULL)
            .put("by_level", byLevel)
        return McpToolResult(json.toString(2))
    }

    private fun getCurrentActivity(): McpToolResult {
        val access = AccessManager.get(appContext).state.value
        if (!access.anyAccessReady) {
            return McpToolResult(
                "Privileged access is not ready. Open SkyLog → Settings → Access and grant Root/Shizuku.",
                isError = true,
            )
        }
        val backend = if (access.shizukuReady) BackendType.SHIZUKU else BackendType.ROOT
        val command = "/system/bin/dumpsys activity activities 2>/dev/null | " +
                "/system/bin/grep -m1 -E 'mResumedActivity|topResumedActivity'"
        val result = runBlocking(Dispatchers.IO) {
            AccessManager.get(appContext).runCommand(backend, command)
        }
        if (!result.ok || result.output.isBlank()) {
            return McpToolResult("Unable to read the foreground activity.", isError = true)
        }
        val packageName = Regex("([A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+)/")
            .find(result.output)
            ?.groupValues
            ?.getOrNull(1)
        val json = JSONObject()
            .put("package", packageName ?: JSONObject.NULL)
            .put("backend", backend.name.lowercase(Locale.ROOT))
            .put("raw", result.output.trim())
        return McpToolResult(json.toString(2))
    }

    private fun getCrashes(args: JSONObject): McpToolResult {
        val limit = args.optInt("limit", 200).coerceIn(1, 2000)
        val sinceId = args.optLong("since_id", 0L).coerceAtLeast(0L)
        val query = args.optString("query", "")
        val snapshot = LogRepository.lines.value
        val maxId = snapshot.lastOrNull()?.id ?: 0L
        val effectiveSince = if (sinceId > maxId) 0L else sinceId
        val after = if (effectiveSince > 0) snapshot.filter { it.id > effectiveSince } else snapshot
        val crashTags = setOf(
            "androidruntime", "debug", "libc", "crash_dump", "activitymanager",
            "am_anr", "am_crash", "am_proc_died", "lowmemorykiller", "lmkd",
            "zygote", "systemserver",
        )
        val keywords = listOf(
            "FATAL EXCEPTION", "ANR in", "has died", "Force finishing", "SIGSEGV",
            "SIGABRT", "signal 11", "signal 6", "am_crash", "Low on memory",
            "Killing", "Force stopping", "Process died", "crash",
        )
        val needle = query.lowercase(Locale.ROOT)
        val filtered = after.filter { line ->
            val crashLine = line.level == LogLevel.FATAL ||
                    line.level == LogLevel.ERROR ||
                    ((line.tag?.lowercase(Locale.ROOT) in crashTags) &&
                            keywords.any { line.message.contains(it, ignoreCase = true) })
            crashLine && (needle.isBlank() || line.searchText.contains(needle))
        }.takeLast(limit)
        return formatLogs("SkyLog crashes / lifecycle", filtered, maxId, LogLevel.all, query, "text")
    }

    private fun waitForLogs(args: JSONObject): McpToolResult {
        val limit = args.optInt("limit", 200).coerceIn(1, 2000)
        val requestedSince = args.optLong("since_id", 0L).coerceAtLeast(0L)
        val timeoutMs = args.optInt("timeout_ms", 5000).coerceIn(500, 15_000)
        val query = args.optString("query", "")
        val levels = parseLevels(args)
        // since_id = 0 means "wait for new lines from now", not "return the whole buffer".
        val sinceId = if (requestedSince > 0) requestedSince else {
            LogRepository.lines.value.lastOrNull()?.id ?: 0L
        }
        val deadline = System.currentTimeMillis() + timeoutMs
        var maxId = sinceId
        while (true) {
            val snapshot = LogRepository.lines.value
            maxId = snapshot.lastOrNull()?.id ?: sinceId
            val effectiveSince = if (sinceId > maxId) 0L else sinceId
            val after = if (effectiveSince > 0) snapshot.filter { it.id > effectiveSince } else snapshot
            val filtered = LogParser.filter(after, levels, query, limit)
            if (filtered.isNotEmpty()) {
                return formatLogs("SkyLog logs (waited)", filtered, maxId, levels, query, "text")
            }
            if (System.currentTimeMillis() >= deadline) break
            try {
                Thread.sleep(250)
            } catch (_: InterruptedException) {
                break
            }
        }
        return formatLogs("SkyLog logs (waited)", emptyList(), maxId, levels, query, "text")
    }

    private fun getAppInfo(args: JSONObject): McpToolResult {
        val pkg = args.optString("package", "").trim()
        if (!ShellCommand.isValidPackage(pkg)) {
            return McpToolResult("Invalid package name.", isError = true)
        }
        return try {
            val info = appContext.packageManager.getApplicationInfo(pkg, 0)
            val packageInfo = appContext.packageManager.getPackageInfo(pkg, 0)
            val label = info.loadLabel(appContext.packageManager)?.toString()?.trim().takeUnless { it.isNullOrEmpty() }
                ?: pkg
            val pid = runBlocking(Dispatchers.IO) {
                AccessManager.get(appContext).resolvePidIfReady(pkg)
            }
            val capture = CaptureRepository.state.value
            val activated = TargetStore.get(appContext).activated.value
            val httpCapture = TargetStore.get(appContext).httpApps.value.contains(pkg)
            val json = JSONObject()
                .put("package", pkg)
                .put("label", label)
                .put("version", packageInfo.versionName ?: JSONObject.NULL)
                .put("uid", info.uid)
                .put("system", (info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0)
                .put("enabled", info.enabled)
                .put("launchable", appContext.packageManager.getLaunchIntentForPackage(pkg) != null)
                .put("pinned", pkg in activated)
                .put("http_capture", httpCapture)
                .put("active_capture", capture.target?.packageName == pkg)
                .put("service_tag", TargetStore.get(appContext).getTag(pkg))
                .put("pid", pid ?: JSONObject.NULL)
            McpToolResult(json.toString(2))
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            McpToolResult("Package is not installed: $pkg", isError = true)
        } catch (t: Throwable) {
            McpToolResult("Unable to read app info: ${t.message ?: t.javaClass.simpleName}", isError = true)
        }
    }

    private fun getPid(args: JSONObject): McpToolResult {
        val pkg = args.optString("package", "").trim()
        if (!ShellCommand.isValidPackage(pkg)) {
            return McpToolResult("Invalid package name.", isError = true)
        }
        val access = AccessManager.get(appContext).state.value
        if (!access.anyAccessReady) {
            return McpToolResult(
                "Privileged access is not ready. Open SkyLog → Settings → Access and grant Root/Shizuku.",
                isError = true,
            )
        }
        val uid = try {
            appContext.packageManager.getApplicationInfo(pkg, 0).uid
        } catch (_: Throwable) {
            null
        }
        val pid = runBlocking(Dispatchers.IO) {
            AccessManager.get(appContext).resolvePidIfReady(pkg)
        }
        val json = JSONObject()
            .put("package", pkg)
            .put("uid", uid ?: JSONObject.NULL)
            .put("pid", pid ?: JSONObject.NULL)
            .put("running", pid != null)
        return McpToolResult(json.toString(2))
    }

    private fun pinApp(args: JSONObject): McpToolResult {
        val pkg = args.optString("package", "").trim()
        if (!ShellCommand.isValidPackage(pkg)) {
            return McpToolResult("Invalid package name.", isError = true)
        }
        val pinned = args.optBoolean("pinned", true)
        return try {
            appContext.packageManager.getApplicationInfo(pkg, 0)
            val store = TargetStore.get(appContext)
            if (pinned) store.activate(pkg) else store.deactivate(pkg)
            McpToolResult(JSONObject().put("package", pkg).put("pinned", pinned).toString(2))
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            McpToolResult("Package is not installed: $pkg", isError = true)
        }
    }

    private fun setServiceTag(args: JSONObject): McpToolResult {
        val pkg = args.optString("package", "").trim()
        val tag = args.optString("tag", "").trim()
        if (!ShellCommand.isValidPackage(pkg)) {
            return McpToolResult("Invalid package name.", isError = true)
        }
        if (!ShellCommand.isValidTag(tag)) {
            return McpToolResult("Invalid tag.", isError = true)
        }
        return try {
            appContext.packageManager.getApplicationInfo(pkg, 0)
            TargetStore.get(appContext).setTag(pkg, tag)
            McpToolResult(
                JSONObject()
                    .put("package", pkg)
                    .put("tag", tag)
                    .put("mode", if (tag.isBlank()) "PID" else "APP+TAG")
                    .toString(2),
            )
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            McpToolResult("Package is not installed: $pkg", isError = true)
        }
    }

    private fun formatLogs(
        title: String,
        lines: List<com.sky.log.data.LogLine>,
        nextSince: Long,
        levels: Set<LogLevel>,
        query: String,
        format: String,
    ): McpToolResult {
        val target = CaptureRepository.state.value.target ?: TargetStore.get(appContext).target.value
        if (format.trim().equals("json", ignoreCase = true)) {
            val jsonLines = JSONArray()
            lines.forEach { line ->
                jsonLines.put(JSONObject()
                    .put("id", line.id)
                    .put("level", line.level.name.lowercase(Locale.ROOT))
                    .put("pid", line.pid ?: JSONObject.NULL)
                    .put("uid", line.uid ?: JSONObject.NULL)
                    .put("tag", line.tag ?: JSONObject.NULL)
                    .put("message", line.message)
                    .put("raw", line.raw))
            }
            return McpToolResult(JSONObject()
                .put("target", target.displayName())
                .put("mode", target.modeLabel())
                .put("count", lines.size)
                .put("next_since_id", nextSince)
                .put("lines", jsonLines)
                .toString())
        }
        val text = buildString {
            appendLine(title)
            appendLine("target: ${target.displayName()} (${target.modeLabel()})")
            appendLine("count: ${lines.size}")
            appendLine("next_since_id: $nextSince")
            appendLine("filter_levels: ${levels.joinToString(",") { it.name.lowercase(Locale.ROOT) }}")
            if (query.isNotBlank()) appendLine("query: $query")
            appendLine("---")
            lines.forEach { appendLine(it.raw) }
        }
        return McpToolResult(text.trimEnd())
    }

    private fun startCapture(args: JSONObject): McpToolResult {
        val pkg = args.optString("package", "").trim().ifBlank { null }
        val tag = args.optString("tag", "").trim()
        if (!ShellCommand.isValidTag(tag)) {
            return McpToolResult("Invalid tag. Use letters, numbers, '.', '_', ':', '/' or '-'.", isError = true)
        }
        if (pkg != null) {
            if (!ShellCommand.isValidPackage(pkg)) {
                return McpToolResult("Invalid package name: $pkg", isError = true)
            }
            try {
                appContext.packageManager.getApplicationInfo(pkg, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                return McpToolResult("Package is not installed: $pkg", isError = true)
            }
        }

        val label = pkg?.let { loadLabel(it) }
        val target = LogTarget(packageName = pkg, label = label, tag = tag)
        val settings = SettingsRepository.get(appContext).settings.value

        val access = runBlocking(Dispatchers.IO) {
            try {
                withTimeout(30_000) {
                    AccessManager.get(appContext).ensureBackend(settings.accessPreference)
                }
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }
        if (access.isFailure) {
            return McpToolResult(
                access.exceptionOrNull()?.message
                    ?: "Privileged access is unavailable. Open SkyLog → Settings → Access and grant Root/Shizuku.",
                isError = true,
            )
        }

        TargetStore.get(appContext).setTarget(pkg, label, tag)
        val intent = Intent(appContext, LogCaptureService::class.java)
            .setAction(LogCaptureService.ACTION_START)
            .putExtra(LogCaptureService.EXTRA_PACKAGE, pkg)
            .putExtra(LogCaptureService.EXTRA_LABEL, label)
            .putExtra(LogCaptureService.EXTRA_TAG, tag)
        return try {
            ContextCompat.startForegroundService(appContext, intent)
            val json = JSONObject()
                .put("started", true)
                .put("package", pkg ?: JSONObject.NULL)
                .put("label", label ?: JSONObject.NULL)
                .put("tag", tag)
                .put("mode", target.modeLabel())
            McpToolResult(json.toString(2))
        } catch (t: Throwable) {
            McpToolResult(
                "Unable to start log service: ${t.message ?: t.javaClass.simpleName}",
                isError = true,
            )
        }
    }

    private fun stopCapture(): McpToolResult {
        val intent = Intent(appContext, LogCaptureService::class.java)
            .setAction(LogCaptureService.ACTION_STOP)
        val ok = try {
            appContext.startService(intent)
            true
        } catch (_: Throwable) {
            appContext.stopService(Intent(appContext, LogCaptureService::class.java))
            true
        }
        return McpToolResult(JSONObject().put("stopped", ok).toString(2))
    }

    private fun clearLogs(): McpToolResult {
        LogRepository.clear()
        return McpToolResult(JSONObject().put("cleared", true).toString(2))
    }


    private fun exportLogs(args: JSONObject): McpToolResult {
        val limit = args.optInt("limit", 20_000).coerceIn(1, 50_000)
        val sinceId = args.optLong("since_id", 0L).coerceAtLeast(0L)
        val query = args.optString("query", "")
        val levels = parseLevels(args)
        val snapshot = LogRepository.lines.value
        val maxId = snapshot.lastOrNull()?.id ?: 0L
        val effectiveSince = if (sinceId > maxId) 0L else sinceId
        val after = if (effectiveSince > 0) snapshot.filter { it.id > effectiveSince } else snapshot
        val filtered = LogParser.filter(after, levels, query, limit)
        val target = CaptureRepository.state.value.target ?: TargetStore.get(appContext).target.value
        if (filtered.isEmpty()) {
            return McpToolResult("There are no matching log lines to export.", isError = true)
        }
        val text = com.sky.log.util.LogExporter.build(appContext, target, filtered)
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > McpFileStore.MAX_FILE_BYTES) {
            return McpToolResult(
                "Export is ${bytes.size / 1024 / 1024} MB; the maximum is 5 MB. Reduce limit, use since_id or add a query/level filter.",
                isError = true,
            )
        }
        val directory = java.io.File(appContext.cacheDir, "mcp_exports").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - 15 * 60 * 1000L
        directory.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        val name = com.sky.log.util.LogExporter.suggestedLogFileName()
        val file = java.io.File(directory, name)
        return try {
            file.writeBytes(bytes)
            val registered = McpFileStore.register(file, name, "text/plain; charset=utf-8")
                ?: return McpToolResult("Unable to register the export file.", isError = true)
            val base = McpNetwork.baseUrl(
                McpRuntime.state.value.mode,
                McpRuntime.state.value.port,
                McpSettingsRepository.get(appContext).settings.value.interfacePreference,
            ) ?: return McpToolResult("No reachable MCP address for the download link.", isError = true)
            val url = "$base/files/${registered.first}?token=${registered.second}"
            McpToolResult(
                text = "Exported ${filtered.size} lines (${bytes.size} bytes) as ${name}.\n" +
                        "Download (valid 10 minutes, max 5 MB): $url",
                resourceUri = url,
                resourceName = name,
                resourceMimeType = "text/plain",
                resourceSize = bytes.size.toLong(),
            )
        } catch (t: Throwable) {
            McpToolResult("Export failed: ${t.message ?: t.javaClass.simpleName}", isError = true)
        }
    }

    private fun exportHttp(args: JSONObject): McpToolResult {
        val limit = args.optInt("limit", 2_000).coerceIn(1, 5_000)
        val sinceId = args.optLong("since_id", 0L).coerceAtLeast(0L)
        val query = args.optString("query", "").trim().lowercase(Locale.ROOT)
        val target = CaptureRepository.state.value.target ?: TargetStore.get(appContext).target.value
        val snapshot = com.sky.log.data.HttpRepository.entries.value
        val maxId = snapshot.lastOrNull()?.id ?: 0L
        val effectiveSince = if (sinceId > maxId) 0L else sinceId
        val filtered = snapshot.asSequence()
            .filter { it.id > effectiveSince }
            .filter {
                query.isBlank() ||
                    it.host.lowercase(Locale.ROOT).contains(query) ||
                    it.path.orEmpty().lowercase(Locale.ROOT).contains(query) ||
                    it.method.lowercase(Locale.ROOT).contains(query) ||
                    it.status?.toString() == query
            }
            .toList()
            .takeLast(limit)
        if (filtered.isEmpty()) {
            return McpToolResult("There are no matching HTTP/S entries to export.", isError = true)
        }
        val text = com.sky.log.util.LogExporter.buildHttp(appContext, target, filtered)
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > McpFileStore.MAX_FILE_BYTES) {
            return McpToolResult(
                "HTTP/S export is ${bytes.size / 1024 / 1024} MB; the maximum is 5 MB. Reduce limit or use since_id/query.",
                isError = true,
            )
        }
        val directory = java.io.File(appContext.cacheDir, "mcp_exports").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - 15 * 60 * 1000L
        directory.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        val name = com.sky.log.util.LogExporter.suggestedHttpFileName()
        val file = java.io.File(directory, name)
        return try {
            file.writeBytes(bytes)
            val registered = McpFileStore.register(file, name, "text/plain; charset=utf-8")
                ?: return McpToolResult("Unable to register the HTTP/S export file.", isError = true)
            val base = McpNetwork.baseUrl(
                McpRuntime.state.value.mode,
                McpRuntime.state.value.port,
                McpSettingsRepository.get(appContext).settings.value.interfacePreference,
            ) ?: return McpToolResult("No reachable MCP address for the download link.", isError = true)
            val url = "$base/files/${registered.first}?token=${registered.second}"
            McpToolResult(
                text = "Exported ${filtered.size} HTTP/S entries (${bytes.size} bytes) as ${name}.\n" +
                        "Download (valid 10 minutes, max 5 MB): $url",
                resourceUri = url,
                resourceName = name,
                resourceMimeType = "text/plain",
                resourceSize = bytes.size.toLong(),
            )
        } catch (t: Throwable) {
            McpToolResult("HTTP/S export failed: ${t.message ?: t.javaClass.simpleName}", isError = true)
        }
    }

    private fun forceStop(args: JSONObject): McpToolResult {
        val guard = requireActions(args) ?: return McpToolResult(
            "App actions are disabled. Enable them in SkyLog → Settings → SkyLogMCP.",
            isError = true,
        )
        val pkg = args.optString("package", "").trim()
        if (!ShellCommand.isValidPackage(pkg)) {
            return McpToolResult("Invalid package name.", isError = true)
        }
        val backendResult = ensureAccess()
        if (backendResult.isFailure) {
            return McpToolResult(
                backendResult.exceptionOrNull()?.message ?: "Privileged access is unavailable.",
                isError = true,
            )
        }
        val result = runBlocking(Dispatchers.IO) {
            AccessManager.get(appContext).runCommand(
                backendResult.getOrThrow(),
                ShellCommand.forceStop(pkg),
            )
        }
        return McpToolResult(
            JSONObject()
                .put("package", pkg)
                .put("exit_code", result.exitCode)
                .put("output", result.output)
                .put("ok", result.ok)
                .toString(2),
            isError = !result.ok,
        )
    }

    private fun restartApp(args: JSONObject): McpToolResult {
        val guard = requireActions(args) ?: return McpToolResult(
            "App actions are disabled. Enable them in SkyLog → Settings → SkyLogMCP.",
            isError = true,
        )
        val pkg = args.optString("package", "").trim()
        if (!ShellCommand.isValidPackage(pkg)) {
            return McpToolResult("Invalid package name.", isError = true)
        }
        val backendResult = ensureAccess()
        if (backendResult.isFailure) {
            return McpToolResult(
                backendResult.exceptionOrNull()?.message ?: "Privileged access is unavailable.",
                isError = true,
            )
        }
        val result = runBlocking(Dispatchers.IO) {
            AccessManager.get(appContext).runCommand(
                backendResult.getOrThrow(),
                ShellCommand.forceStop(pkg),
            )
        }
        if (!result.ok) return McpToolResult(result.output.ifBlank { "Force-stop failed." }, isError = true)
        Thread.sleep(700)
        val backend = backendResult.getOrThrow()
        val launched = launchWithBackend(pkg, backend) || AppActions.launchApp(appContext, pkg)
        return McpToolResult(
            JSONObject()
                .put("package", pkg)
                .put("force_stopped", true)
                .put("launched", launched)
                .toString(2),
            isError = !launched,
        )
    }

    private fun openApp(args: JSONObject): McpToolResult {
        val pkg = args.optString("package", "").trim()
        if (!ShellCommand.isValidPackage(pkg)) {
            return McpToolResult("Invalid package name.", isError = true)
        }
        val access = AccessManager.get(appContext).state.value
        val readyBackend = when {
            access.shizukuReady -> com.sky.log.data.BackendType.SHIZUKU
            access.rootVerified -> com.sky.log.data.BackendType.ROOT
            else -> null
        }
        val launched = (readyBackend?.let { launchWithBackend(pkg, it) } == true) ||
                AppActions.launchApp(appContext, pkg)
        return McpToolResult(
            JSONObject().put("package", pkg).put("launched", launched).toString(2),
            isError = !launched,
        )
    }

    /**
     * `am start` from shell/root bypasses the background-activity-start restriction
     * that would otherwise block opening an app from the MCP foreground service.
     */
    private fun launchWithBackend(packageName: String, backend: com.sky.log.data.BackendType): Boolean {
        val component = try {
            appContext.packageManager.getLaunchIntentForPackage(packageName)
                ?.component
                ?.flattenToShortString()
        } catch (_: Throwable) {
            null
        } ?: return false
        val result = runBlocking(Dispatchers.IO) {
            try {
                AccessManager.get(appContext).runCommand(
                    backend,
                    ShellCommand.startActivity(component),
                )
            } catch (_: Throwable) {
                null
            }
        } ?: return false
        return result.ok
    }

    private fun requireActions(args: JSONObject): Unit? {
        val settings = McpSettingsRepository.get(appContext).settings.value
        if (!settings.allowActions) return null
        if (!args.optBoolean("confirm", false)) return null
        return Unit
    }

    private fun ensureAccess(): Result<com.sky.log.data.BackendType> {
        val settings = SettingsRepository.get(appContext).settings.value
        val result = runBlocking(Dispatchers.IO) {
            try {
                withTimeout(30_000) {
                    AccessManager.get(appContext).ensureBackend(settings.accessPreference)
                }
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }
        return result
    }

    private fun parseLevels(args: JSONObject): Set<LogLevel> {
        val array = args.optJSONArray("levels")
        if (array != null && array.length() > 0) {
            val parsed = HashSet<LogLevel>()
            for (i in 0 until array.length()) {
                LogLevel.entries.firstOrNull {
                    it.name.equals(array.optString(i), ignoreCase = true) ||
                            it.label.equals(array.optString(i), ignoreCase = true)
                }?.let(parsed::add)
            }
            if (parsed.isNotEmpty()) return parsed
        }
        val text = args.optString("levels", "")
        if (text.isNotBlank()) {
            val parsed = text.split(',').mapNotNull { token ->
                LogLevel.entries.firstOrNull {
                    it.name.equals(token.trim(), ignoreCase = true) ||
                            it.label.equals(token.trim(), ignoreCase = true)
                }
            }.toSet()
            if (parsed.isNotEmpty()) return parsed
        }
        return LogLevel.all
    }

    private fun loadLabel(packageName: String): String = try {
        val info = appContext.packageManager.getApplicationInfo(packageName, 0)
        info.loadLabel(appContext.packageManager)?.toString()?.trim().takeUnless { it.isNullOrEmpty() }
            ?: packageName
    } catch (_: Throwable) {
        packageName
    }

}
