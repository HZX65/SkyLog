package com.sky.log.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.sky.log.MainActivity
import com.sky.log.R
import com.sky.log.data.BackendType
import com.sky.log.data.CapturePhase
import com.sky.log.data.CaptureRepository
import com.sky.log.data.CaptureState
import com.sky.log.data.LogRepository
import com.sky.log.data.LogTarget
import com.sky.log.data.SettingsRepository
import com.sky.log.data.TargetStore
import com.sky.log.privileged.AccessManager
import com.sky.log.privileged.RootShell
import com.sky.log.privileged.ShellResult
import com.sky.log.util.LogcatFilter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground owner of the live logcat process. Keeping the process outside the UI means
 * capture survives tab switches, activity recreation and the app being backgrounded.
 */
class LogCaptureService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var captureJob: Job? = null
    private var generation = 0
    private var activeProcess: Process? = null
    private var activeBackend: BackendType? = null
    private var currentTarget: LogTarget = LogTarget()
    private var notificationManager: NotificationManager? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var uidProbeRoot: Boolean? = null
    @Volatile private var uidProbeShizuku: Boolean? = null

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        LogRepository.setMaxLines(SettingsRepository.get(this).settings.value.bufferSize)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                TargetStore.get(this).setCaptureActive(false)
                stopCapture()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_REFRESH_NOTIFICATION -> {
                val state = CaptureRepository.state.value
                if (!state.isActive) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val target = state.target ?: currentTarget
                val text = when (state.phase) {
                    CapturePhase.RUNNING -> buildString {
                        append(state.backend?.label ?: "Privileged")
                        if (state.pid != null) {
                            append(" · PID ").append(state.pid)
                        } else {
                            state.uid?.let { append(" · UID ").append(it) }
                        }
                        append(" · streaming")
                    }
                    CapturePhase.WAITING -> "Waiting for the app process…"
                    else -> "Preparing capture…"
                }
                updateNotification(buildNotification(target, text, true))
                return START_STICKY
            }

            ACTION_START -> {
                val packageName = intent.getStringExtra(EXTRA_PACKAGE)
                val label = intent.getStringExtra(EXTRA_LABEL)
                val tag = intent.getStringExtra(EXTRA_TAG).orEmpty().trim()
                val target = LogTarget(packageName = packageName, label = label, tag = tag)

                TargetStore.get(this).setTarget(packageName, label, tag)
                TargetStore.get(this).setCaptureActive(true)
                LogRepository.clear()
                CaptureRepository.set(CaptureState(phase = CapturePhase.STARTING, target = target))
                startForegroundSafely(buildNotification(target, "Preparing privileged access…", true))
                if (CaptureRepository.state.value.phase == CapturePhase.ERROR) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startCapture(target)
                return START_STICKY
            }

            else -> {
                // START_STICKY restart after process death.
                val store = TargetStore.get(this)
                if (!store.isCaptureActive()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val target = store.target.value
                startForegroundSafely(buildNotification(target, "Restoring capture…", true))
                startCapture(target)
                return START_STICKY
            }
        }
    }

    private fun startCapture(target: LogTarget) {
        currentTarget = target
        val oldJob = captureJob
        val myGeneration = ++generation
        stopBackend()
        captureJob = scope.launch {
            withTimeoutOrNull(4_000) { oldJob?.cancelAndJoin() }
            if (myGeneration != generation) return@launch
            LogRepository.clear()
            runCapture(target, myGeneration)
        }
    }

    private suspend fun runCapture(target: LogTarget, myGeneration: Int) {
        val accessManager = AccessManager.get(this)
        val settings = SettingsRepository.get(this).settings.value
        val backend = accessManager.ensureBackend(settings.accessPreference).getOrElse { error ->
            if (myGeneration == generation) {
                fail(target, error.message ?: "Privileged access is unavailable.")
            }
            return
        }

        if (myGeneration != generation) return
        activeBackend = backend

        val identity = target.packageName?.let { resolveAppIdentity(it) }
        val privateCandidate = target.hasApp &&
                settings.privateLogcat &&
                identity != null

        CaptureRepository.update {
            it.copy(
                phase = CapturePhase.STARTING,
                target = target,
                backend = backend,
                uid = identity?.uid,
                message = if (privateCandidate) "Preparing private log filter…" else null,
            )
        }

        val privateSupported = privateCandidate && probeUidFormat(backend)
        val uidMode = privateSupported && identity?.exclusive == true

        var consecutiveFailures = 0
        while (scope.isActive && myGeneration == generation) {
            val pid = if (target.hasApp && !uidMode) {
                val packageName = target.packageName
                if (packageName == null) null else resolvePid(backend, packageName)
            } else {
                null
            }

            if (!uidMode && target.hasApp && pid == null) {
                CaptureRepository.update {
                    it.copy(
                        phase = CapturePhase.WAITING,
                        target = target,
                        backend = backend,
                        pid = null,
                        uid = identity?.uid,
                        message = "Waiting for ${target.displayName()} to start…",
                        startedAt = if (it.startedAt == 0L) System.currentTimeMillis() else it.startedAt,
                    )
                }
                releaseWakeLock()
                updateNotification(buildNotification(target, "Waiting for the app process…", true))
                delay(if (backend == BackendType.ROOT) 4_000 else 1_800)
                continue
            }

            if (myGeneration != generation) return
            acquireWakeLock()
            CaptureRepository.update {
                it.copy(
                    phase = CapturePhase.RUNNING,
                    target = target,
                    backend = backend,
                    pid = pid,
                    uid = identity?.uid,
                    message = null,
                    startedAt = if (it.startedAt == 0L) System.currentTimeMillis() else it.startedAt,
                )
            }
            updateNotification(
                buildNotification(
                    target,
                    buildString {
                        append(backend.label)
                        if (pid != null) {
                            append(" · PID ").append(pid)
                        } else {
                            identity?.uid?.let { append(" · UID ").append(it) }
                        }
                        append(" · streaming")
                    },
                    true,
                )
            )

            val args = if (privateSupported) buildPrivateLogcatArgs() else buildLogcatArgs(target, pid)
            val lineFilter: ((String) -> Boolean)? = when {
                uidMode -> {
                    val uid = identity.uid
                    val tag = target.tag
                    val packageName = target.packageName
                    { line: String -> LogcatFilter.matches(line, uid, null, tag, packageName) }
                }
                privateSupported && pid != null -> {
                    val tag = target.tag
                    val packageName = target.packageName
                    { line: String -> LogcatFilter.matches(line, null, pid, tag, packageName) }
                }
                else -> null
            }
            val pidChanged = AtomicBoolean(false)
            val abortStream = CompletableDeferred<Unit>()
            val pidMonitor = if (!uidMode && target.hasApp && pid != null) {
                val packageName = target.packageName
                CoroutineScope(currentCoroutineContext()).launch {
                    val interval = if (backend == BackendType.ROOT) 4_000L else 2_500L
                    while (isActive) {
                        delay(interval)
                        if (myGeneration != generation) break
                        val latest = if (packageName == null) null else resolvePid(backend, packageName)
                        if (myGeneration != generation) break
                        if (latest != pid) {
                            pidChanged.set(true)
                            try {
                                activeProcess?.destroy()
                            } catch (_: Throwable) {
                                // Best effort.
                            }
                            AccessManager.get(this@LogCaptureService).stopShizukuLog()
                            if (!abortStream.isCompleted) abortStream.complete(Unit)
                            break
                        }
                    }
                }
            } else {
                null
            }

            val result = stream(backend, args, myGeneration, abortStream, lineFilter)
            pidMonitor?.cancelAndJoin()
            if (myGeneration != generation) return

            if (pidChanged.get()) {
                // The app restarted (or exited). Re-resolve the PID and attach again.
                CaptureRepository.update {
                    it.copy(
                        phase = CapturePhase.WAITING,
                        pid = null,
                        message = "App process changed, reconnecting…",
                    )
                }
                releaseWakeLock()
                updateNotification(buildNotification(target, "App restarted, reconnecting…", true))
                delay(400)
                continue
            }

            releaseWakeLock()
            if (result.exitCode == 0) {
                consecutiveFailures = 0
            } else {
                consecutiveFailures++
            }
            if (consecutiveFailures >= 5) {
                fail(target, result.error ?: "logcat keeps exiting. Check the selected access method.")
                return
            }

            if (!target.hasApp) {
                CaptureRepository.update {
                    it.copy(
                        phase = CapturePhase.WAITING,
                        message = "Log stream ended, reconnecting…",
                    )
                }
                updateNotification(buildNotification(target, "Reconnecting…", true))
                delay(1_200)
            } else {
                delay(600)
            }
        }
    }

    private data class AppIdentity(val uid: Int, val exclusive: Boolean)

    private fun resolveAppIdentity(packageName: String): AppIdentity? = try {
        val info = packageManager.getApplicationInfo(packageName, 0)
        val uid = info.uid
        val packages = packageManager.getPackagesForUid(uid)
        AppIdentity(uid, packages != null && packages.size == 1)
    } catch (_: Throwable) {
        null
    }

    private suspend fun probeUidFormat(backend: BackendType): Boolean {
        when (backend) {
            BackendType.ROOT -> uidProbeRoot?.let { return it }
            BackendType.SHIZUKU -> uidProbeShizuku?.let { return it }
        }
        val command = "/system/bin/logcat -t 12 -v threadtime,uid 2>/dev/null"
        val result = when (backend) {
            BackendType.ROOT -> {
                val path = AccessManager.get(this).state.value.rootPath
                if (path == null) ShellResult(-1, "Root binary not found.") else RootShell.execute(path, command, 8_000)
            }
            BackendType.SHIZUKU -> AccessManager.get(this).runCommand(BackendType.SHIZUKU, command)
        }
        val supported = result.ok &&
                result.output.lineSequence().any { LogcatFilter.isUidFormat(it) }
        // Cache only a positive result: a device with an empty log buffer can
        // legitimately return nothing once and should be retried next time.
        if (supported) {
            when (backend) {
                BackendType.ROOT -> uidProbeRoot = true
                BackendType.SHIZUKU -> uidProbeShizuku = true
            }
        }
        return supported
    }

    private suspend fun resolvePid(backend: BackendType, packageName: String): Int? {
        return try {
            AccessManager.get(this).resolvePid(backend, packageName)
        } catch (_: Throwable) {
            null
        }
    }

    private data class StreamResult(val exitCode: Int, val error: String? = null)

    private suspend fun stream(
        backend: BackendType,
        args: List<String>,
        myGeneration: Int,
        abortSignal: CompletableDeferred<Unit>,
        lineFilter: ((String) -> Boolean)?,
    ): StreamResult = withContext(Dispatchers.IO) {
        when (backend) {
            BackendType.ROOT -> streamWithRoot(args, myGeneration, abortSignal, lineFilter)
            BackendType.SHIZUKU -> streamWithShizuku(args, myGeneration, abortSignal, lineFilter)
        }
    }

    private fun streamWithRoot(
        args: List<String>,
        myGeneration: Int,
        abortSignal: CompletableDeferred<Unit>,
        lineFilter: ((String) -> Boolean)?,
    ): StreamResult {
        val path = AccessManager.get(this).state.value.rootPath
            ?: return StreamResult(-1, "Root binary not found.")
        var process: Process? = null
        return try {
            process = RootShell.startLogcat(path, args)
            activeProcess = process
            if (abortSignal.isCompleted) {
                process.destroy()
            }
            readStream(process, myGeneration, abortSignal, lineFilter)
            val code = process.waitFor()
            StreamResult(code)
        } catch (t: Throwable) {
            StreamResult(-1, t.message ?: "Unable to read the root log stream.")
        } finally {
            try {
                process?.destroy()
            } catch (_: Throwable) {
                // Best effort.
            }
            activeProcess = null
        }
    }

    private fun readStream(
        process: Process,
        myGeneration: Int,
        abortSignal: CompletableDeferred<Unit>,
        lineFilter: ((String) -> Boolean)?,
    ) {
        try {
            process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val batch = ArrayList<String>(96)
                while (myGeneration == generation && !abortSignal.isCompleted) {
                    val line = reader.readLine() ?: break
                    if (lineFilter == null || lineFilter(line)) {
                        batch.add(line)
                    }
                    if (batch.size >= 96) {
                        LogRepository.appendRawBatch(batch)
                        batch.clear()
                    }
                }
                if (batch.isNotEmpty()) LogRepository.appendRawBatch(batch)
            }
        } catch (_: IOException) {
            // Process destroyed on stop.
        } catch (_: Throwable) {
            // Ignore malformed stream errors; the loop above decides whether to reconnect.
        }
    }

    private suspend fun streamWithShizuku(
        args: List<String>,
        myGeneration: Int,
        abortSignal: CompletableDeferred<Unit>,
        lineFilter: ((String) -> Boolean)?,
    ): StreamResult {
        val exit = CompletableDeferred<Int>()
        var errorMessage: String? = null

        abortSignal.invokeOnCompletion {
            if (!exit.isCompleted) exit.complete(-2)
        }

        val result = AccessManager.get(this).startShizukuLog(
            args = args,
            onLines = { lines ->
                if (myGeneration == generation) {
                    val filtered = if (lineFilter == null) lines else lines.filter(lineFilter)
                    if (filtered.isNotEmpty()) LogRepository.appendRawBatch(filtered)
                }
            },
            onExit = { code -> if (!exit.isCompleted) exit.complete(code) },
            onError = { message ->
                errorMessage = message
                if (!exit.isCompleted) exit.complete(-1)
            },
        )
        if (result.isFailure) {
            return StreamResult(-1, result.exceptionOrNull()?.message ?: "Unable to start the Shizuku log stream.")
        }

        // Binder death does not always deliver an exit callback. A lightweight watchdog
        // prevents a dead Shizuku service from leaving the capture in a zombie state.
        val watchdog = CoroutineScope(currentCoroutineContext()).launch {
            while (isActive && !exit.isCompleted) {
                delay(3_000)
                val access = AccessManager.get(this@LogCaptureService)
                if (!access.isShizukuBinderAlive() || !access.isShizukuServiceAlive()) {
                    errorMessage = "The Shizuku service disconnected."
                    if (!exit.isCompleted) exit.complete(-1)
                    break
                }
            }
        }

        val code = try {
            exit.await()
        } finally {
            watchdog.cancel()
            // A superseded stream must not stop the replacement stream.
            if (myGeneration == generation) {
                AccessManager.get(this).stopShizukuLog()
            }
        }
        return StreamResult(code, errorMessage)
    }

    private fun buildPrivateLogcatArgs(): List<String> = listOf(
        "/system/bin/logcat",
        "-b",
        "main,crash,system",
        "-v",
        "threadtime,uid",
        "-T",
        "1",
    )

    private fun buildLogcatArgs(target: LogTarget, pid: Int?): List<String> {
        val args = mutableListOf("/system/bin/logcat", "-v", "threadtime", "-T", "1")
        // An app target is always restricted to that app process. The optional TAG
        // narrows the same process further; it is never a global tag.
        if (pid != null) {
            args.add("--pid=$pid")
        }
        if (target.tag.isNotBlank()) {
            args.add("-s")
            args.add(target.tag)
        }
        return args
    }

    private fun fail(target: LogTarget, message: String) {
        CaptureRepository.set(
            CaptureState(
                phase = CapturePhase.ERROR,
                target = target,
                backend = activeBackend,
                message = message,
            )
        )
        TargetStore.get(this).setCaptureActive(false)
        try {
            notificationManager?.notify(
                NOTIFICATION_ID,
                buildNotification(target, message, false),
            )
        } catch (_: Throwable) {
            // Notification permission can be denied.
        }
        stopSelf()
    }

    private fun stopCapture() {
        generation++
        captureJob?.cancel()
        captureJob = null
        stopBackend()
        releaseWakeLock()
        TargetStore.get(this).setCaptureActive(false)
        CaptureRepository.idle()
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val powerManager = getSystemService(PowerManager::class.java)
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "SkyLog::LogCapture",
            ).apply {
                setReferenceCounted(false)
                // Capture sessions are user-visible and explicitly stopped. The timeout is
                // a safety net for an unexpected process death; normal sessions are far shorter.
                acquire(4 * 60 * 60 * 1000L)
            }
        } catch (_: Throwable) {
            // A missing wake lock must not prevent capture.
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.takeIf { it.isHeld }?.release(250)
        } catch (_: Throwable) {
            // Best effort.
        }
        wakeLock = null
    }

    private fun stopBackend() {
        try {
            activeProcess?.destroy()
        } catch (_: Throwable) {
            // Best effort.
        }
        activeProcess = null
        AccessManager.get(this).stopShizukuLog()
        activeBackend = null
    }

    private fun startForegroundSafely(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (t: Throwable) {
            CaptureRepository.set(
                CaptureState(
                    phase = CapturePhase.ERROR,
                    target = currentTarget,
                    message = "Unable to start the foreground log service: ${t.message ?: t.javaClass.simpleName}",
                )
            )
            stopSelf()
        }
    }

    private fun updateNotification(notification: Notification) {
        try {
            notificationManager?.notify(NOTIFICATION_ID, notification)
        } catch (_: Throwable) {
            // Ignore notification failures.
        }
    }

    private fun buildNotification(target: LogTarget, text: String, ongoing: Boolean): Notification {
        val stealth = SettingsRepository.get(this).settings.value.stealthMode
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, LogCaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_skylog)
            .setContentTitle(if (stealth) "Background service" else target.displayName())
            .setContentText(if (stealth) "Active" else text)
            .setSubText(if (stealth) null else "SkyLog · ${target.modeLabel()}")
            .setContentIntent(openIntent)
            .setOngoing(ongoing)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setShowWhen(!stealth)
            .setVisibility(
                if (stealth) NotificationCompat.VISIBILITY_SECRET
                else NotificationCompat.VISIBILITY_PUBLIC
            )
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun createChannel() {
        val manager = notificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Background service",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps SkyLog log capture running. Details are hidden in Stealth mode."
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        manager.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        generation++
        captureJob?.cancel()
        stopBackend()
        AccessManager.get(this).disconnectShizuku()
        releaseWakeLock()
        if (CaptureRepository.state.value.phase != CapturePhase.ERROR) {
            CaptureRepository.idle()
        }
        TargetStore.get(this).setCaptureActive(false)
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.sky.log.action.START_CAPTURE"
        const val ACTION_STOP = "com.sky.log.action.STOP_CAPTURE"
        const val ACTION_REFRESH_NOTIFICATION = "com.sky.log.action.REFRESH_NOTIFICATION"
        const val EXTRA_PACKAGE = "extra_package"
        const val EXTRA_LABEL = "extra_label"
        const val EXTRA_TAG = "extra_tag"

        private const val CHANNEL_ID = "skylog_capture"
        private const val NOTIFICATION_ID = 4101
    }
}
