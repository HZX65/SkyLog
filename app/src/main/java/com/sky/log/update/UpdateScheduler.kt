package com.sky.log.update

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.sky.log.data.SettingsRepository

object UpdateScheduler {

    const val ACTION_CHECK = "com.sky.log.action.CHECK_UPDATES"
    private const val REQUEST_CODE = 7331
    private const val INTERVAL_MS = 6 * 60 * 60 * 1000L

    fun schedule(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        try {
            manager.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME,
                SystemClock.elapsedRealtime() + INTERVAL_MS,
                INTERVAL_MS,
                pending(context),
            )
        } catch (_: Throwable) {
            // Some ROMs restrict repeating alarms; the on-launch check still works.
        }
    }

    fun cancel(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        try {
            manager.cancel(pending(context))
        } catch (_: Throwable) {
            // Best effort.
        }
    }

    fun sync(context: Context, enabled: Boolean) {
        if (enabled) schedule(context) else cancel(context)
    }

    fun isEnabled(context: Context): Boolean =
        SettingsRepository.get(context).settings.value.autoUpdateCheck

    private fun pending(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, UpdateCheckReceiver::class.java).setAction(ACTION_CHECK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
