package com.mc.fuwuqi

import android.app.Application
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

class App : Application() {
    companion object { lateinit var inst: Context; private set }

    override fun onCreate() {
        super.onCreate()
        inst = this
        // 在进程启动阶段就锁定主题（默认浅色），避免 DayNight 主题按系统深色首帧闪黑
        val dark = getSharedPreferences("app", 0).getBoolean("dark", false)
        AppCompatDelegate.setDefaultNightMode(
            if (dark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )
    }
}
