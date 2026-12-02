package com.sky.log.http

import android.content.Context
import com.sky.log.data.HttpRepository
import com.sky.log.data.TargetStore

/**
 * Independent traffic-capture entry point. Traffic no longer depends on LogCaptureService:
 * it can run alone, logs can run alone, or both can run at the same time.
 */
object TrafficController {

    fun start(context: Context, packageName: String) {
        val app = context.applicationContext
        // A previous VPN target may still be active. RootTrafficService will start either
        // the root relay or a new VPN, so stop the old VPN first.
        if (HttpRepository.state.value.mode == "vpn") {
            SkyVpnService.stop(app)
        }
        HttpRepository.clear()
        TargetStore.get(app).setActiveTraffic(packageName)
        RootTrafficService.start(app, packageName)
    }

    fun stop(context: Context) {
        val app = context.applicationContext
        TargetStore.get(app).setActiveTraffic(null)
        RootTrafficService.stop(app)
        SkyVpnService.stop(app)
        HttpRepository.markStopped()
    }

    fun stopIfActive(context: Context, packageName: String) {
        if (TargetStore.get(context.applicationContext).activeTrafficPackage() == packageName) {
            stop(context)
        }
    }
}
