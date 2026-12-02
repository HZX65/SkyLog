package com.sky.log

import android.app.Application
import com.sky.log.data.SettingsRepository
import com.sky.log.data.TargetStore
import com.sky.log.privileged.AccessManager
import com.sky.log.update.UpdateManager
import com.sky.log.update.UpdateScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SkyLogApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Touch the stores early so first-frame reads are cheap.
        SettingsRepository.get(this)
        TargetStore.get(this)
        AccessManager.get(this)

        val enabled = SettingsRepository.get(this).settings.value.autoUpdateCheck
        UpdateScheduler.sync(this, enabled)
        if (enabled) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                UpdateManager.check(this@SkyLogApp, force = false)
            }
        }
    }
}
