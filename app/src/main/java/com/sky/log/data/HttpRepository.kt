package com.sky.log.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * One captured connection or HTTP transaction.
 *
 * HTTP stores request/response headers and bodies. HTTPS stores the TLS ClientHello
 * metadata. QUIC stores Initial/ClientHello metadata. Generic TCP/UDP entries only have
 * URL, duration and traffic.
 */
data class HttpEntry(
    val id: Long,
    val timestamp: Long,
    val protocol: String,
    val method: String,
    val host: String,
    val port: Int,
    val path: String?,
    val status: Int?,
    val requestBytes: Long,
    val responseBytes: Long,
    val durationMs: Long,
    val note: String? = null,
    val details: String? = null,
    val requestHeaders: String? = null,
    val requestBody: String? = null,
    val responseHeaders: String? = null,
    val responseBody: String? = null,
) {
    fun exportBlock(): String {
        val statusText = status?.let { "Response Code: $it ${reason(it)}" }
        val header = buildList {
            requestHeaders?.takeIf { it.isNotBlank() }?.let { add(it) }
            responseHeaders?.takeIf { it.isNotBlank() }?.let { add(it) }
            details?.takeIf { it.isNotBlank() }?.let { add(it) }
        }.joinToString("\n\n")
        val payload = if (protocol == "HTTPS" || protocol == "QUIC") {
            "[Cifrado]"
        } else {
            buildList {
                requestBody?.takeIf { it.isNotBlank() }?.let { add(it) }
                responseBody?.takeIf { it.isNotBlank() }?.let { add(it) }
            }.joinToString("\n\n").let { text ->
                if (text.isNotBlank() && looksBinary(text)) "[Cifrado]" else text
            }
        }

        return buildString {
            appendLine("URL: ${displayUrl()}")
            appendLine("Ms: $durationMs MS")
            appendLine(
                "Traffic: ↑${HttpRepository.formatBytes(requestBytes)} " +
                    "| ↓${HttpRepository.formatBytes(responseBytes)}"
            )
            statusText?.let { appendLine(it) }
            if (header.isNotBlank()) {
                appendLine("Header:")
                appendLine(header)
            }
            if (payload.isNotBlank()) {
                appendLine("Payload:")
                appendLine(payload)
            }
            appendLine("=========================")
        }
    }

    fun displayUrl(): String {
        val hostText = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        val scheme = when (protocol) {
            "HTTP" -> "http"
            "HTTPS" -> "https"
            "QUIC" -> "quic"
            "TCP" -> "tcp"
            "UDP" -> "udp"
            else -> protocol.lowercase(Locale.ROOT)
        }
        val defaultPort = when (scheme) {
            "http" -> 80
            "https" -> 443
            else -> -1
        }
        val portText = if (port == defaultPort) "" else ":$port"
        return when {
            path != null && (scheme == "http" || scheme == "https") ->
                "$scheme://$hostText$portText${if (path.startsWith("/")) path else "/$path"}"
            else -> "$scheme://$hostText$portText"
        }
    }

    private fun looksBinary(text: String): Boolean {
        val sample = text.take(1_024)
        if (sample.isEmpty()) return false
        var suspicious = 0
        for (char in sample) {
            val code = char.code
            if (code == 0 || code == 0x7F || (code in 1..8) || (code in 14..31)) {
                suspicious++
            } else if (char == '\uFFFD') {
                suspicious++
            }
        }
        return suspicious > (sample.length / 10).coerceAtLeast(1)
    }

    private fun reason(code: Int): String = when (code) {
        100 -> "Continue"
        101 -> "Switching Protocols"
        200 -> "OK"
        201 -> "Created"
        202 -> "Accepted"
        204 -> "No Content"
        206 -> "Partial Content"
        300 -> "Multiple Choices"
        301 -> "Moved Permanently"
        302 -> "Found"
        303 -> "See Other"
        304 -> "Not Modified"
        307 -> "Temporary Redirect"
        308 -> "Permanent Redirect"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        408 -> "Request Timeout"
        409 -> "Conflict"
        410 -> "Gone"
        413 -> "Payload Too Large"
        415 -> "Unsupported Media Type"
        418 -> "I'm a Teapot"
        422 -> "Unprocessable Entity"
        429 -> "Too Many Requests"
        500 -> "Internal Server Error"
        501 -> "Not Implemented"
        502 -> "Bad Gateway"
        503 -> "Service Unavailable"
        504 -> "Gateway Timeout"
        else -> "Status"
    }
}

