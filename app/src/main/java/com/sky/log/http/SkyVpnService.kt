package com.sky.log.http

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.sky.log.MainActivity
import com.sky.log.R
import com.sky.log.data.HttpRepository
import com.sky.log.data.TargetStore
import hev.htproxy.TProxyService
import java.io.File

/**
 * No-root capture path: an Android VpnService limited to the selected app, connected to a
 * local SOCKS5 server through hev-socks5-tunnel. TCP and UDP keep working; TLS payload is
 * still encrypted, but connection metadata and plaintext HTTP can be recorded.
 *
 * Starting this service replaces any other active VPN (for example Tailscale), so the UI
 * warns before enabling it. Log capture continues to use Root/Shizuku, but network capture
 * itself does not need root.
 */
class SkyVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null
    private var socks: Socks5Server? = null
    private var configFile: File? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTunnel()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val packageName = intent.getStringExtra(EXTRA_PACKAGE)
                if (packageName.isNullOrBlank()) {
                    HttpRepository.setError("Select an app before enabling HTTP/S capture.")
                    stopSelf()
                    return START_NOT_STICKY
                }
                startTunnel(packageName)
                return START_STICKY
            }
        }
        // START_STICKY restart: restore the active traffic target if one exists.
        val active = TargetStore.get(this).activeTrafficPackage()
        if (!active.isNullOrBlank()) {
            startTunnel(active)
            return START_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        stopTunnel()
        HttpRepository.setError("VPN permission was revoked. Enable HTTP/S again to continue.")
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopTunnel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null

    private fun startTunnel(packageName: String) {
        stopTunnel()
        startForegroundSafely()

        if (VpnService.prepare(this) != null) {
            HttpRepository.setError("VPN permission was not granted.")
            stopSelf()
            return
        }
        if (Build.SUPPORTED_ABIS.none { it == "arm64-v8a" || it == "armeabi-v7a" }) {
            HttpRepository.setError("HTTP/S capture is not available on this CPU ABI.")
            socks?.stop()
            socks = null
            stopSelf()
            return
        }

        val server = Socks5Server(packageName)
        val started = server.start()
        if (started.isFailure) {
            HttpRepository.setError(
                "Unable to start the local SOCKS relay: " +
                    (started.exceptionOrNull()?.message ?: "unknown error")
            )
            server.stop()
            stopSelf()
            return
        }
        socks = server
        val socksPort = started.getOrThrow()

        val descriptor = try {
            val builder = Builder()
                .setSession("SkyLog HTTP/S")
                .setMtu(TUN_MTU)
                .addAddress(TUN_IPV4, TUN_PREFIX)
                .addRoute("0.0.0.0", 0)
                .addAllowedApplication(packageName)
            builder.addDnsServer(systemIpv4Dns() ?: "1.1.1.1")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }
            builder.establish()
        } catch (t: Throwable) {
            HttpRepository.setError("Unable to establish the VPN: ${t.message ?: t.javaClass.simpleName}")
            server.stop()
            socks = null
            stopSelf()
            return
        }
        if (descriptor == null) {
            HttpRepository.setError("The VPN interface was not created.")
            server.stop()
            socks = null
            stopSelf()
            return
        }
        vpnInterface = descriptor

        try {
            val config = File(filesDir, "skylog-hev-socks5.yaml")
            config.writeText(
                buildString {
                    appendLine("tunnel:")
                    appendLine("  mtu: $TUN_MTU")
                    appendLine("  ipv4: $TUN_IPV4/$TUN_PREFIX")
                    appendLine("socks5:")
                    appendLine("  port: $socksPort")
                    appendLine("  address: 127.0.0.1")
                    appendLine("  udp: 'udp'")
                    appendLine("misc:")
                    appendLine("  task-stack-size: 81920")
                    appendLine("  connect-timeout: 10000")
                    appendLine("  tcp-read-write-timeout: 300000")
                    appendLine("  udp-read-write-timeout: 60000")
                    appendLine("  log-level: warn")
                },
                Charsets.UTF_8,
            )
            configFile = config
            TProxyService.TProxyStartService(config.absolutePath, descriptor.fd)
        } catch (t: Throwable) {
            HttpRepository.setError(
                "Unable to start hev-socks5-tunnel: ${t.message ?: t.javaClass.simpleName}"
            )
            stopTunnel()
            stopSelf()
        }
    }

    private fun systemIpv4Dns(): String? {
        return try {
            val connectivity = getSystemService(ConnectivityManager::class.java)
            val network = connectivity.activeNetwork ?: return null
            connectivity.getLinkProperties(network)?.dnsServers
                ?.firstOrNull { it is java.net.Inet4Address }
                ?.hostAddress
        } catch (_: Throwable) {
            null
        }
    }

    private fun stopTunnel() {
        try {
            TProxyService.TProxyStopService()
        } catch (_: Throwable) {
            // The native tunnel may not have started.
        }
        try {
            vpnInterface?.close()
        } catch (_: Throwable) {
            // Best effort.
        }
        vpnInterface = null
        socks?.stop()
        socks = null
        configFile?.delete()
        configFile = null
        HttpRepository.markStopped()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
            // Best effort.
        }
    }

    private fun startForegroundSafely() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "SkyLog HTTP/S capture",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Local VPN used to capture HTTP/S metadata."
                    setShowBadge(false)
                }
            )
        }
        val intent = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_skylog)
            .setContentTitle("SkyLog")
            .setContentText("HTTP/S capture is active")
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
            // VpnService has its own system indicator; capture can still proceed.
        }
    }

    companion object {
        const val ACTION_START = "com.sky.log.action.HTTP_VPN_START"
        const val ACTION_STOP = "com.sky.log.action.HTTP_VPN_STOP"
        const val EXTRA_PACKAGE = "http_vpn_package"

        private const val CHANNEL_ID = "skylog_http_vpn"
        private const val NOTIFICATION_ID = 4102
        private const val TUN_IPV4 = "26.26.26.1"
        private const val TUN_PREFIX = 30
        private const val TUN_MTU = 1500

        fun start(context: Context, packageName: String) {
            val intent = Intent(context, SkyVpnService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_PACKAGE, packageName)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            try {
                context.startService(
                    Intent(context, SkyVpnService::class.java).setAction(ACTION_STOP)
                )
            } catch (_: Throwable) {
                context.stopService(Intent(context, SkyVpnService::class.java))
            }
        }
    }
}
