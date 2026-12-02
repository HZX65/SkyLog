package com.sky.log.privileged

import android.os.RemoteException
import androidx.annotation.Keep
import com.sky.log.ipc.ISkyLogCallback
import com.sky.log.ipc.ISkyLogService
import java.util.concurrent.TimeUnit

/**
 * Runs inside a Shizuku/Sui user-service process (shell or root UID).
 * It is intentionally dependency free: no Context, no coroutines, no Android services.
 */
@Keep
class SkyLogUserService : ISkyLogService.Stub() {

    private val lock = Any()
    private var process: Process? = null
    private var readerThread: Thread? = null
    private var generation = 0

    override fun startLog(command: Array<out String>?, callback: ISkyLogCallback?) {
        if (command.isNullOrEmpty()) {
            safeError(callback, "Empty log command")
            return
        }

        val currentGeneration: Int
        synchronized(lock) {
            stopInternalLocked()
            currentGeneration = ++generation
            val started = try {
                ProcessBuilder(*command)
                    .redirectErrorStream(true)
                    .start()
            } catch (t: Throwable) {
                safeError(callback, t.message ?: "Unable to start logcat: ${t.javaClass.simpleName}")
                return
            }
            process = started
            readerThread = Thread({ readLoop(started, callback, currentGeneration) }, "skylog-logcat").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun readLoop(process: Process, callback: ISkyLogCallback?, generationAtStart: Int) {
        val batch = StringBuilder(16 * 1024)
        var lastFlush = System.nanoTime()
        var lineCount = 0
        try {
            process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (generationAtStart != generation) return
                    batch.append(line).append('\n')
                    lineCount++
                    val now = System.nanoTime()
                    if (lineCount >= 48 || now - lastFlush >= 80_000_000L || batch.length >= 48 * 1024) {
                        flush(callback, batch)
                        lineCount = 0
                        lastFlush = now
                    }
                }
            }
        } catch (t: Throwable) {
            if (generationAtStart == generation) {
                safeError(callback, t.message ?: "Log stream ended: ${t.javaClass.simpleName}")
            }
        } finally {
            if (generationAtStart == generation) {
                flush(callback, batch)
            }
            val code = try {
                process.waitFor(700, TimeUnit.MILLISECONDS)
                if (process.isAlive) {
                    process.destroy()
                    0
                } else {
                    process.exitValue()
                }
            } catch (_: Throwable) {
                -1
            }
            if (generationAtStart == generation) {
                try {
                    callback?.onExit(code)
                } catch (_: Throwable) {
                    // Client is gone.
                }
            }
        }
    }

    private fun flush(callback: ISkyLogCallback?, batch: StringBuilder) {
        if (batch.isEmpty()) return
        val payload = batch.toString()
        batch.setLength(0)
        try {
            callback?.onLines(payload)
        } catch (_: RemoteException) {
            // The app process died; stop reading the stream.
            synchronized(lock) { stopInternalLocked() }
        } catch (_: Throwable) {
            // Binder is unavailable; stop reading.
            synchronized(lock) { stopInternalLocked() }
        }
    }

    override fun stopLog() {
        synchronized(lock) {
            stopInternalLocked()
        }
    }

    private fun stopInternalLocked() {
        generation++
        readerThread = null
        val current = process
        process = null
        try {
            current?.destroy()
        } catch (_: Throwable) {
            // Best effort.
        }
    }

    override fun exec(command: String?): String {
        if (command.isNullOrBlank()) return "${ShizukuUserServiceClient.EXIT_PREFIX}1\nEmpty command"
        var current: Process? = null
        return try {
            val builder = ProcessBuilder("/system/bin/sh", "-c", command)
                .redirectErrorStream(true)
            // Shizuku user-service processes are not normal app processes; make sure
            // framework shell tools such as `am` get the environment they expect.
            builder.environment().apply {
                put("ANDROID_DATA", "/data")
                put("ANDROID_ROOT", "/system")
                put("PATH", "/system/bin:/system/xbin:/sbin:/vendor/bin:/data/adb/ksu/bin:/data/adb/ap/bin")
            }
            val started = builder.start()
            current = started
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
                    // Process killed on timeout.
                }
            }
            reader.isDaemon = true
            reader.start()

            val finished = started.waitFor(15, TimeUnit.SECONDS)
            if (!finished) {
                started.destroyForcibly()
                reader.join(500)
                return "${ShizukuUserServiceClient.TIMEOUT}\n${output.toString().trim()}"
            }
            reader.join(1_000)
            "${ShizukuUserServiceClient.EXIT_PREFIX}${started.exitValue()}\n${output.toString().trimEnd()}"
        } catch (t: Throwable) {
            "${ShizukuUserServiceClient.EXIT_PREFIX}1\n${t.message ?: t.javaClass.simpleName}"
        } finally {
            try {
                current?.destroy()
            } catch (_: Throwable) {
                // Best effort.
            }
        }
    }

    override fun getServerUid(): Int = android.os.Process.myUid()

    override fun destroy() {
        synchronized(lock) { stopInternalLocked() }
        System.exit(0)
    }

    private fun safeError(callback: ISkyLogCallback?, message: String) {
        try {
            callback?.onError(message)
        } catch (_: Throwable) {
            // Client is gone.
        }
    }
}