data class HttpCaptureState(
    val running: Boolean = false,
    val packageName: String? = null,
    val mode: String? = null,
    val error: String? = null,
    val startedAt: Long = 0L,
    val requests: Long = 0L,
    val lastAt: Long = 0L,
)

/**
 * In-memory ring buffer for captured connections. It keeps a bounded number of entries
 * so a chatty app cannot exhaust memory.
 */
object HttpRepository {

    const val MAX_LINES = 1_000

    private val nextId = AtomicLong(0L)
    private val _entries = MutableStateFlow<List<HttpEntry>>(emptyList())
    val entries: StateFlow<List<HttpEntry>> = _entries.asStateFlow()

    private val _state = MutableStateFlow(HttpCaptureState())
    val state: StateFlow<HttpCaptureState> = _state.asStateFlow()

    fun begin(packageName: String, mode: String = "vpn") {
        _state.value = HttpCaptureState(
            running = true,
            packageName = packageName,
            mode = mode,
            startedAt = System.currentTimeMillis(),
        )
    }

    fun markStopped() {
        _state.update { it.copy(running = false) }
    }

    fun setError(message: String?) {
        _state.update { it.copy(error = message, running = false) }
    }

    fun add(
        protocol: String,
        method: String,
        host: String,
        port: Int,
        path: String?,
        note: String? = null,
        details: String? = null,
        requestHeaders: String? = null,
        requestBody: String? = null,
        responseHeaders: String? = null,
        responseBody: String? = null,
    ): Long {
        val id = nextId.incrementAndGet()
        val now = System.currentTimeMillis()
        val entry = HttpEntry(
            id = id,
            timestamp = now,
            protocol = protocol,
            method = method,
            host = host,
            port = port,
            path = path,
            status = null,
            requestBytes = 0L,
            responseBytes = 0L,
            durationMs = 0L,
            note = note,
            details = details,
            requestHeaders = requestHeaders,
            requestBody = requestBody,
            responseHeaders = responseHeaders,
            responseBody = responseBody,
        )
        _entries.update { current ->
            val merged = current + entry
            if (merged.size > MAX_LINES) merged.takeLast(MAX_LINES) else merged
        }
        _state.update { it.copy(requests = it.requests + 1, lastAt = now) }
        return id
    }

    fun finish(
        id: Long,
        status: Int?,
        requestBytes: Long,
        responseBytes: Long,
        durationMs: Long,
        details: String? = null,
        requestHeaders: String? = null,
        requestBody: String? = null,
        responseHeaders: String? = null,
        responseBody: String? = null,
    ) {
        _entries.update { current ->
            current.map { entry ->
                if (entry.id != id) {
                    entry
                } else {
                    entry.copy(
                        status = status ?: entry.status,
                        requestBytes = requestBytes,
                        responseBytes = responseBytes,
                        durationMs = durationMs,
                        details = details ?: entry.details,
                        requestHeaders = requestHeaders ?: entry.requestHeaders,
                        requestBody = requestBody ?: entry.requestBody,
                        responseHeaders = responseHeaders ?: entry.responseHeaders,
                        responseBody = responseBody ?: entry.responseBody,
                    )
                }
            }
        }
        _state.update { it.copy(lastAt = System.currentTimeMillis()) }
    }

    fun clear() {
        _entries.value = emptyList()
        _state.value = HttpCaptureState()
    }

    /** Clear entries but keep the traffic session state (running/package/mode). */
    fun clearEntries() {
        _entries.value = emptyList()
        _state.update { it.copy(requests = 0, lastAt = 0) }
    }

    fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1_024L -> "$bytes B"
            bytes < 1_048_576L -> String.format(Locale.US, "%.1f KB", bytes / 1_024.0)
            bytes < 1_073_741_824L -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
            bytes < 1_099_511_627_776L -> String.format(Locale.US, "%.2f GB", bytes / 1_073_741_824.0)
            else -> String.format(Locale.US, "%.2f TB", bytes / 1_099_511_627_776.0)
        }
    }
}
