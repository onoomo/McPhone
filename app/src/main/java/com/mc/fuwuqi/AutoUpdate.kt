package com.mc.fuwuqi

import java.io.File
import java.util.zip.ZipFile
import org.json.JSONObject

/**
 * 自动跟进层：
 * 1. ViaVersion：启动前查 GitHub Release 最新版并自动放进 plugins/（12 小时缓存），
 *    资产从 Release assets 精确匹配，下载走 Dl 的 GitHub/gh-proxy 多源兜底；
 *    同时替换运行时内置副本、清理旧 .jar.bak；离线或失败时落地内置缓存（已更新过即新版，否则 APK 出厂 5.13.2）
 * 2. Geyser / Floodgate：互通服自动从 GeyserMC 官方 API 获取最新版 spigot 插件，
 *    校验 aarch64 NetherNet 原生库；已装合格版本保留，不合格旧版备份为 .bak 后替换
 * 3. JRE：直接探测 server.jar 的字节码/版本元数据，动态选择或下载对应 Java，
 *    不再依赖写死的「MC 版本号 → Java 版本」映射表。
 */
object AutoUpdate {

    /** 校验本地 jar 是否真实可用（防止损坏/占位文件被当成插件） */
    fun validJar(f: File): Boolean {
        if (!f.isFile || f.length() < 1_000_000) return false
        return try {
            f.inputStream().use { s ->
                val b = ByteArray(4)
                if (s.read(b) != 4) return false
                b[0] == 0x50.toByte() && b[1] == 0x4B.toByte()
            }
        } catch (_: Exception) { false }
    }

    // ---------- 1. ViaVersion：自动获取最新版 + 离线内置兜底 ----------

    private const val VIA_TTL = 12 * 3600_000L
    private val VIA_VER_RE = Regex("\\d+\\.\\d+\\.\\d+")

    /** 从 ViaVersion-5.13.2.jar 文件名提取三段版本号，编码成可比较的 Long */
    private fun viaVer(name: String): Long =
        VIA_VER_RE.find(name)?.value?.split('.')?.takeIf { it.size == 3 }
            ?.let { it[0].toLong() * 1_000_000L + it[1].toLong() * 1_000L + it[2].toLong() }
            ?: 0L

    /** GitHub Release 最新版本与精确资产下载地址 */
    private data class ViaRelease(val version: String, val assetUrl: String)

