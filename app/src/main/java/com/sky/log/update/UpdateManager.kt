package com.sky.log.update

import android.Manifest
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.sky.log.MainActivity
import com.sky.log.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object UpdateManager {

    private const val PREFS = "skylog_updates"
    private const val KEY_LAST_CHECK = "last_check"
    private const val CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L
    private const val CHANNEL_ID = "skylog_updates"
    private const val NOTIFICATION_ID = 4201

    suspend fun check(context: Context, force: Boolean): Result<UpdateInfo?> {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong(KEY_LAST_CHECK, 0L) < CHECK_INTERVAL_MS) {
            return Result.success(null)
        }
        val result = UpdateRepository.latest()
        result.onSuccess { info ->
            prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
            if (info != null && UpdateRepository.isNewer(info)) {
                notify(app, info)
            }
        }
        return result
    }

    fun notify(context: Context, info: UpdateInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "SkyLog updates",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "New SkyLog releases"
                }
            )
        }
        val open = PendingIntent.getActivity(
            context,
            1,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_skylog)
            .setContentTitle("SkyLog ${info.versionName} available")
            .setContentText("A new release is available on GitHub.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(info.notes.take(800)))
            .setContentIntent(open)
            .setAutoCancel(true)
        val apk = info.apkUrl
        if (!apk.isNullOrBlank()) {
            val download = PendingIntent.getBroadcast(
                context,
                2,
                Intent(context, UpdateDownloadReceiver::class.java)
                    .putExtra("apk_url", apk)
                    .putExtra("version", info.versionName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(R.drawable.ic_stat_skylog, "Download", download)
        }
        try {
            manager.notify(NOTIFICATION_ID, builder.build())
        } catch (_: Throwable) {
            // Notification permission may have changed.
        }
    }

    fun download(context: Context, info: UpdateInfo): Result<Long> {
        val url = info.apkUrl
            ?: return Result.failure(IllegalStateException("This release has no APK asset."))
        return downloadUrl(context, url, info.versionName)
    }

    fun downloadUrl(context: Context, url: String, version: String): Result<Long> {
        return try {
            val manager = context.getSystemService(DownloadManager::class.java)
            val safeVersion = version.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle("SkyLog $version")
                .setDescription("Downloading the update")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                .setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    "SkyLog-$safeVersion.apk",
                )
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
            Result.success(manager.enqueue(request))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun lastCheck(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_CHECK, 0L)

    suspend fun downloadInBackground(context: Context, url: String, version: String): Result<Long> =
        withContext(Dispatchers.IO) { downloadUrl(context, url, version) }
}
