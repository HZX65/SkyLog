package com.sky.log.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogTargetTest {

    @Test
    fun allLogsMode() {
        val target = LogTarget()
        assertTrue(target.isAll)
        assertFalse(target.hasApp)
        assertEquals("ALL", target.modeLabel())
        assertEquals("All logs", target.displayName())
    }

    @Test
    fun appTargetUsesPidMode() {
        val target = LogTarget(packageName = "com.example.app", label = "Example")
        assertTrue(target.hasApp)
        assertEquals("PID", target.modeLabel())
        assertEquals("Example", target.displayName())
    }

    @Test
    fun appWithTagStaysRestrictedToTheApp() {
        val target = LogTarget(packageName = "com.example.app", label = "Example", tag = "Network")
        assertTrue(target.hasApp)
        assertEquals("APP+TAG", target.modeLabel())
        assertEquals("Example", target.displayName())
    }

    @Test
    fun globalTagIsOnlyForTargetsWithoutAnApp() {
        val target = LogTarget(tag = "Network")
        assertFalse(target.hasApp)
        assertEquals("TAG", target.modeLabel())
        assertEquals("Tag: Network", target.displayName())
    }
}
