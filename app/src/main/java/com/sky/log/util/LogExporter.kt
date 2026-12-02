package com.sky.log.util

import android.content.Context
import android.os.Build
import com.sky.log.data.HttpEntry
import com.sky.log.data.HttpRepository
import com.sky.log.data.LogLine
import com.sky.log.data.LogTarget
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object LogExporter {

    private const val DIVIDER = "----------------------------------------------------------------"

    fun build(
        context: Context,
        target: LogTarget,
        lines: List<LogLine>,
    ): String {
        val stamp = stamp()
        return buildString {
            appendLine("SkyLog log export")
            appendLine("Generated: $stamp")
            appendLine("Target: ${target.displayName()} (${target.modeLabel()})")
            appendLine("Device: ${device()}")
            appendLine(DIVIDER)
            for (line in lines) {
                appendLine(line.raw)
            }
        }
    }

    fun buildHttp(
        context: Context,
        target: LogTarget,
        entries: List<HttpEntry>,
    ): String {
        val stamp = stamp()
        return buildString {
            appendLine("SkyHTTP")
            appendLine("Generated: $stamp")
            appendLine("Target: ${target.displayName()} (${target.modeLabel()})")
            appendLine("Device: ${device()}")
            appendLine(
                when (HttpRepository.state.value.mode) {
                    "root" -> "Transport: Root iptables + transparent relay (no certificate)"
                    "vpn" -> "Transport: local VPN / SOCKS5 (no root, no certificate)"
                    else -> "Transport: local capture (no certificate)"
                }
            )
            appendLine("Note: HTTPS and QUIC payloads are encrypted; metadata and plaintext HTTP are shown.")
            appendLine(DIVIDER)
            appendLine("HTTP/S REQUESTS (${entries.size})")
            if (entries.isEmpty()) {
                appendLine("No HTTP/S requests captured for this app.")
            } else {
                for (entry in entries) {
                    append(entry.exportBlock())
                }
            }
        }
    }

    fun suggestedLogFileName(): String = "SkyLog.txt"

    fun suggestedHttpFileName(): String = "SkyHTTP.txt"

    private fun stamp(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    private fun device(): String =
        "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
}
