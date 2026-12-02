package com.sky.log.util

import com.sky.log.data.LogLevel
import com.sky.log.data.LogLine
import java.util.Locale

/**
 * Tolerant parsers for the logcat formats SkyLog asks for.
 * The primary format is `threadtime`; `time` and `brief` are accepted as a fallback
 * so that pasted/exported logs still render nicely.
 */
object LogParser {

    // 11-22 17:01:23.456  10123  1234  1250 I ActivityManager: Start proc
    private val THREADTIME_UID = Regex(
        """^(\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d{3})\s+(\S+)\s+(\d+)\s+(\d+)\s+([VDIWEFAS])\s+(.*?)\s*:\s?(.*)$"""
    )

    // 11-22 17:01:23.456  1234  1250 I ActivityManager: Start proc 1234:com.example/u0a123
    private val THREADTIME = Regex(
        """^(\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d{3})\s+(\d+)\s+(\d+)\s+([VDIWEFAS])\s+(.*?)\s*:\s?(.*)$"""
    )

    // 11-22 17:01:23.456 I/ActivityManager( 1234): Start proc
    private val TIME = Regex(
        """^(\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d{3})\s+([VDIWEFAS])\s*/\s*(.*?)\s*\(\s*(\d+)\s*\)\s*:\s?(.*)$"""
    )

    // I/ActivityManager( 1234): Start proc
    private val BRIEF = Regex(
        """^([VDIWEFAS])\s*/\s*(.*?)\s*\(\s*(\d+)\s*\)\s*:\s?(.*)$"""
    )

    fun parse(rawLine: String, id: Long): LogLine {
        val raw = rawLine.trimEnd('\r')
        THREADTIME_UID.matchEntire(raw)?.let { match ->
            return LogLine(
                id = id,
                raw = raw,
                timestamp = match.groupValues[1],
                uid = LogcatFilter.parseUidToken(match.groupValues[2]),
                pid = match.groupValues[3].toIntOrNull(),
                tid = match.groupValues[4].toIntOrNull(),
                level = LogLevel.fromLetter(match.groupValues[5].first()),
                tag = match.groupValues[6].trim().ifEmpty { null },
                message = match.groupValues[7],
            )
        }
        THREADTIME.matchEntire(raw)?.let { match ->
            return LogLine(
                id = id,
                raw = raw,
                timestamp = match.groupValues[1],
                uid = null,
                pid = match.groupValues[2].toIntOrNull(),
                tid = match.groupValues[3].toIntOrNull(),
                level = LogLevel.fromLetter(match.groupValues[4].first()),
                tag = match.groupValues[5].trim().ifEmpty { null },
                message = match.groupValues[6],
            )
        }
        TIME.matchEntire(raw)?.let { match ->
            return LogLine(
                id = id,
                raw = raw,
                timestamp = match.groupValues[1],
                uid = null,
                pid = match.groupValues[4].toIntOrNull(),
                tid = null,
                level = LogLevel.fromLetter(match.groupValues[2].first()),
                tag = match.groupValues[3].trim().ifEmpty { null },
                message = match.groupValues[5],
            )
        }
        BRIEF.matchEntire(raw)?.let { match ->
            return LogLine(
                id = id,
                raw = raw,
                timestamp = null,
                uid = null,
                pid = match.groupValues[3].toIntOrNull(),
                tid = null,
                level = LogLevel.fromLetter(match.groupValues[1].first()),
                tag = match.groupValues[2].trim().ifEmpty { null },
                message = match.groupValues[4],
            )
        }
        return LogLine(
            id = id,
            raw = raw,
            timestamp = null,
            uid = null,
            pid = null,
            tid = null,
            level = LogLevel.UNKNOWN,
            tag = null,
            message = raw,
        )
    }

    fun filter(
        lines: List<LogLine>,
        levels: Set<LogLevel>,
        query: String,
        limit: Int,
    ): List<LogLine> {
        if (limit <= 0) return emptyList()
        val normalizedQuery = query.trim().lowercase(Locale.ROOT)
        val filtered = if (normalizedQuery.isEmpty()) {
            lines.asSequence().filter { it.level in levels }
        } else {
            lines.asSequence().filter { it.level in levels && it.searchText.contains(normalizedQuery) }
        }
        val result = filtered.toList()
        return if (result.size <= limit) result else result.subList(result.size - limit, result.size)
    }

    fun prettifyTag(tag: String): String = tag.replace('_', ' ')
}