    /** 查 GitHub Release 最新版（12 小时缓存），离线/限流返回 null；资产名从 assets 精确匹配，避免官方改命名 */
    private fun latestViaRelease(): ViaRelease? {
        val cache = File(Store.runDir, "viaversion_latest.txt")
        if (cache.isFile && System.currentTimeMillis() - cache.lastModified() < VIA_TTL) {
            val t = try { cache.readText().trim() } catch (_: Exception) { "" }
            val p = t.split('|', limit = 2)
            if (VIA_VER_RE.matches(p[0])) {
                val u = p.getOrNull(1)?.takeIf { it.startsWith("https://") }
                    ?: "https://github.com/ViaVersion/ViaVersion/releases/download/${p[0]}/ViaVersion-${p[0]}.jar"
                return ViaRelease(p[0], u)
            }
        }
        val json = try {
            JSONObject(Dl.fetchText("https://api.github.com/repos/ViaVersion/ViaVersion/releases/latest"))
        } catch (_: Exception) { return null }
        val tag = json.optString("tag_name").removePrefix("v").trim()
        if (!VIA_VER_RE.matches(tag)) return null
        var assetUrl = ""
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name")
                if (name == "ViaVersion-$tag.jar") {
                    assetUrl = a.optString("browser_download_url")
                    break
                }
            }
            if (assetUrl.isEmpty()) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val name = a.optString("name")
                    if (name.startsWith("ViaVersion-") && name.endsWith(".jar")) {
                        assetUrl = a.optString("browser_download_url")
                        break
                    }
                }
            }
        }
        if (!assetUrl.startsWith("https://")) {
            assetUrl = "https://github.com/ViaVersion/ViaVersion/releases/download/$tag/ViaVersion-$tag.jar"
        }
        try {
            cache.parentFile?.mkdirs()
            cache.writeText("$tag|$assetUrl")
        } catch (_: Exception) {}
        return ViaRelease(tag, assetUrl)
    }

    /** 移除重复的旧版 ViaVersion（不再留 .bak，已由内置副本与最新版兜底，避免堆积几十 MB 备份） */
    private fun backupAll(plugins: File, jars: List<File>, keepName: String, cb: (String) -> Unit) {
        for (old in jars) {
            if (old.name == keepName) continue
            if (old.delete()) cb("已移除旧版 ${old.name}")
        }
    }

    private fun verStr(v: Long): String = "${v / 1_000_000}.${(v / 1_000) % 1_000}.${v % 1_000}"

    /** 运行时内置插件缓存（App 私有目录，升级 App 不清空；APK assets 只读，只能用缓存替换） */
    private fun builtinDir(): File = File(Store.runDir, "builtin").apply { mkdirs() }

    private fun cachedBuiltinVia(): File? =
        builtinDir().listFiles().orEmpty()
            .filter { it.isFile && it.name.startsWith("ViaVersion-") && it.name.endsWith(".jar") && validJar(it) }
            .maxByOrNull { viaVer(it.name) }

    /** 把获取到的新版固化成运行时内置副本，清掉旧内置版本；之后断网直接用新版 */
    private fun replaceBuiltinVia(newJar: File): Boolean {
        val ver = VIA_VER_RE.find(newJar.name)?.value ?: return false
        val dir = builtinDir()
        val target = File(dir, "ViaVersion-$ver.jar")
        if (target.isFile && validJar(target)) return true
        val tmp = File(dir, target.name + ".tmp")
        try {
            newJar.inputStream().use { ins -> tmp.outputStream().use { ins.copyTo(it) } }
            if (!validJar(tmp)) { tmp.delete(); return false }
            for (old in dir.listFiles().orEmpty()) {
                if (old.isFile && old.name.startsWith("ViaVersion-") && old.name.endsWith(".jar")) old.delete()
            }
            return tmp.renameTo(target)
        } catch (_: Exception) {
            tmp.delete()
            return false
        }
    }

    /** 落地内置 ViaVersion：优先运行时缓存（可能已替换为新版），否则读 APK assets 并固化 */
    private fun installBuiltinVia(plugins: File, cb: (String) -> Unit): Boolean {
        val apkName = "ViaVersion-${Cores.VIA_VER}.jar"
        val cached = cachedBuiltinVia()
        val useApk = cached == null || viaVer(cached.name) < viaVer(apkName)
        val pickName = if (useApk) apkName else cached!!.name
        val dest = File(plugins, pickName)
        if (dest.isFile && validJar(dest)) {
            replaceBuiltinVia(dest)
            return true
        }
        val tmp = File(plugins, "$pickName.tmp")
        try {
            val ins = if (useApk) App.inst.assets.open("runtime/$apkName") else cached!!.inputStream()
            ins.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            if (validJar(tmp) && tmp.renameTo(dest)) {
                replaceBuiltinVia(dest)
                cb("ViaVersion ${verStr(viaVer(pickName))} 已就位（内置${if (useApk) "" else "新版"}，无需下载）")
                return true
            }
        } catch (e: Exception) { cb("内置 ViaVersion 落地失败：${e.message}") }
        tmp.delete()
        return false
    }

    /**
     * 保证 plugins/ 下只有一份可用的 ViaVersion，自动跟进官方最新版并替换内置副本：
     * - 启动前查 GitHub Release，发现新版就下载放进 plugins/，同时固化进运行时内置缓存
     * - 本地已有更高版本（含手动放置）时保留，也同步进内置缓存
     * - 断网或下载失败时落地运行时内置缓存（若已更新过就是新版，否则 APK 出厂 5.13.2）
     */
    fun ensureLatestViaVersion(dir: File, cb: (String) -> Unit): Boolean {
        val ok = doEnsureLatestViaVersion(dir, cb)
        if (ok) cleanJarBak(File(dir, "plugins"), cb)
        return ok
    }

    /** 清理自动更新留下的旧版 .jar.bak 备份（仅在本轮插件就位后执行；不动 .old.jar 回滚文件与用户其他备份） */
    private fun cleanJarBak(plugins: File, cb: (String) -> Unit) {
        var n = 0
        for (f in plugins.listFiles().orEmpty()) {
            if (!f.isFile || !f.name.endsWith(".jar.bak")) continue
            val nm = f.name
            if (nm.startsWith("ViaVersion-") || nm.startsWith("Geyser-") || nm.startsWith("Floodgate-")) {
                if (f.delete()) n++
            }
        }
        if (n > 0) cb("已清理 $n 个旧版 .jar.bak 备份")
    }

    private fun doEnsureLatestViaVersion(dir: File, cb: (String) -> Unit): Boolean {
        val plugins = File(dir, "plugins").apply { mkdirs() }
        val apkName = "ViaVersion-${Cores.VIA_VER}.jar"
        val apkVer = viaVer(apkName)
        val cached = cachedBuiltinVia()
        val effectiveBuiltin = maxOf(apkVer, cached?.let { viaVer(it.name) } ?: 0L)

        val broken = plugins.listFiles().orEmpty().filter {
            it.isFile && it.name.startsWith("ViaVersion") && it.name.endsWith(".jar")
        }
        val usable = broken.filter { validJar(it) }
        val localNewest = usable.maxByOrNull { viaVer(it.name) }
        val localVer = localNewest?.let { viaVer(it.name) } ?: 0L
        val latest = latestViaRelease()
        val latestVer = latest?.let { viaVer("ViaVersion-${it.version}.jar") } ?: 0L

        // 本地已有 >= 有效内置 且 >= 最新版：保留，并同步进内置缓存
        if (localNewest != null && localVer >= effectiveBuiltin && localVer >= latestVer) {
            backupAll(plugins, broken, localNewest.name, cb)
            if (localVer > effectiveBuiltin) replaceBuiltinVia(localNewest)
            cb("ViaVersion ${verStr(localVer)} 已就位（本地/手动）")
            return true
        }

        // 发现新版：自动下载放进 plugins/，同时替换内置副本
        if (latest != null && latestVer > effectiveBuiltin && latestVer > localVer) {
            val target = "ViaVersion-${latest.version}.jar"
            val tmp = File(plugins, "$target.tmp")
            cb("发现 ViaVersion 新版 ${latest.version}，正在自动获取 …")
            // Dl.download 内部已自带 gh-proxy.com / ghproxy.net 多源兜底
            val urls = listOf(latest.assetUrl)
            var got = false
            var lastErr: String? = null
            for (u in urls) {
                tmp.delete()
                try {
                    if (Dl.download(u, tmp) { _, _ -> } && validJar(tmp)) { got = true; break }
                } catch (e: Exception) { lastErr = e.message }
            }
            if (got) {
                replaceBuiltinVia(tmp)
                backupAll(plugins, broken, target, cb)
                if (tmp.renameTo(File(plugins, target))) {
                    cb("ViaVersion 已自动更新到 ${latest.version}（已替换内置副本，断网也会用新版）")
                    return true
                }
            } else {
                cb("ViaVersion ${latest.version} 获取失败：${lastErr ?: "下载文件无效"}")
            }
            tmp.delete()
            cb("回退内置 ViaVersion ${verStr(effectiveBuiltin)}")
        }

        // 离线兜底：落地运行时内置缓存（新版）或 APK 出厂版
        val cur = cachedBuiltinVia()
        val useApk = cur == null || viaVer(cur.name) < apkVer
        val pickName = if (useApk) apkName else cur!!.name
        backupAll(plugins, broken, pickName, cb)
        if (installBuiltinVia(plugins, cb)) return true
        cb("未找到内置 ViaVersion ${Cores.VIA_VER}；需手动放入 plugins/（仅影响客户端版本桥接）")
        return false
    }

    // ---------- 2. Geyser / Floodgate：官方 API 自动获取 ----------

    private const val GEYSER_SPIGOT = "https://download.geysermc.org/v2/projects/geyser/versions/latest/builds/latest/downloads/spigot"
    private const val FLOODGATE_SPIGOT = "https://download.geysermc.org/v2/projects/floodgate/versions/latest/builds/latest/downloads/spigot"

    /**
     * 互通服必备插件：自动获取 Geyser-Spigot.jar 与 Floodgate-Spigot.jar。
     * - Geyser 必须带 linux-glibc-aarch64 WebRTC 原生库，否则手机端 NetherNet 起不来、基岩版必连不上；
     *   手动放的新版优先保留，旧版/损坏文件备份为 .bak 后自动替换。
     * - Floodgate 缺失即补齐，用于离线模式基岩玩家进服。
     */
    fun ensureLatestGeyser(dir: File, cb: (String) -> Unit): Boolean {
        val plugins = File(dir, "plugins").apply { mkdirs() }
        val gjar = File(plugins, "Geyser-Spigot.jar")
        val fjar = File(plugins, "Floodgate-Spigot.jar")
        var ok = true

        if (!Cores.supportsNetherNet(gjar)) {
            if (gjar.isFile) {
                val bak = File(plugins, "Geyser-Spigot.jar.bak")
                bak.delete()
                if (gjar.renameTo(bak)) cb("已备份旧版 Geyser（${Cores.geyserVersion(bak) ?: "未知"}）")
                else gjar.delete()
            }
            cb("正在自动获取 Geyser-Spigot（含手机版 NetherNet 组件，约 54MB）…")
            try {
                if (Dl.download(GEYSER_SPIGOT, gjar) && Cores.supportsNetherNet(gjar))
                    cb("Geyser-Spigot 已就位（${Cores.geyserVersion(gjar) ?: "最新版"}，支持手机 NetherNet）")
                else {
                    gjar.delete()
                    ok = false
                    cb("Geyser 自动获取失败或缺少 aarch64 组件，请检查网络后重试")
                }
            } catch (e: Exception) {
                gjar.delete()
                ok = false
                cb("Geyser 自动获取失败：${e.message}")
            }
        }

        if (!validJar(fjar)) {
            fjar.delete()
            cb("正在自动获取 Floodgate-Spigot（约 12MB）…")
            try {
                if (Dl.download(FLOODGATE_SPIGOT, fjar) && validJar(fjar))
                    cb("Floodgate-Spigot 已就位")
                else {
                    fjar.delete()
                    ok = false
                    cb("Floodgate 自动获取失败，请检查网络后重试")
                }
            } catch (e: Exception) {
                fjar.delete()
                ok = false
                cb("Floodgate 自动获取失败：${e.message}")
            }
        }
        return ok
    }

    private const val FLOODGATE_SQLITE =
        "https://download.geysermc.org/v2/projects/floodgatedb/versions/latest/builds/latest/downloads/sqlite"

    /**
     * Floodgate 本地账号绑定（/linkaccount）所需的 SQLite 数据库扩展：
     * 从 GeyserMC 官方 floodgatedb 项目自动获取（约 9.3MB），内含 Linux aarch64 原生库，
     * 可直接用于 proot 环境。已有合格 jar 时保留，缺失/损坏时自动补齐；失败不阻断开服。
     */
    fun ensureFloodgateSqlite(dir: File, cb: (String) -> Unit): Boolean {
        val fgDir = File(dir, "plugins/floodgate").apply { mkdirs() }
        val target = File(fgDir, "floodgate-sqlite-database.jar")
        if (validJar(target)) return true
        target.delete()
        val tmp = File(fgDir, "floodgate-sqlite-database.jar.tmp")
        cb("正在自动获取 Floodgate SQLite 绑定扩展（约 9.3MB，开启本地 /linkaccount）…")
        return try {
            if (Dl.download(FLOODGATE_SQLITE, tmp) && validJar(tmp) && hasAarch64Sqlite(tmp)) {
                if (tmp.renameTo(target) || run { tmp.copyTo(target, overwrite = true); tmp.delete(); true }) {
                    cb("Floodgate SQLite 绑定扩展已就位：/linkaccount 可用")
                    true
                } else {
                    tmp.delete()
                    cb("Floodgate SQLite 扩展落地失败，本地 /linkaccount 将关闭（不影响进服）")
                    false
                }
            } else {
                tmp.delete()
                cb("Floodgate SQLite 扩展获取失败或缺少 aarch64 组件，本地 /linkaccount 关闭（不影响进服）")
                false
            }
        } catch (e: Exception) {
            tmp.delete()
            cb("Floodgate SQLite 扩展获取失败：${e.message}（本地 /linkaccount 关闭，不影响进服）")
            false
        }
    }

    /** 校验 SQLite JDBC 内含 proot aarch64 所需原生库，防止下到错误平台产物 */
    private fun hasAarch64Sqlite(f: File): Boolean = try {
        ZipFile(f).use { it.getEntry("org/sqlite/native/Linux/aarch64/libsqlitejdbc.so") != null }
    } catch (_: Exception) { false }

    fun clearGeyserRollback(plugins: File) {
        try { File(plugins, ".geyser_pending_rollback").delete() } catch (_: Exception) {}
    }

    /** 兼容旧版留下的回滚标记：若上次更新失败，启动即崩时恢复 .old.jar */
    fun rollbackGeyserIfNeeded(dir: File): Boolean {
        val plugins = File(dir, "plugins")
        val marker = File(plugins, ".geyser_pending_rollback")
        val old = File(plugins, "Geyser-Spigot.old.jar")
        val cur = File(plugins, "Geyser-Spigot.jar")
        if (!marker.isFile || !old.isFile || !validJar(old)) { marker.delete(); return false }
        val ok = try {
            cur.delete()
            old.renameTo(cur) || run { old.copyTo(cur, overwrite = true); old.delete(); true }
        } catch (_: Exception) { false }
        marker.delete()
        return ok
    }

    // ---------- 3. 按 server.jar 实际字节码探测 Java 版本 ----------

    /**
     * 从 server.jar 读取所需 Java 主版本：
     * 优先 version.json 的 java_version，其次扫描 .class 主版本号（major = 44 + Java feature）。
     * 结果按 server.jar 大小+修改时间缓存，避免每次启动重复扫描。
     */
    fun requiredJava(serverJar: File): Int {
        val cache = File(serverJar.parentFile, ".required_java")
        val sig = "${serverJar.length()}|${serverJar.lastModified()}"
        try {
            if (cache.isFile) {
                val p = cache.readText().split('|')
                if (p.size == 3 && p[0] == sig) return p[2].toIntOrNull()?.takeIf { it >= 8 } ?: 0
            }
        } catch (_: Exception) {}

        var major = 0
        try {
            ZipFile(serverJar).use { z ->
                val verJson = z.getEntry("version.json") ?: z.getEntry("META-INF/version.json")
                if (verJson != null) {
                    val txt = z.getInputStream(verJson).bufferedReader().use { it.readText() }
                    val jv = Regex("\"java_version\"\\s*:\\s*(\\d+)").find(txt)?.groupValues?.get(1)?.toIntOrNull()
                    if (jv != null && jv >= 8) {
                        saveRequired(cache, sig, jv)
                        return jv
                    }
                }
                val entries = z.entries()
                val deadline = System.currentTimeMillis() + 3000L
                var scanned = 0
                while (entries.hasMoreElements() && scanned < 1200 && System.currentTimeMillis() < deadline) {
                    val e = entries.nextElement()
                    if (!e.name.endsWith(".class")) continue
                    scanned++
                    try {
                        z.getInputStream(e).use { s ->
                            val b = ByteArray(8)
                            if (s.read(b) < 8) return@use
                            if (b[0] == 0xCA.toByte() && b[1] == 0xFE.toByte() &&
                                b[2] == 0xBA.toByte() && b[3] == 0xBE.toByte()) {
                                val m = ((b[6].toInt() and 0xFF) shl 8) or (b[7].toInt() and 0xFF)
                                if (m > major) major = m
                            }
                        }
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}
        val v = if (major >= 52) (major - 44) else 0
        if (v >= 8) saveRequired(cache, sig, v)
        return v
    }

    private fun saveRequired(cache: File, sig: String, v: Int) {
        try { cache.writeText("$sig|$v") } catch (_: Exception) {}
    }

    /** 已安装的 JDK 中选 >= required 的最小版本；没有合适的就返回 required 让上层下载 */
    fun pickJdk(required: Int): Int {
        val opt = File(Store.rootfsDir(), "opt")
        val installed = opt.listFiles().orEmpty().mapNotNull { d ->
            d.name.removePrefix("jdk-").toIntOrNull()
                ?.takeIf { Store.hasJdk(it) }
        }.sorted()
        return installed.firstOrNull { it >= required } ?: required
    }

    /** 设置页展示：基础 5 个 LTS + 已安装的更高版本 + 本机服务端需要的版本 */
    fun knownJdks(): IntArray {
        val set = sortedSetOf(8, 11, 17, 21, 25)
        val opt = File(Store.rootfsDir(), "opt")
        opt.listFiles().orEmpty().forEach { d ->
            d.name.removePrefix("jdk-").toIntOrNull()?.takeIf { it > 0 && Store.hasJdk(it) }?.let { set.add(it) }
        }
        try {
            val arr = Store.loadServers()
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val jar = File(Store.serverDir(s.optString("id")), "server.jar")
                if (jar.isFile) requiredJava(jar).takeIf { it >= 8 }?.let { set.add(it) }
            }
        } catch (_: Exception) {}
        return set.toIntArray()
    }
}
