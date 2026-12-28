package com.mcserverdroid.system

import android.content.Context
import android.os.StatFs
import java.io.File

/**
 * Android 11+ 分区存储下不再使用公共目录 /sdcard/MCFuwuqi。
 * 全部服务器数据落在应用专属外部目录，旧服通过 SAF 导入迁移。
 */
object StorageRouter {
    fun dataRoot(context: Context): File =
        context.getExternalFilesDirs(null).firstOrNull() ?: context.filesDir

    fun serversDir(context: Context): File =
        File(dataRoot(context), "servers").also { it.mkdirs() }

    fun runtimeDir(context: Context): File =
        File(dataRoot(context), "runtime").also { it.mkdirs() }

    fun cacheDir(context: Context): File =
        File(dataRoot(context), "cache").also { it.mkdirs() }

    fun availableBytes(path: File): Long =
        StatFs(path.absolutePath).let { it.availableBytes }
}
