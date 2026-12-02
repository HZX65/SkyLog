package com.sky.log.util

import com.sky.log.data.LogLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogParserTest {

    @Test
    fun parsesThreadtimeFormat() {
        val line = LogParser.parse(
            "11-22 17:01:23.456  1234  1250 I ActivityManager: Start proc 1234:com.example/u0a123",
            42L,
        )
        assertEquals(42L, line.id)
        assertEquals("11-22 17:01:23.456", line.timestamp)
        assertEquals(1234, line.pid)
        assertEquals(1250, line.tid)
        assertEquals(LogLevel.INFO, line.level)
        assertEquals("ActivityManager", line.tag)
        assertEquals("Start proc 1234:com.example/u0a123", line.message)
    }

    @Test
    fun parsesThreadtimeWithUidFormat() {
        val line = LogParser.parse(
            "11-22 17:01:23.456  10123  1234  1250 I ActivityManager: Start proc",
            7L,
        )
        assertEquals(10123, line.uid)
        assertEquals(1234, line.pid)
        assertEquals(1250, line.tid)
        assertEquals("ActivityManager", line.tag)
    }

    @Test
    fun keepsColonsInMessage() {
        val line = LogParser.parse(
            "11-22 17:01:23.456  77  78 E Network: failed: timeout: retrying",
            1L,
        )
        assertEquals("Network", line.tag)
        assertEquals("failed: timeout: retrying", line.message)
    }

    @Test
    fun parsesTimeAndBriefFormats() {
        val time = LogParser.parse("11-22 17:01:23.456 W/PackageManager(  123): Permission denied", 1L)
        assertEquals(LogLevel.WARN, time.level)
        assertEquals("PackageManager", time.tag)
        assertEquals(123, time.pid)

        val brief = LogParser.parse("D/MyTag( 99): hello", 2L)
        assertEquals(LogLevel.DEBUG, brief.level)
        assertEquals("MyTag", brief.tag)
        assertEquals(99, brief.pid)
        assertEquals("hello", brief.message)

        val assertion = LogParser.parse("11-22 17:01:23.456  7  8 A AndroidRuntime: FATAL EXCEPTION", 3L)
        assertEquals(LogLevel.FATAL, assertion.level)
        assertEquals("AndroidRuntime", assertion.tag)
    }

    @Test
    fun keepsUnrecognisedLinesAsRawText() {
        val line = LogParser.parse("--------- beginning of main", 1L)
        assertEquals(LogLevel.UNKNOWN, line.level)
        assertNull(line.tag)
        assertEquals("--------- beginning of main", line.message)
    }

    @Test
    fun filtersByLevelAndQuery() {
        val lines = listOf(
            LogParser.parse("11-22 17:00:00.000 1 1 V Tag: verbose noise", 1L),
            LogParser.parse("11-22 17:00:01.000 1 1 I Tag: useful information", 2L),
            LogParser.parse("11-22 17:00:02.000 2 2 E Other: fatal timeout", 3L),
        )

        val infoOnly = LogParser.filter(lines, setOf(LogLevel.INFO), "", 10)
        assertEquals(1, infoOnly.size)
        assertEquals("useful information", infoOnly.first().message)

        val query = LogParser.filter(lines, LogLevel.all, "timeout", 10)
        assertEquals(1, query.size)
        assertEquals("Other", query.first().tag)

        val pidQuery = LogParser.filter(lines, LogLevel.all, "2", 10)
        assertTrue(pidQuery.any { it.pid == 2 })
    }

    @Test
    fun limitKeepsNewestLines() {
        val lines = (1..10).map { index ->
            LogParser.parse("11-22 17:00:0$index.000 1 1 I Tag: line $index", index.toLong())
        }
        val filtered = LogParser.filter(lines, LogLevel.all, "", 3)
        assertEquals(3, filtered.size)
        assertEquals(listOf(8L, 9L, 10L), filtered.map { it.id })
    }

    @Test
    fun levelSetParsingFallsBackToAll() {
        assertEquals(LogLevel.all, LogLevel.parseSet(null))
        assertEquals(LogLevel.all, LogLevel.parseSet("bogus"))
        assertEquals(setOf(LogLevel.ERROR, LogLevel.WARN), LogLevel.parseSet("ERROR,WARN"))
    }
}
