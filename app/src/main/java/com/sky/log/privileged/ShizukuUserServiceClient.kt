package com.sky.log.privileged

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.RemoteException
import com.sky.log.BuildConfig
import com.sky.log.ipc.ISkyLogCallback
import com.sky.log.ipc.ISkyLogService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/**
 * Client for the AIDL service that Shizuku/Sui runs with shell or root identity.
 *
 * Shizuku 13 removed the old `newProcess` helper, so SkyLog uses the officially supported
 * UserService path. The same binder is reused for log streaming and short commands.
 */
class ShizukuUserServiceClient(context: Context) {

    private val appContext = context.applicationContext
    private val connectMutex = Mutex()
    private val commandMutex = Mutex()

    @Volatile
    private var service: ISkyLogService? = null

    @Volatile
    private var connection: ServiceConnection? = null

    private val args = Shizuku.UserServiceArgs(
        ComponentName(appContext.packageName, SkyLogUserService::class.java.name)
    )
        .daemon(false)
        .processNameSuffix("svc")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)
        .tag("skylog-svc")

    suspend fun connect(): Result<Unit> = connectMutex.withLock {
        service?.let { current ->
            if (current.asBinder().isBinderAlive) return@withLock Result.success(Unit)
            service = null
        }

        if (!safePing()) {
            return@withLock Result.failure(
                IllegalStateException("Shizuku service is not running. Start Shizuku, Sui or Shizuku-Next first.")
            )
        }
        if (safePermission() != PackageManager.PERMISSION_GRANTED) {
            return@withLock Result.failure(
                IllegalStateException("Shizuku permission is not granted. Open Settings → Access and grant it.")
            )
        }
        if (safeVersion() < 10) {
            return@withLock Result.failure(
                IllegalStateException("Shizuku API 10 or newer is required.")
            )
        }

        val deferred = CompletableDeferred<Result<Unit>>()
        val newConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (binder == null || !binder.pingBinder()) {
                    deferred.complete(Result.failure(IllegalStateException("Shizuku returned an invalid service binder.")))
                    return
                }
                val remote = ISkyLogService.Stub.asInterface(binder)
                service = remote
                deferred.complete(Result.success(Unit))
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
                if (!deferred.isCompleted) {
                    deferred.complete(Result.failure(IllegalStateException("The Shizuku user service disconnected.")))
                }
            }
        }
        connection = newConnection

        return@withLock try {
            Shizuku.bindUserService(args, newConnection)
            withTimeoutOrNull(20_000) { deferred.await() }
                ?: Result.failure(IllegalStateException("Timed out while starting the Shizuku user service."))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun startLog(argsList: List<String>, onLines: (List<String>) -> Unit, onExit: (Int) -> Unit, onError: (String) -> Unit): Result<Unit> {
        val remote = service ?: return Result.failure(IllegalStateException("Shizuku user service is not connected."))
        return try {
            val callback = object : ISkyLogCallback.Stub() {
                override fun onLines(lines: String?) {
                    if (!lines.isNullOrEmpty()) {
                        onLines(lines.split('\n'))
                    }
                }

                override fun onError(message: String?) {
                    onError(message ?: "Unknown log stream error")
                }

                override fun onExit(exitCode: Int) {
                    onExit(exitCode)
                }
            }
            remote.startLog(argsList.toTypedArray(), callback)
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun stopLog() {
        val remote = service ?: return
        try {
            remote.stopLog()
        } catch (_: Throwable) {
            // The service may already be gone.
        }
    }

    suspend fun exec(command: String): ShellResult = commandMutex.withLock {
        withContext(Dispatchers.IO) {
            val remote = service ?: run {
                val connected = connect()
                connected.getOrNull()
                service
            } ?: return@withContext ShellResult(-1, "Shizuku user service is not connected.")

            try {
                val raw = remote.exec(command)
                parseExecResult(raw)
            } catch (t: Throwable) {
                ShellResult(-1, t.message ?: t.javaClass.simpleName)
            }
        }
    }

    suspend fun pidOf(packageName: String): Int? {
        val result = exec(ShellCommand.pidOf(packageName))
        if (!result.ok) return null
        return result.output.lineSequence()
            .mapNotNull { it.trim().toIntOrNull() }
            .firstOrNull()
    }

    fun isServiceAlive(): Boolean = try {
        service?.asBinder()?.isBinderAlive == true
    } catch (_: Throwable) {
        false
    }

    fun disconnect() {
        val currentConnection = connection
        connection = null
        service = null
        if (currentConnection != null) {
            try {
                Shizuku.unbindUserService(args, currentConnection, true)
            } catch (_: Throwable) {
                // The service may already be gone.
            }
        }
    }

    fun invalidate() {
        service = null
    }

    private fun parseExecResult(raw: String?): ShellResult {
        if (raw == null) return ShellResult(-1, "No response from Shizuku user service.")
        if (raw.startsWith(TIMEOUT)) return ShellResult(-1, raw.removePrefix(TIMEOUT).trim(), timedOut = true)
        if (!raw.startsWith(EXIT_PREFIX)) return ShellResult(-1, raw)
        val newline = raw.indexOf('\n')
        val code = if (newline >= 0) {
            raw.substring(EXIT_PREFIX.length, newline).toIntOrNull()
        } else {
            raw.removePrefix(EXIT_PREFIX).toIntOrNull()
        } ?: -1
        val output = if (newline >= 0) raw.substring(newline + 1).trimEnd() else ""
        return ShellResult(code, output)
    }

    private fun safePing(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    private fun safePermission(): Int = try {
        Shizuku.checkSelfPermission()
    } catch (_: Throwable) {
        PackageManager.PERMISSION_DENIED
    }

    private fun safeVersion(): Int = try {
        Shizuku.getVersion()
    } catch (_: Throwable) {
        -1
    }

    companion object {
        const val EXIT_PREFIX = "__SKYLOG_EXIT__:"
        const val TIMEOUT = "__SKYLOG_TIMEOUT__"
    }
}
