package com.sky.log.mcp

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

class McpServerService : Service() {

    private var server: McpHttpServer? = null
    private var notificationManager: NotificationManager? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                McpSettingsRepository.get(this).setEnabled(false)
                stopServer()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START, ACTION_RESTART -> {
                startForegroundSafely()
                if (McpRuntime.state.value.error != null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startServer()
                return START_STICKY
            }

            else -> {
                val settings = McpSettingsRepository.get(this).settings.value
                if (!settings.enabled) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundSafely()
                if (McpRuntime.state.value.error != null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startServer()
                return START_STICKY
            }
        }
    }

    private fun startServer() {
        stopServer()
        val settings = McpSettingsRepository.get(this).settings.value
        if (!settings.enabled || !settings.networkConsent) {
            stopSelf()
            return
        }
        if (settings.token.length < 16) {
            fail("MCP token is missing or too short.")
            return
        }
        if (settings.port !in McpSettingsRepository.MIN_PORT..McpSettingsRepository.MAX_PORT) {
            fail("Invalid MCP port.")
            return
        }

        val httpServer = McpHttpServer(this, settings.mode.bindHost, settings.port)
        return try {
            httpServer.start(5_000, true)
            server = httpServer
            acquireWakeLock()
            McpRuntime.set(
                McpRuntimeState(
                    running = true,
                    mode = settings.mode,
                    port = settings.port,
                    error = null,
                    startedAt = System.currentTimeMillis(),
                )
            )
            updateNotification(settings.mode, settings.port)
        } catch (t: Throwable) {
            try {
                httpServer.stop()
            } catch (_: Throwable) {
                // Best effort.
            }
            fail("Unable to start SkyLogMCP on port ${settings.port}: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun stopServer() {
        try {
            server?.stop()
        } catch (_: Throwable) {
            // Best effort.
        }
        server = null
        releaseWakeLock()
    }

    private fun fail(message: String) {
        stopServer()
        McpRuntime.failed(message)
        try {
            notificationManager?.notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_skylog)
                    .setContentTitle("SkyLogMCP error")
                    .setContentText(message)
                    .setSilent(true)
                    .setOnlyAlertOnce(true)
                    .setCategory(NotificationCompat.CATEGORY_SERVICE)
                    .build(),
            )
        } catch (_: Throwable) {
            // Notification permission can be denied.
        }
        stopSelf()
    }

    private fun startForegroundSafely() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(McpMode.LOCAL, McpSettingsRepository.DEFAULT_PORT),
                type,
            )
        } catch (t: Throwable) {
            fail("Unable to start the MCP foreground service: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun updateNotification(mode: McpMode, port: Int) {
        try {
            notificationManager?.notify(NOTIFICATION_ID, buildNotification(mode, port))
        } catch (_: Throwable) {
            // Ignore notification failures.
        }
    }

    private fun buildNotification(mode: McpMode, port: Int): Notification {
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
            Intent(this, McpServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val host = if (mode == McpMode.LOCAL) "127.0.0.1" else "all interfaces"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_skylog)
            .setContentTitle("SkyLogMCP")
            .setContentText("${mode.label} · http · $host:$port")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop MCP", stopIntent)
            .build()
    }

    private fun createChannel() {
        val manager = notificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "SkyLogMCP server",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Optional local/remote MCP automation server"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        manager.createNotificationChannel(channel)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val powerManager = getSystemService(PowerManager::class.java)
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "SkyLog::McpServer",
            ).apply {
                setReferenceCounted(false)
                acquire(4 * 60 * 60 * 1000L)
            }
        } catch (_: Throwable) {
            // The server can still run without a wake lock.
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.takeIf { it.isHeld }?.release()
        } catch (_: Throwable) {
            // Best effort.
        }
        wakeLock = null
    }

    override fun onDestroy() {
        stopServer()
        val current = McpRuntime.state.value
        McpRuntime.set(
            McpRuntimeState(
                running = false,
                mode = current.mode,
                port = current.port,
                error = current.error,
            )
        )
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.sky.log.mcp.START"
        const val ACTION_STOP = "com.sky.log.mcp.STOP"
        const val ACTION_RESTART = "com.sky.log.mcp.RESTART"

        private const val CHANNEL_ID = "skylog_mcp"
        private const val NOTIFICATION_ID = 4210
    }
}
