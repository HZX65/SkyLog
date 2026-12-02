package com.sky.log.privileged

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellCommandTest {

    @Test
    fun packageValidationAcceptsFrameworkPackages() {
        assertTrue(ShellCommand.isValidPackage("android"))
        assertTrue(ShellCommand.isValidPackage("com.android.systemui"))
        assertTrue(ShellCommand.isValidPackage("com.example.app_2"))
    }

    @Test
    fun packageValidationRejectsShellMetacharacters() {
        assertFalse(ShellCommand.isValidPackage("com.example;rm -rf /"))
        assertFalse(ShellCommand.isValidPackage("com..example"))
        assertFalse(ShellCommand.isValidPackage(""))
        assertFalse(ShellCommand.isValidPackage("com.example app"))
        assertFalse(ShellCommand.isValidPackage("com.example/app"))
    }

    @Test
    fun tagValidationAllowsLogcatTagCharacters() {
        assertTrue(ShellCommand.isValidTag(""))
        assertTrue(ShellCommand.isValidTag("ActivityManager"))
        assertTrue(ShellCommand.isValidTag("com.example:service"))
        assertTrue(ShellCommand.isValidTag("Tag_With.Dots-Dash/Slash"))
        assertFalse(ShellCommand.isValidTag("bad tag"))
        assertFalse(ShellCommand.isValidTag("tag;rm"))
    }
}
