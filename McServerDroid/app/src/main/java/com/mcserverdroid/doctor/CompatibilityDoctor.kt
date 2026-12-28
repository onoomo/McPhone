package com.mcserverdroid.doctor

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.mcserverdroid.runtime.PageSizeProbe
import com.mcserverdroid.runtime.ProotRuntime
import com.mcserverdroid.system.PermissionGate
import com.mcserverdroid.system.StorageRouter
import java.util.Locale

data class Diagnostic(
    val level: Level,
    val title: String,
    val detail: String,
) {
    enum class Level { OK, WARN, BLOCKER }
}

/** P0 启动前诊断：把 Android 7–17 的关键约束前置成可见检查项。 */
object CompatibilityDoctor {

    fun diagnose(context: Context): List<Diagnostic> {
        val result = mutableListOf<Diagnostic>()

        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        result += if (abi == "arm64-v8a") {
            Diagnostic(Diagnostic.Level.OK, "ABI", "arm64-v8a（唯一支持架构）")
        } else {
            Diagnostic(Diagnostic.Level.BLOCKER, "ABI", "当前主 ABI 为 $abi，需 arm64-v8a 设备")
        }

        val pageSize = PageSizeProbe.pageSize
        result += when (pageSize) {
            16384 -> Diagnostic(Diagnostic.Level.OK, "内核页大小", "16384 (16KB) — 16KB 环境已就绪")
            4096 -> Diagnostic(Diagnostic.Level.OK, "内核页大小", "4096 (4KB) — 向下兼容，已按 16KB 对齐打包")
            else -> Diagnostic(Diagnostic.Level.WARN, "内核页大小", "未知页大小 $pageSize")
        }

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val totalGb = memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)
        result += when {
            totalGb >= 4.0 -> Diagnostic(Diagnostic.Level.OK, "设备内存", String.format(Locale.US, "%.1f GB（推荐 4GB+）", totalGb))
            totalGb >= 3.0 -> Diagnostic(Diagnostic.Level.WARN, "设备内存", String.format(Locale.US, "%.1f GB（26.x 服务端建议 4GB+）", totalGb))
            else -> Diagnostic(Diagnostic.Level.BLOCKER, "设备内存", String.format(Locale.US, "%.1f GB（最低要求 3GB）", totalGb))
        }

        val root = StorageRouter.dataRoot(context)
        val freeGb = StorageRouter.availableBytes(root) / (1024.0 * 1024.0 * 1024.0)
        result += Diagnostic(
            if (freeGb >= 2.0) Diagnostic.Level.OK else Diagnostic.Level.WARN,
            "私有存储",
            String.format(Locale.US, "%s（可用 %.1f GB）", root.absolutePath, freeGb),
        )

        val missing = PermissionGate.missing(context)
        result += if (missing.isEmpty()) {
            Diagnostic(Diagnostic.Level.OK, "权限", "必要权限已全部授予")
        } else {
            Diagnostic(Diagnostic.Level.WARN, "权限", "待授予：${missing.joinToString(", ")}")
        }

        val runtimeReady = ProotRuntime().isAvailable(context)
        result += Diagnostic(
            if (runtimeReady) Diagnostic.Level.OK else Diagnostic.Level.BLOCKER,
            "运行时基线",
            if (runtimeReady) "proot 宿主条件满足（P0.2 待接入执行链）" else "proot 宿主条件不满足",
        )

        result += Diagnostic(
            Diagnostic.Level.OK,
            "系统版本",
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        )
        return result
    }
}
