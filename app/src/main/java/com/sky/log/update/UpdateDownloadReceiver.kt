package com.sky.log.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class UpdateDownloadReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val url = intent?.getStringExtra("apk_url") ?: return
        val version = intent.getStringExtra("version").orEmpty().ifBlank { "update" }
        UpdateManager.downloadUrl(context.applicationContext, url, version)
    }
}
