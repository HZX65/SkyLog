package com.sky.log.http

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.sky.log.MainActivity
import com.sky.log.R
import com.sky.log.data.AccessPreference
import com.sky.log.data.HttpRepository
import com.sky.log.data.TargetStore
import com.sky.log.privileged.AccessManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground owner for the independent traffic capture. It tries the Root relay first and
 * falls back to SkyVpnService when Root or iptables is unavailable. It is not tied to
 * LogCaptureService: traffic can run alone, logs can run alone, or both can run together.
 */
class RootTrafficService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var interceptor: RootHttpInterceptor? = null
    private var startJob: Job? = null
    private var generation = 0
    private var currentPackage: String? = null
    @Volatile private var handedOffToVpn = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTraffic()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val packageName = intent.getStringExtra(EXTRA_PACKAGE)
                    ?: TargetStore.get(this).activeTrafficPackage()
                if (packageName.isNullOrBlank()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundSafely()
                startTraffic(packageName)
                return START_STICKY
            }

            else -> {
                val packageName = TargetStore.get(this).activeTrafficPackage()
                if (packageName.isNullOrBlank()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundSafely()
                startTraffic(packageName)
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        generation++
        startJob = null
        interceptor?.stop()
        interceptor = null
        if (!handedOffToVpn) HttpRepository.markStopped()
        scope.cancel()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
            // Best effort.
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null

    private fun startTraffic(packageName: String) {
        if (currentPackage == packageName && interceptor != null) return
        stopTraffic()
        currentPackage = packageName
        handedOffToVpn = false
        TargetStore.get(this).setActiveTraffic(packageName)
        val myGeneration = ++generation
        startJob = scope.launch {
            val access = AccessManager.get(this@RootTrafficService)
            val snapshot = access.state.value
            val root = if (snapshot.rootDetected || snapshot.rootVerified || snapshot.isSui) {
                access.ensureBackend(AccessPreference.ROOT)
            } else {
                Result.failure(IllegalStateException("Root not detected."))
            }
            if (myGeneration != generation) return@launch

            if (root.isSuccess) {
                val uid = try {
                    packageManager.getApplicationInfo(packageName, 0).uid
                } catch (_: Throwable) {
                    null
                }
                if (uid != null) {
                    val candidate = RootHttpInterceptor(
                        this@RootTrafficService,
                        packageName,
                        uid,
                    )
                    val started = candidate.start()
                    if (started.isSuccess && myGeneration == generation) {
                        interceptor = candidate
                        return@launch
                    }
                    candidate.stop()
                }
            }

            if (myGeneration != generation) return@launch
            // Root is unavailable or iptables failed. Start the no-root VPN path and let
            // this controller service exit; SkyVpnService owns its own foreground state.
            handedOffToVpn = true
            SkyVpnService.start(this@RootTrafficService, packageName)
            stopSelf()
        }
    }

    private fun stopTraffic() {
        generation++
        startJob = null
        interceptor?.stop()
        interceptor = null
        currentPackage = null
        HttpRepository.markStopped()
    }

    private fun startForegroundSafely() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "SkyLog traffic capture",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Captures HTTP/S and connection metadata for the selected app."
                    setShowBadge(false)
                }
            )
        }
        val pending = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_skylog)
            .setContentTitle("SkyLog")
            .setContentText("Traffic capture is active")
            .setContentIntent(pending)
            .setOngoing(true)
            .setSilent(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (_: Throwable) {
            // The traffic relay can still work without a visible notification on some ROMs.
        }
    }

    companion object {
        const val ACTION_START = "com.sky.log.action.TRAFFIC_START"
        const val ACTION_STOP = "com.sky.log.action.TRAFFIC_STOP"
        const val EXTRA_PACKAGE = "traffic_package"

        private const val CHANNEL_ID = "skylog_traffic"
        private const val NOTIFICATION_ID = 4103

        fun start(context: Context, packageName: String) {
            val intent = Intent(context, RootTrafficService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_PACKAGE, packageName)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, RootTrafficService::class.java))
            } catch (_: Throwable) {
                // Best effort.
            }
        }
    }
}
