package com.sky.log.privileged

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.sky.log.data.AccessPreference
import com.sky.log.data.AccessSnapshot
import com.sky.log.data.BackendType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import rikka.sui.Sui

/**
 * Owns privileged-access discovery, root escalation and the Shizuku user service.
 *
 * Notes:
 *  - Root detection only looks for a binary. The actual `su` prompt happens when a feature
 *    needs it, or when the user taps "Test root".
 *  - Shizuku, Sui, Shizuku-Next and other compatible managers all use the same Shizuku API,
 *    so there is only one code path for them.
 */
class AccessManager private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val backendMutex = Mutex()

    @Volatile
    private var initialized = false

    @Volatile
    private var shizukuClient: ShizukuUserServiceClient? = null

    private val _state = MutableStateFlow(AccessSnapshot())
    val state: StateFlow<AccessSnapshot> = _state.asStateFlow()

    private val _lastBackend = MutableStateFlow<BackendType?>(null)
    val lastBackend: StateFlow<BackendType?> = _lastBackend.asStateFlow()

    private val _permissionEvents = MutableSharedFlow<Boolean>(extraBufferCapacity = 4)
    val permissionEvents: SharedFlow<Boolean> = _permissionEvents.asSharedFlow()

    fun init() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
            shizukuClient = ShizukuUserServiceClient(appContext)

            try {
                Shizuku.addBinderReceivedListenerSticky { refreshShizuku() }
                Shizuku.addBinderDeadListener { refreshShizuku() }
                Shizuku.addRequestPermissionResultListener { _, grantResult ->
                    refreshShizuku()
                    _permissionEvents.tryEmit(grantResult == PackageManager.PERMISSION_GRANTED)
                }
            } catch (t: Throwable) {
                _state.update { it.copy(error = t.message ?: "Unable to initialise the Shizuku API.") }
            }

            refreshShizuku()
            scope.launch { detectRootBinary() }
        }
    }

    fun onResume() {
        refreshShizuku()
    }

    fun refreshShizuku() {
        if (!initialized) return
        val managers = findManagers()
        val manager = managers.firstOrNull { it.packageName == OFFICIAL_SHIZUKU_PACKAGE }
            ?: managers.firstOrNull()
        val binder = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        val permission = if (binder) {
            try {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            } catch (_: Throwable) {
                false
            }
        } else {
            false
        }
        val version = if (binder) {
            try {
                Shizuku.getVersion()
            } catch (_: Throwable) {
                -1
            }
        } else {
            -1
        }
        val uid = if (binder && permission) {
            try {
                Shizuku.getUid()
            } catch (_: Throwable) {
                -1
            }
        } else {
            -1
        }
        val sui = try {
            Sui.isSui()
        } catch (_: Throwable) {
            false
        }

        val managerVersion = manager?.versionName.orEmpty()
        val isPlus = manager?.packageName == SHIZUKU_PLUS_PACKAGE ||
                managerVersion.contains("plus", ignoreCase = true) ||
                managerVersion.contains("compat", ignoreCase = true)

        _state.update { current ->
            current.copy(
                shizukuInstalled = managers.isNotEmpty(),
                shizukuManagerPackage = manager?.packageName,
                shizukuManagerVersion = manager?.versionName,
                shizukuBinder = binder,
                shizukuPermission = permission,
                shizukuVersion = version,
                shizukuUid = uid,
                isSui = sui,
                isShizukuNext = managerVersion.contains("next", ignoreCase = true),
                isShizukuPlus = isPlus,
                error = null,
            )
        }
    }

    suspend fun verifyRoot(): Result<String> = backendMutex.withLock {
        val binary = _state.value.rootPath ?: findRootBinaryAndPublish()
            ?: return@withLock Result.failure(IllegalStateException("No su binary detected on this device."))
        verifyRootLocked(binary)
    }

    suspend fun ensureBackend(preference: AccessPreference): Result<BackendType> =
        backendMutex.withLock {
            refreshShizuku()
            when (preference) {
                AccessPreference.ROOT -> ensureRootLocked().map { BackendType.ROOT }
                AccessPreference.SHIZUKU -> ensureShizukuLocked().map { BackendType.SHIZUKU }
                AccessPreference.AUTO -> {
                    val snapshot = _state.value
                    if (snapshot.shizukuReady) {
                        val shizuku = ensureShizukuLocked()
                        if (shizuku.isSuccess) return@withLock Result.success(BackendType.SHIZUKU)
                    }

                    val rootBinary = snapshot.rootPath ?: findRootBinaryAndPublish()
                    if (rootBinary != null) {
                        val root = if (snapshot.rootVerified && snapshot.rootPath == rootBinary) {
                            Result.success(snapshot.rootPath)
                        } else {
                            verifyRootLocked()
                        }
                        if (root.isSuccess) return@withLock Result.success(BackendType.ROOT)
                    }

                    if (_state.value.shizukuBinder) {
                        ensureShizukuLocked().map { BackendType.SHIZUKU }
                    } else {
                        Result.failure(
                            IllegalStateException(
                                "No privileged access. Start Shizuku / Sui / Shizuku-Next, or grant root and try again."
                            )
                        )
                    }
                }
            }
        }

    private suspend fun ensureRootLocked(): Result<String> {
        val current = _state.value
        if (current.rootVerified && current.rootPath != null) return Result.success(current.rootPath)
        val binary = current.rootPath ?: findRootBinaryAndPublish()
            ?: return Result.failure(IllegalStateException("No su binary detected on this device."))
        return verifyRootLocked(binary)
    }

    private suspend fun verifyRootLocked(binary: String? = null): Result<String> {
        val path = binary ?: _state.value.rootPath
            ?: return Result.failure(IllegalStateException("No su binary detected on this device."))
        _state.update { it.copy(checkingRoot = true, rootMessage = "Waiting for the root manager…", error = null) }
        val result = RootShell.verify(path)
        return if (result.ok && result.output.contains("uid=0")) {
            _state.update {
                it.copy(
                    rootPath = path,
                    rootVerified = true,
                    checkingRoot = false,
                    rootMessage = "Root verified · uid=0",
                    error = null,
                )
            }
            _lastBackend.value = BackendType.ROOT
            Result.success(path)
        } else {
            val detail = when {
                result.timedOut -> "Root request timed out. Approve the superuser prompt and try again."
                result.output.isBlank() -> "Root access was denied by the superuser manager."
                else -> result.output.lineSequence().take(3).joinToString(" ")
            }
            _state.update {
                it.copy(
                    rootVerified = false,
                    checkingRoot = false,
                    rootMessage = detail,
                    error = detail,
                )
            }
            Result.failure(IllegalStateException(detail))
        }
    }

    private suspend fun ensureShizukuLocked(): Result<Unit> {
        refreshShizuku()
        val snapshot = _state.value
        if (!snapshot.shizukuBinder) {
            return Result.failure(
                IllegalStateException(
                    "Shizuku is not running. Start ${snapshot.activeServiceLabel} (wireless debugging or root), then try again."
                )
            )
        }
        if (!snapshot.shizukuPermission) {
            return Result.failure(
                IllegalStateException("Shizuku permission is not granted. Open Settings → Access and grant it.")
            )
        }
        val client = shizukuClient ?: ShizukuUserServiceClient(appContext).also { shizukuClient = it }
        val connected = client.connect()
        if (connected.isSuccess) {
            _lastBackend.value = BackendType.SHIZUKU
        }
        return connected
    }

    fun requestShizukuPermission(): Result<Unit> {
        refreshShizuku()
        return try {
            if (!Shizuku.pingBinder()) {
                Result.failure(IllegalStateException("Shizuku is not running yet. Start Shizuku, Sui or Shizuku-Next first."))
            } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                Result.success(Unit)
            } else if (Shizuku.shouldShowRequestPermissionRationale()) {
                Result.failure(IllegalStateException("Shizuku permission was permanently denied. Enable SkyLog in the Shizuku app."))
            } else {
                Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
                Result.success(Unit)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun openShizukuManager(): Boolean {
        val packageName = _state.value.shizukuManagerPackage ?: return false
        return try {
            val intent = appContext.packageManager.getLaunchIntentForPackage(packageName)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(intent)
                true
            } else {
                openAppInfo(packageName)
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun openShizukuDownload(): Boolean = try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(intent)
        true
    } catch (_: Throwable) {
        false
    }

    fun openAppInfo(packageName: String): Boolean = try {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(intent)
        true
    } catch (_: Throwable) {
        false
    }

    suspend fun runCommand(backend: BackendType, command: String): ShellResult {
        return when (backend) {
            BackendType.ROOT -> {
                val path = _state.value.rootPath
                    ?: return ShellResult(-1, "Root binary not found.")
                RootShell.execute(path, command)
            }

            BackendType.SHIZUKU -> {
                val client = shizukuClient
                    ?: return ShellResult(-1, "Shizuku user service is not initialised.")
                val connected = client.connect()
                if (connected.isFailure) {
                    return ShellResult(-1, connected.exceptionOrNull()?.message ?: "Shizuku connection failed.")
                }
                client.exec(command)
            }
        }
    }

    suspend fun resolvePid(backend: BackendType, packageName: String): Int? {
        if (!ShellCommand.isValidPackage(packageName)) return null
        val result = runCommand(backend, ShellCommand.pidOf(packageName))
        if (!result.ok) return null
        return result.output.lineSequence()
            .mapNotNull { it.trim().toIntOrNull() }
            .firstOrNull()
    }

    suspend fun startShizukuLog(
        args: List<String>,
        onLines: (List<String>) -> Unit,
        onExit: (Int) -> Unit,
        onError: (String) -> Unit,
    ): Result<Unit> {
        val client = shizukuClient
            ?: return Result.failure(IllegalStateException("Shizuku user service is not initialised."))
        val connected = client.connect()
        if (connected.isFailure) return connected
        return client.startLog(args, onLines, onExit, onError)
    }

    fun stopShizukuLog() {
        shizukuClient?.stopLog()
    }

    /** Drop the privileged user-service process when capture is no longer running. */
    fun disconnectShizuku() {
        shizukuClient?.disconnect()
    }

    fun isShizukuBinderAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun isShizukuServiceAlive(): Boolean =
        shizukuClient?.isServiceAlive() == true

    /** Resolves a PID without triggering a root prompt or a Shizuku permission dialog. */
    suspend fun resolvePidIfReady(packageName: String): Int? = withContext(Dispatchers.IO) {
        val snapshot = _state.value
        when {
            snapshot.shizukuReady -> resolvePid(BackendType.SHIZUKU, packageName)
            snapshot.rootVerified -> resolvePid(BackendType.ROOT, packageName)
            else -> null
        }
    }

    private suspend fun findRootBinaryAndPublish(): String? {
        val path = withContext(Dispatchers.IO) { RootShell.findRootBinary() }
        _state.update { current ->
            if (current.rootVerified) {
                current
            } else {
                current.copy(
                    rootPath = path,
                    rootMessage = when {
                        path != null -> "su binary found · $path"
                        else -> "No su binary detected. Root, KernelSU, APatch and Magisk are supported."
                    },
                )
            }
        }
        return path
    }

    private suspend fun detectRootBinary() {
        val path = withContext(Dispatchers.IO) { RootShell.findRootBinary() }
        _state.update { current ->
            if (current.rootVerified) {
                current
            } else {
                current.copy(
                    rootPath = path,
                    rootMessage = when {
                        path != null -> "su binary found · $path"
                        else -> "No su binary detected. Root, KernelSU, APatch and Magisk are supported."
                    },
                )
            }
        }
    }

    private fun findManagers(): List<ManagerInfo> {
        val found = ArrayList<ManagerInfo>(MANAGER_PACKAGES.size)
        for (pkg in MANAGER_PACKAGES) {
            try {
                val info = appContext.packageManager.getPackageInfo(pkg, 0)
                found.add(ManagerInfo(pkg, info.versionName))
            } catch (_: PackageManager.NameNotFoundException) {
                // Try the next compatible manager package.
            } catch (_: Throwable) {
                // Package visibility can fail on heavily restricted ROMs.
            }
        }
        return found
    }

    private data class ManagerInfo(val packageName: String, val versionName: String?)

    companion object {
        const val SHIZUKU_REQUEST_CODE = 47821

        private const val OFFICIAL_SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val SHIZUKU_PLUS_PACKAGE = "af.shizuku.plus.api"

        private val MANAGER_PACKAGES = listOf(
            OFFICIAL_SHIZUKU_PACKAGE,
            SHIZUKU_PLUS_PACKAGE,
        )

        @Volatile
        private var instance: AccessManager? = null

        fun get(context: Context): AccessManager =
            instance ?: synchronized(this) {
                instance ?: AccessManager(context.applicationContext).also {
                    instance = it
                    it.init()
                }
            }
    }
}
