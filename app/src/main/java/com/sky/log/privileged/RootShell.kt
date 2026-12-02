package com.sky.log.privileged

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

data class ShellResult(
    val exitCode: Int,
    val output: String,
    val timedOut: Boolean = false,
) {
    val ok: Boolean get() = !timedOut && exitCode == 0
}

object RootShell {

    private val KNOWN_PATHS = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/debug_ramdisk/su",
        "/data/adb/ksu/bin/su",
        "/data/adb/ksu/bin/ksu",
        "/data/adb/ap/bin/su",
        "/data/adb/magisk/su",
    )

    fun findRootBinary(): String? {
        for (path in KNOWN_PATHS) {
            try {
                if (File(path).exists()) return path
            } catch (_: Throwable) {
                // Ignore inaccessible paths and continue.
            }
        }
        // Fall back to PATH. This is intentionally a short, non-interactive command.
        val result = run(listOf("/system/bin/sh", "-c", "command -v su 2>/dev/null"), timeoutMs = 2_500)
        val candidate = result.output.lineSequence().firstOrNull()?.trim().orEmpty()
        if (result.ok && candidate.startsWith("/") && File(candidate).exists()) {
            return candidate
        }
        return null
    }

    suspend fun verify(suPath: String): ShellResult = withContext(Dispatchers.IO) {
        run(listOf(suPath, "-c", "id"), timeoutMs = 15_000)
    }

    suspend fun execute(suPath: String, command: String, timeoutMs: Long = 15_000): ShellResult =
        withContext(Dispatchers.IO) {
            run(listOf(suPath, "-c", command), timeoutMs)
        }

    /**
     * Starts a long-running command. `exec` makes the shell replace itself with logcat,
     * which means destroying the returned Process really kills the log stream.
     */
    fun startLogcat(suPath: String, args: List<String>): Process {
        val command = "exec " + args.joinToString(" ") { quote(it) }
        return ProcessBuilder(suPath, "-c", command)
            .redirectErrorStream(true)
            .start()
    }

    fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun run(command: List<String>, timeoutMs: Long): ShellResult {
        var process: Process? = null
        return try {
            val started = ProcessBuilder(command).redirectErrorStream(true).start()
            process = started
            val output = StringBuilder()
            val reader = Thread {
                try {
                    started.inputStream.bufferedReader(Charsets.UTF_8).use { input ->
                        val buffer = CharArray(4096)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.append(buffer, 0, count)
                        }
                    }
                } catch (_: Throwable) {
                    // The process may have been killed on timeout.
                }
            }
            reader.isDaemon = true
            reader.start()

            val finished = started.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                started.destroyForcibly()
                reader.join(600)
                ShellResult(exitCode = -1, output = output.toString().trim(), timedOut = true)
            } else {
                reader.join(1_200)
                ShellResult(
                    exitCode = try {
                        started.exitValue()
                    } catch (_: Throwable) {
                        -1
                    },
                    output = output.toString().trim(),
                )
            }
        } catch (t: Throwable) {
            ShellResult(exitCode = -1, output = t.message ?: t.javaClass.simpleName)
        } finally {
            try {
                process?.destroy()
            } catch (_: Throwable) {
                // Best effort.
            }
        }
    }
}

object ShellCommand {

    fun pidOf(packageName: String): String =
        "/system/bin/pidof ${safePackage(packageName)} 2>/dev/null"

    fun forceStop(packageName: String): String =
        "/system/bin/am force-stop ${safePackage(packageName)}"

    fun startActivity(component: String): String {
        require(component.matches(Regex("[A-Za-z0-9._\\$]+/[A-Za-z0-9._\\$]+"))) {
            "Invalid activity component"
        }
        return "/system/bin/am start -n ${RootShell.quote(component)}"
    }

    fun isValidPackage(packageName: String): Boolean =
        packageName.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*"))

    fun isValidTag(tag: String): Boolean =
        tag.isBlank() || tag.matches(Regex("[A-Za-z0-9._:\\-/]{1,64}"))

    private fun safePackage(packageName: String): String {
        require(isValidPackage(packageName)) { "Invalid package name" }
        return packageName
    }
}
