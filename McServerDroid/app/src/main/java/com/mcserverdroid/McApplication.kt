package com.mcserverdroid

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class McApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_SERVER,
                "Minecraft 服务端",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "常驻通知，显示服务器地址、端口与运行状态"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_SERVER = "channel_server"
    }
}
