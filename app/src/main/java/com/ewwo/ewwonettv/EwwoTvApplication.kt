package com.ewwo.ewwonettv

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.ewwo.ewwonettv.core.CoreBridge
import com.ewwo.ewwonettv.service.EwwoVpnService

class EwwoTvApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        createVpnNotificationChannel()
        CoreBridge.ensureInitializedAsync(this)
    }

    private fun createVpnNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                EwwoVpnService.CHANNEL_ID,
                getString(R.string.vpn_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.vpn_channel_desc)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }
}
