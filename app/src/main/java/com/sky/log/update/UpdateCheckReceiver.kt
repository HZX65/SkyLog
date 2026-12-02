package com.sky.log.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class UpdateCheckReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext
        if (!UpdateScheduler.isEnabled(app)) {
            UpdateScheduler.cancel(app)
            return
        }
        UpdateScheduler.schedule(app)
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                UpdateManager.check(app, force = false)
            } finally {
                pending.finish()
            }
        }
    }
}
