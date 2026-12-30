package com.mc.fuwuqi

import android.content.Context
import java.io.File
import org.json.JSONArray

/** 容器层：proot（native libs，随 APK 内置）+ Debian rootfs（内置 assets）+ JRE 按需下载 */
object Container {

    /** JRE 主源：本仓库 javalts 目录（xz 压缩，按需下载）；Adoptium 仅作兜底 */
    const val ADOPTIUM = "https://api.adoptium.net/v3/binary/latest/%d/ga/linux/aarch64/jre/hotspot/normal/eclipse"
    const val JAVALTS = "https://raw.githubusercontent.com/onoomo/McPhone/main/javalts/"

    /** 仓库 javalts 里的 5 个 JRE 文件名（tar.xz） */
    val jreNames = mapOf(
        8 to "OpenJDK8U-jre_aarch64_linux_hotspot_8u512b09.tar.xz",
        11 to "OpenJDK11U-jre_aarch64_linux_hotspot_11.0.33_10.tar.xz",
        17 to "OpenJDK17U-jre_aarch64_linux_hotspot_17.0.21_9.tar.xz",
        21 to "OpenJDK21U-jre_aarch64_linux_hotspot_21.0.13_9.tar.xz",
        25 to "OpenJDK25U-jre_aarch64_linux_hotspot_25.0.5_8.tar.xz")

    val jdkDesc = mapOf(
        8 to "支持 1.7 – 1.16.5",
        11 to "部分旧版整合包 / 特殊端",
        17 to "支持 1.17 – 1.20.4",
        21 to "支持 1.20.5 – 1.21.x",
        25 to "支持 26.x 及以后"
    )

    fun javaForMc(mcVersion: String): Int {
        val p = mcVersion.split('.')
        val major = p.getOrNull(1)?.toIntOrNull() ?: 0
        val minor = p.getOrNull(2)?.toIntOrNull() ?: 0
        // 26.x 起 MC 年份与 Java LTS 保持「年份 - 1」：26→25、27→26、28→27 …
        val year = mcVersion.substringBefore('.').toIntOrNull()
        if (year != null && year >= 26) return year - 1
        return when {
            major >= 21 || (major == 20 && minor >= 5) -> 21
            major >= 17 -> 17
            else -> 8
        }
    }

    /** proot 本体（随 APK 安装，位于 nativeLibraryDir） */
    fun prootBin(ctx: Context): File {
        val nd = File(ctx.applicationInfo.nativeLibraryDir)
        return File(nd, "libproot.so")
    }

    fun hasProot(ctx: Context): Boolean = prootBin(ctx).isFile

    /** 解压内置 rootfs（tar.gz，无需网络） */
    fun ensureRootfs(ctx: Context, cb: (String) -> Unit): Boolean {
        if (Store.hasRootfs()) return true
        cb("解压内置容器 …")
        val tmp = File(Store.runDir, "rootfs-a64.bin")
        if (!tmp.isFile) {
            ctx.assets.open("rootfs/rootfs-a64.bin").use { ins ->
                tmp.parentFile?.mkdirs()
                tmp.outputStream().use { ins.copyTo(it) }
            }
        }
        cb("解包容器 rootfs …")
        Dl.extractTar(tmp, Store.rootfsDir(), { n -> cb("解包容器 rootfs … $n 个文件") })
        tmp.delete()
        File(Store.rootfsDir(), ".minehost-rootfs").writeText("1")
        ensureRootfsLibs(ctx, cb)
        return Store.hasRootfs()
    }

    /**
     * 老用户的 rootfs 已解包，不会随新 APK 自动更新。
     * Geyser 2.13 的 libdatachannel-java.so 需要 libcrypto.so.3（OpenSSL 3），
     * 缺它时 NetherNet 起不来、基岩 26.60+ 全部连不上。这里按需补齐库文件。
     */
    fun ensureRootfsLibs(ctx: Context, cb: (String) -> Unit) {
        val libs = File(Store.rootfsDir(), "usr/lib/aarch64-linux-gnu")
        val marker = File(libs, ".openssl3-patched")
        if (marker.isFile && File(libs, "libcrypto.so.3").isFile) return
        val need = listOf("libcrypto.so.3", "libssl.so.3").filter { !File(libs, it).isFile }
        if (need.isEmpty()) { marker.writeText("1"); return }
        cb("补齐容器 OpenSSL 3 运行库（基岩 NetherNet 所需） …")
        libs.mkdirs()
        // 直接从内置 rootfs.tar.gz 流式提取，避免 OpenSSL 库在 APK 里重复存两份
        try {
            ctx.assets.open("rootfs/rootfs-a64.bin").use { raw ->
                java.util.zip.GZIPInputStream(raw).use { gz ->
                    org.apache.commons.compress.archivers.tar.TarArchiveInputStream(gz).use { tar ->
                        var e = tar.nextTarEntry
                        while (e != null) {
                            val name = e.name.removePrefix("./").substringAfterLast('/')
                            if (e.isFile && name in need) {
                                val dst = File(libs, name)
                                val tmp = File(libs, "$name.tmp")
                                tmp.outputStream().use { tar.copyTo(it) }
                                if (!tmp.renameTo(dst)) { tmp.copyTo(dst, overwrite = true); tmp.delete() }
                                cb("已补齐 $name")
                            }
                            e = tar.nextTarEntry
                        }
                    }
                }
            }
        } catch (e: Exception) {
            cb("补齐 OpenSSL 3 失败：${e.message}")
            return
        }
        if (need.all { File(libs, it).isFile }) marker.writeText("1")
    }

