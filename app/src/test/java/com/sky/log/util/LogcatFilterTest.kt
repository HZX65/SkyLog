package com.sky.log.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogcatFilterTest {

    @Test
    fun parsesNumericAndNamedAppUids() {
        assertEquals(10123, LogcatFilter.parseUidToken("10123"))
        assertEquals(10123, LogcatFilter.parseUidToken("u0_a123"))
        assertEquals(10001, LogcatFilter.parseUidToken("u0_a1"))
        assertEquals(1010123, LogcatFilter.parseUidToken("u10_a123"))
        assertEquals(null, LogcatFilter.parseUidToken("shell"))
        assertEquals(null, LogcatFilter.parseUidToken("bad"))
    }

    @Test
    fun matchesOnlyTheTargetUidAndOptionalTag() {
        val line = "11-22 17:01:23.456  10123  1234  1250 I Network: hello"
        assertTrue(LogcatFilter.matches(line, 10123, ""))
        assertTrue(LogcatFilter.matches(line, 10123, "Network"))
        assertFalse(LogcatFilter.matches(line, 10124, ""))
        assertFalse(LogcatFilter.matches(line, 10123, "Other"))
        assertFalse(LogcatFilter.matches("--------- beginning of main", 10123, ""))
    }

    @Test
    fun includesSystemLifecycleLinesForTheTargetPackage() {
        val death = "11-22 17:01:23.456  1000  900  900 I ActivityManager: Process com.example.app (pid 1234) has died"
        assertTrue(LogcatFilter.matches(death, 10123, null, "", "com.example.app"))
        assertTrue(LogcatFilter.matches(death, 10123, null, "Network", "com.example.app"))
        assertFalse(LogcatFilter.matches(death, 10123, null, "", "com.example.other"))
        assertFalse(
            LogcatFilter.matches(
                "11-22 17:01:23.456  1000  900  900 I ActivityManager: Process com.example.application has died",
                10123,
                null,
                "",
                "com.example.app",
            )
        )
    }

    @Test
    fun supportsPidFilteringForSharedUids() {
        val line = "11-22 17:01:23.456  10123  1234  1250 I Network: hello"
        assertTrue(LogcatFilter.matches(line, null, 1234, "", "com.example.app"))
        assertFalse(LogcatFilter.matches(line, null, 9999, "", "com.example.app"))
    }

    @Test
    fun recognizesUidFormatAndShortNames() {
        assertTrue(LogcatFilter.isUidFormat("11-22 17:01:23.456  10123  1234  1250 I Tag: x"))
        assertTrue(LogcatFilter.isUidFormat("11-22 17:01:23.456  u0_a1  1234  1250 I Tag: x"))
        assertFalse(LogcatFilter.isUidFormat("11-22 17:01:23.456  1234  1250 I Tag: x"))
        assertEquals("u0_a123", LogcatFilter.uidName(10123))
    }
}