    fun downloadJdk(v: Int, cb: (String) -> Unit): Boolean {
        if (Store.hasJdk(v)) return true
        // 旧版本装在 runDir/jdk<v>（目录改名前）：直接迁移进容器，避免重新下载
        val legacy = File(Store.runDir, "jdk$v")
        if (File(legacy, "bin/java").isFile) {
            cb("迁移已下载的 Java $v …")
            val dst = Store.jdkDir(v)
            dst.parentFile?.mkdirs(); dst.deleteRecursively()
            if (!legacy.renameTo(dst)) { legacy.copyRecursively(dst, true); legacy.deleteRecursively() }
            File(dst, "bin/java").setExecutable(true)
            if (Store.hasJdk(v)) return true
        }
        val tmp = File(Store.runDir, "jdk$v.tar.xz")
        cb("下载 Java $v …")
        val adoptium = String.format(ADOPTIUM, v)
        val progress = { cur: Long, tot: Long ->
            cb("下载 Java $v ${fmt(cur)}" + (if (tot > 0) " / ${fmt(tot)}" else ""))
        }
        // 已知 LTS 优先走仓库镜像；未来新 Java（26+）不在仓库清单里，直接走 Adoptium GA API
        val name = jreNames[v]
        if (name != null) {
            try {
                Dl.download(JAVALTS + name, tmp, progress)
            } catch (e: Exception) {
                cb("仓库 JRE 不可用，尝试 Adoptium …")
                try { Dl.download(adoptium, tmp, progress) }
                catch (e2: Exception) { Dl.download("https://gh-proxy.com/$adoptium", tmp, progress) }
            }
        } else {
            try { Dl.download(adoptium, tmp, progress) }
            catch (e: Exception) { Dl.download("https://gh-proxy.com/$adoptium", tmp, progress) }
        }
        cb("解包 Java $v …")
        // 参照物同款：strip 顶层目录直接解进 rootfs/opt/jdk-<v>
        val dst = Store.jdkDir(v)
        dst.deleteRecursively(); dst.mkdirs()
        Dl.extractTar(tmp, dst, { n -> cb("解包 Java $v … $n 个文件") }, stripComponents = 1)
        if (!Store.hasJdk(v)) {
            // 兜底：结构异常时全量再扫一次
            var found: File? = null
            for (l1 in dst.listFiles() ?: emptyArray()) {
                if (File(l1, "bin/java").isFile) { found = l1; break }
                for (l2 in l1.listFiles() ?: emptyArray()) if (File(l2, "bin/java").isFile) { found = l2; break }
                if (found != null) break
            }
            if (found != null && found != dst) {
                val tmpD = File(dst.parentFile, "jdk${v}_m")
                found.renameTo(tmpD); dst.deleteRecursively(); tmpD.renameTo(dst)
            }
        }
        if (!Store.hasJdk(v)) {
            dst.deleteRecursively(); tmp.delete()
            throw RuntimeException("解包后未找到 bin/java（包可能损坏）")
        }
        File(dst, "bin/java").setExecutable(true)
        tmp.delete()
        return true

    }

    fun fmt(b: Long): String = if (b >= 1_000_000) "${"%.1f".format(b / 1_000_000f)}MB" else "${b / 1024}KB"

    fun knownJdks(): IntArray = AutoUpdate.knownJdks()

    /** 设置页状态：容器 + 基础 LTS 及已探测/安装的新版本 JRE */
    fun statusJson(ctx: Context): String {
        val o = org.json.JSONObject()
        o.put("proot", hasProot(ctx))
        o.put("rootfs", Store.hasRootfs())
        val j = JSONArray()
        for (v in AutoUpdate.knownJdks()) {
            val jo = org.json.JSONObject()
            jo.put("v", v)
            jo.put("installed", Store.hasJdk(v))
            j.put(jo)
        }
        o.put("jdks", j)
        return o.toString()
    }
}
