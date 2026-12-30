package com.mc.fuwuqi

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 服务器核心下载：Paper / Purpur / Vanilla（多源兜底，国内可达优先） */
object Cores {

    const val PAPER = "Paper"; const val PURPUR = "Purpur"; const val VANILLA = "Vanilla"
    const val CROSSPLAY = "互通服"

    const val MANIFEST_V2 = "https://launchermeta.mojang.com/mc/game/version_manifest_v2.json"
    const val MANIFEST_BMCL = "https://bmclapi2.bangbang93.com/version_manifest_v2.json"

    /** APK 出厂兜底版 ViaVersion：运行时会联网自动跟进新版并固化进内置缓存，此值仅用于离线首次启动 */
    const val VIA_VER = "5.13.2"

    /** Geyser 初始化 EncryptionUtils 时必连的 Mojang 登录校验接口（5 秒超时，失败即 disable 插件） */
    const val MOJANG_DISCOVERY = "https://client.discovery.minecraft-services.net/api/v1.0/discovery/MinecraftPE/builds/1.0.0.0"

    private fun arr2list(a: JSONArray): List<String> =
        (0 until a.length()).map { a.getString(it) }

    private fun tryFetch(urls: List<String>): String {
        var last: Exception? = null
        for (u in urls) {
            try { return Dl.fetchText(u) } catch (e: Exception) { last = e }
        }
        throw last ?: RuntimeException("所有源均不可达")
    }

    private fun paperVersions(): List<String> {
        // 参照物同款：fill.papermc.io v3 为主，v2 兜底；两种返回结构都兼容
        try {
            val v3 = tryFetch(listOf("https://fill.papermc.io/v3/projects/paper"))
            val o = JSONObject(v3)
            if (o.has("versions")) {
                val a = o.optJSONArray("versions")
                if (a != null) {
                    if (a.length() > 0 && a.optJSONObject(0) != null)
                        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("version") }
                    return arr2list(a)
                }
                val m = o.getJSONObject("versions")
                val keys = m.keys().asSequence().toList()
                if (keys.isNotEmpty()) return keys.sortedWith { a, b ->
                    val va = parseVer(a); val vb = parseVer(b)
                    for (i in 0 until maxOf(va.size, vb.size)) {
                        val c = (va.getOrNull(i) ?: 0).compareTo(vb.getOrNull(i) ?: 0)
                        if (c != 0) return@sortedWith c
                    }
                    b.compareTo(a)
                }
            }
        } catch (_: Exception) {}
        return try {
            val v2 = tryFetch(listOf(
                "https://api.papermc.io/v2/projects/paper",
                "https://fill.papermc.io/v2/projects/paper"))
            arr2list(JSONObject(v2).getJSONArray("versions")).reversed()
        } catch (e: Exception) { emptyList() }
    }

    private fun parseVer(v: String): List<Int> =
        v.split('.').map { it.replace(Regex("[^0-9].*"), "").toIntOrNull() ?: 0 }

    private fun purpurVersions(): List<String> = try {
        arr2list(JSONObject(tryFetch(listOf(
            "https://api.purpurmc.org/v2/purpur",
            "https://purpurmc.org/api/v2/purpur"))).getJSONArray("versions")).reversed()
    } catch (e: Exception) { emptyList() }

    private fun vanillaVersions(): List<String> = try {
        val mf = JSONObject(tryFetch(listOf(MANIFEST_V2, MANIFEST_BMCL)))
        val a = mf.getJSONArray("versions")
        (0 until a.length()).mapNotNull {
            val o = a.optJSONObject(it) ?: return@mapNotNull null
            if (o.optString("type") == "release") o.optString("id") else null
        }
    } catch (e: Exception) { emptyList() }

    /** Bukkit 系核心才支持 Paper 插件 */
    fun isBukkitLike(core: String): Boolean =
        core.equals(PAPER, true) || core.equals(CROSSPLAY, true) || core.equals(PURPUR, true)

    fun list(core: String): List<String> = when (core) {
        PAPER, CROSSPLAY -> paperVersions().asReversed()
        PURPUR -> purpurVersions()
        else -> vanillaVersions()
    }

    /** 下载 server.jar 到 dir；返回文件 */
    fun download(core: String, version: String, dir: File, cb: (String) -> Unit): File {
        dir.mkdirs()
        val jar = File(dir, "server.jar")
        var urls: List<String> = when (core) {
            PAPER, CROSSPLAY -> {
                cb("查询 Paper $version 构建号 …")
                val l = mutableListOf<String>()
                // 1) v2 API
                try {
                    val p2 = tryFetch(listOf(
                        "https://api.papermc.io/v2/projects/paper/versions/$version",
                        "https://fill.papermc.io/v2/projects/paper/versions/$version"))
                    val builds = JSONObject(p2).getJSONArray("builds")
                    val b = builds.getString(builds.length() - 1)
                    l.add("https://api.papermc.io/v2/projects/paper/versions/$version/builds/$b/downloads/paper-$version-$b.jar")
                } catch (_: Exception) {}
                // 2) fill v3 API（downloads 是 list，取 primary）
                try {
                    val v3 = tryFetch(listOf(
                        "https://fill.papermc.io/v3/projects/paper/versions/$version/builds/latest"))
                    val o = JSONObject(v3)
                    val dl = o.optJSONObject("downloads")
                    if (dl != null) {
                        // fill v3 结构：downloads = { "server:default": { url, sha256, ... } }
                        val u = dl.optJSONObject("server:default")?.optString("url")
                            ?: dl.optJSONObject(dl.keys().next())?.optString("url") ?: ""
                        if (u.isNotEmpty()) l.add(u)
                    }
                } catch (_: Exception) {}
                // 兜底：fill v2 API
                try {
                    if (l.isEmpty()) {
                        val b = JSONObject(tryFetch(listOf(
                            "https://fill.papermc.io/v3/projects/paper/versions/$version/builds")))
                        val arr = b.getJSONArray("builds")
                        val last = arr.getJSONObject(0)
                        val u2 = last.getJSONObject("downloads").getJSONObject("server:default").getString("url")
                        if (u2.isNotEmpty()) l.add(u2)
                    }
                } catch (_: Exception) {}
                if (l.isEmpty() && core == CROSSPLAY) {
                    throw RuntimeException("互通服需要 Paper 内核（Geyser 插件依赖它），Paper 尚未发布 $version 的构建。请改选 1.21.x 等已有构建的版本。")
                }
                require(l.isNotEmpty()) { "Paper 构建查询失败" }
                l
            }
            PURPUR -> {
                cb("查询 Purpur $version 构建号 …")
                val latest = JSONObject(tryFetch(listOf(
                    "https://api.purpurmc.org/v2/purpur/$version",
                    "https://purpurmc.org/api/v2/purpur/$version")))
                    .optJSONObject("build")?.optString("latest") ?: "latest"
                listOf(
                    "https://api.purpurmc.org/v2/purpur/$version/$latest/download",
                    "https://purpurmc.org/api/v2/purpur/$version/$latest/download")
            }
            else -> {
                cb("查询 Mojang $version …")
                val mf = JSONObject(tryFetch(listOf(MANIFEST_V2, MANIFEST_BMCL)))
                var vurl = ""
                val arr = mf.getJSONArray("versions")
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    if (o.optString("id") == version) { vurl = o.optString("url"); break }
                }
                require(vurl.isNotEmpty()) { "未找到版本 $version" }
                // 版本 json 双路（bmclapi 域名替换）
                val vj = JSONObject(tryFetch(listOf(vurl,
                    vurl.replace("launchermeta.mojang.com", "bmclapi2.bangbang93.com")
                        .replace("piston-meta.mojang.com", "bmclapi2.bangbang93.com"))))
                val du = vj.getJSONObject("downloads").getJSONObject("server").getString("url")
                // 下载双路：官方 piston-data + bmclapi
                listOf(du,
                    du.replace("piston-data.mojang.com", "bmclapi2.bangbang93.com"),
                    du.replace("launchermeta.mojang.com", "bmclapi2.bangbang93.com"))
            }
        }
        var last: Exception? = null
        for (u in urls) {
            try {
                Dl.download(u, jar) { cur, tot ->
                    cb("下载核心 ${Container.fmt(cur)}" + (if (tot > 0) " / ${Container.fmt(tot)}" else ""))
                }
                return jar
            } catch (e: Exception) { last = e }
        }
        throw last ?: RuntimeException("核心下载失败")
    }

    /** 动态查询 Geyser master 支持的 Java 版本（来自 MCProtocolLib 源码，发新 build 适配后自动更新） */
    fun geyserSupportedJava(): List<String> = try {
        val src = tryFetch(listOf(
            "https://gh-proxy.com/https://raw.githubusercontent.com/GeyserMC/MCProtocolLib/master/protocol/src/main/java/org/geysermc/mcprotocollib/protocol/codec/MinecraftCodec.java",
            "https://raw.githubusercontent.com/GeyserMC/MCProtocolLib/master/protocol/src/main/java/org/geysermc/mcprotocollib/protocol/codec/MinecraftCodec.java"))
        val all = Regex("minecraftVersion\\(\"([^\"]+)\"\\)").findAll(src).toList()
        listOf(all.last().groupValues[1])
    } catch (e: Exception) { listOf("26.3") }

    /** 互通插件解析结果 */
    data class Crossplay(val bedrockVersion: String?, val geyserVersion: String?)

    // 版本解析结果缓存（key = jar 路径|大小|修改时间），避免反复读几十 MB 的 jar
    private val bvCache = HashMap<String, String?>()

    /**
     * Geyser 插件对应的基岩版版本。
     *
     * Geyser 的 jar 里每个基岩协议都带一个 `Bedrock_vXXXX.class`，类里写着自己对应的
     * Minecraft 版本串（如 1.26.60）；取其中最大的一个，就是这版 Geyser 支持的基岩端版本。
     * 实测与服务器 RakNet pong 回报的版本一致（1.26.60 ↔ 协议 2225），所以不需要联网、
     * 也不需要先启动服务器。
     */
    fun bedrockVersion(jar: File): String? {
        if (!jar.isFile || jar.length() < 1024) return null
        val key = "${jar.absolutePath}|${jar.length()}|${jar.lastModified()}"
        synchronized(bvCache) { bvCache[key]?.let { return it } }
        val v = try {
            java.util.zip.ZipFile(jar).use { z ->
                var best: String? = null
                val nameRe = Regex("""^Bedrock_v\d+(_hotfix\d+)?\.class$""")
                val verRe = Regex("""1\.\d{1,2}\.\d{1,2}""")
                for (e in z.entries()) {
                    if (!nameRe.matches(e.name.substringAfterLast('/'))) continue
                    val s = String(z.getInputStream(e).readBytes(), Charsets.ISO_8859_1)
                    for (m in verRe.findAll(s)) {
                        if (best == null || verCmp(m.value, best) > 0) best = m.value
                    }
                }
                best
            }
        } catch (_: Exception) { null }
        synchronized(bvCache) { bvCache[key] = v }
        return v
    }

    /** Geyser 插件自身版本（BuildData 里的 2.12.1-b1279），解析不到就返回 null */
    fun geyserVersion(jar: File): String? = try {
        if (!jar.isFile) null else java.util.zip.ZipFile(jar).use { z ->
            val e = z.getEntry("org/geysermc/geyser/BuildData.class") ?: return null
            val s = String(z.getInputStream(e).readBytes(), Charsets.ISO_8859_1)
            Regex("""\d+\.\d+\.\d+-b\d+""").find(s)?.value
        }
    } catch (_: Exception) { null }

    /**
     * 这版 Geyser 在手机（linux aarch64）上能否真正跑 NetherNet。
     * 只查「有没有 nethernet 类」不够——旧 master 构建（如 b1240）有类但没带
     * linux-glibc-aarch64 的 libdatachannel 原生库，启动时 WebRTC 加载失败
     * （"NetherNet will not start! ... libdatachannel.so.0: cannot open shared object file"），
     * NetherNet 起不来基岩就进不去。这里直接查 jar 里是否打包了 aarch64 原生库。
     */
    fun supportsNetherNet(jar: File): Boolean = try {
        jar.isFile && java.util.zip.ZipFile(jar).use { z ->
            z.getEntry("linux-glibc-aarch64/native/libdatachannel-java.so") != null
        }
    } catch (_: Exception) { false }

    /**
     * 基岩 26.60（2026-10-29 官方网络迁移）起客户端从 RakNet 改走 NetherNet，
     * 只认支持 nethernet 的 Geyser。启动前自动补齐 Geyser / Floodgate 插件，
     * 已装合格版本保留，缺 aarch64 WebRTC 库时才替换。
     */
    fun ensureModernGeyser(dir: File, cb: (String) -> Unit) {
        AutoUpdate.ensureLatestGeyser(dir, cb)
    }

    /** 版本号按数值逐段比较（1.26.60 > 1.9.0） */
    fun verCmp(a: String, b: String): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = (x.getOrNull(i) ?: 0) - (y.getOrNull(i) ?: 0)
            if (d != 0) return d
        }
        return 0
    }

    /** 本机任意一个互通服里已装好的 Geyser 插件（用于创建前预显示基岩版版本） */
    fun installedGeyserJar(): File? {
        val arr = try { Store.loadServers() } catch (_: Exception) { return null }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("core") != CROSSPLAY) continue
            val f = File(Store.serverDir(o.optString("id")), "plugins/Geyser-Spigot.jar")
            if (f.isFile) return f
        }
        return null
    }

    /** 互通服：自动获取 ViaVersion / Geyser / Floodgate，并写入 Geyser 与 Floodgate 配置 */
    fun installCrossplayPlugins(dir: File, onlineMode: Boolean, javaPort: Int, cb: (String) -> Unit): Crossplay {
        val plugins = File(dir, "plugins").apply { mkdirs() }
        File(plugins, "Geyser-Spigot").mkdirs()
        val gjar = File(plugins, "Geyser-Spigot.jar")
        ensureViaVersion(dir, cb)
        AutoUpdate.ensureLatestGeyser(dir, cb)
        // 账号绑定：仅在线模式获取官方 SQLite 扩展并开启 /linkaccount；离线模式不需要
        ensureFloodgateLinking(dir, onlineMode, cb)
        // server.properties 由创建流程按用户配置写入（含 online-mode），这里只写 Geyser 的 config.yml
        // 信令地址必须显式给本机局域网 IP：留空时 Geyser 会通告 STUN 探到的公网地址，
        // 手机在 Wi-Fi NAT 后面没有端口转发，基岩客户端连过去就是 Terracotta / InitialConnection-149
        ensureCrossplayConfig(dir, onlineMode, javaPort, ServerManager.localIps())
        val bv = bedrockVersion(gjar)
        val gv = geyserVersion(gjar)
        val verLine = if (bv != null) "，对应基岩版 $bv" else ""
        cb(if (onlineMode)
            "互通配置已写入$verLine：基岩玩家需 Xbox 验证（名字带 . 前缀），可公开 IP"
        else
            "互通配置已写入$verLine：离线模式，任何人可直接进，严禁公开 IP")
        return Crossplay(bv, gv)
    }

    /**
     * ViaVersion 版本桥接：自动获取官方最新版（带内置副本替换与离线兜底），
     * 保证 plugins/ 下只保留一份可用 jar。
     */
    fun ensureViaVersion(dir: File, cb: (String) -> Unit): Boolean =
        AutoUpdate.ensureLatestViaVersion(dir, cb)

    /**
     * 教程同款：Floodgate 本地 SQLite 数据库，Java/基岩账号绑定（数据互通）。
     * 仅在线模式（正版验证）需要从 GeyserMC 官方 floodgatedb 自动获取 SQLite 扩展；
     * 离线模式不需要 /linkaccount 绑定，不下载扩展且关闭 enable-own-linking。
     */
    fun ensureFloodgateLinking(dir: File, onlineMode: Boolean, cb: (String) -> Unit) {
        val fgDir = File(dir, "plugins/floodgate").apply { mkdirs() }
        val ready = if (onlineMode) AutoUpdate.ensureFloodgateSqlite(dir, cb) else false
        val f = File(fgDir, "config.yml")
        var t = if (f.isFile && f.length() > 0L) f.readText() else "player-link:\n"
        t = patchSection(t, "player-link", "enabled", "true")
        t = patchSection(t, "player-link", "require-link", "false")
        t = patchSection(t, "player-link", "allowed", "true")
        t = patchSection(t, "player-link", "enable-own-linking", if (ready) "true" else "false")
        t = patchSection(t, "player-link", "type", "sqlite")
        t = patchSection(t, "player-link", "enable-global-linking", "true")
        f.writeText(t)
        if (ready) cb("账号绑定已开启：游戏内 /linkaccount 可绑定 Java 与基岩账号共享数据")
    }

    /**
     * Geyser 2.x 的配置骨架。
     *
     * 注意（2026-11 线上问题复盘，v1.0-87）：
     * - auth-type 在 Geyser 2.x 里属 java 段，写成顶层键会被整段丢弃，Geyser 退回 online，
     *   基岩玩家于是被要求用 Java 正版账号登录，表现就是"开了互通但基岩版进不去"。
     * - Geyser 最新构建已把 transport 的 `raknet` 单通道值移除（启动时警告
     *   "The raknet-only transport has now been REMOVED!" 并强制转 NetherNet），
     *   合法值只剩 nethernet / both。而旧构建（b1240 时期）没带 linux-aarch64 的 WebRTC
     *   原生库，NetherNet 在手机上必然启动失败 → 两条通道全断 → 基岩版必进不去。
     * - 现在配 transport: both（RakNet + NetherNet 双开）：
     *   1.26.45 等老客户端走 RakNet（UDP 19132）稳定直连；
     *   1.26.60 等新客户端走 NetherNet（TCP 19132 信令 + UDP 19133 WebRTC）。
     *   both 模式下 RakNet 与 NetherNet 各需一个独立 UDP 端口，故 webrtc-port: 19133。
     * - java.port 必须跟随用户实际设置的 Java 端口，否则改了端口后 Geyser 连不上后端。
     */
    fun crossplayConfig(onlineMode: Boolean, javaPort: Int, advertiseIps: List<String> = emptyList()): String {
        val ips = advertiseIps.filter { it.isNotBlank() && it != "127.0.0.1" }
        val adv = if (ips.isEmpty()) "[]" else ips.joinToString(", ", "[", "]") { "\"$it\"" }
        return "bedrock:\n" +
        "  address: 0.0.0.0\n" +
        "  port: 19132\n" +
        "  webrtc-port: 19133\n" +
        "  transport: both\n" +
        "  clone-remote-port: false\n" +
        "  signaling:\n" +
        "    mode: builtin\n" +
        "    advertise-addresses: $adv\n" +
        "java:\n" +
        "  address: 127.0.0.1\n" +
        "  port: $javaPort\n" +
        "  auth-type: ${if (onlineMode) "floodgate" else "offline"}\n" +
        "advanced:\n" +
        "  floodgate-key-file: ../floodgate/key.pem\n"
    }

    /** 确保 Geyser 配置存在且关键项正确：新建的服写全量，老版本建过的服就地改几行，不覆盖用户自定义 */
    fun ensureCrossplayConfig(dir: File, onlineMode: Boolean, javaPort: Int, advertiseIps: List<String> = emptyList()) {
        val gdir = File(dir, "plugins/Geyser-Spigot").apply { mkdirs() }
        val f = File(gdir, "config.yml")
        val auth = if (onlineMode) "floodgate" else "offline"
        if (!f.isFile || f.length() == 0L) {
            f.writeText(crossplayConfig(onlineMode, javaPort, advertiseIps))
            return
        }
        var t = f.readText()
        // 老版本 App 写的配置：顶层 remote/auth-type 段（Geyser 2.x 不认），整份重写
        if (!Regex("(?m)^java:\\s*$").containsMatchIn(t)) {
            f.writeText(crossplayConfig(onlineMode, javaPort, advertiseIps))
            return
        }
        t = patchSection(t, "bedrock", "port", "19132")
        // transport: both —— 最新 Geyser 已移除 raknet 单通道值；both 下老客户端走 RakNet(UDP 19132)、
        // 新客户端走 NetherNet(WebRTC UDP 19133)。webrtc-port 必须与 port 不同，否则 Geyser 启动报错
        t = patchSection(t, "bedrock", "transport", "both")
        t = patchSection(t, "bedrock", "webrtc-port", "19133")
        t = patchSection(t, "bedrock", "clone-remote-port", "false")
        // signaling 段：NetherNet 客户端靠它找到服务器；通告本机局域网 IP，
        // 留空时 Geyser 走 STUN 探公网地址，NAT 后必连不上
        t = ensureSignalingBlock(t)
        t = patchSignalingAddress(t, advertiseIps)
        t = patchSection(t, "java", "address", "127.0.0.1")
        t = patchSection(t, "java", "port", javaPort.toString())
        t = patchSection(t, "java", "auth-type", auth)
        f.writeText(t)
    }

    /**
     * 把 bedrock.signaling.advertise-addresses 固定成本机局域网地址。
     *
     * 这是 NetherNet 的关键一步：客户端先走 TCP 信令问"服务器在哪"，服务端回一个地址，
     * 客户端再连那个地址的 UDP（webrtc-port）。通告值不带端口时客户端自动用 NetherNet UDP 端口。
     * 地址留空时 Geyser 会用 STUN 探到的公网地址，
     * 家用/热点网络通常没有端口转发 → 客户端连公网地址必然失败 → 报 Terracotta / 149。
     */
    internal fun patchSignalingAddress(text: String, addrs: List<String>): String {
        val valid = addrs.filter { it.isNotBlank() && it != "127.0.0.1" }
        if (valid.isEmpty()) return text
        val adv = valid.joinToString(", ", "[", "]") { "\"$it\"" }
        val lines = text.lines().toMutableList()
        val sig = lines.indexOfFirst { it.trimEnd() == "  signaling:" }
        if (sig < 0) return text
        // signaling 段范围：后续非空且不是四空格缩进的行即为段结束
        var end = lines.size
        for (i in sig + 1 until lines.size) {
            val l = lines[i]
            if (l.isNotBlank() && !l.startsWith("    ")) { end = i; break }
        }
        val at = (sig + 1 until end).firstOrNull { lines[it].trimStart().startsWith("advertise-addresses:") }
        if (at == null) {
            lines.add(sig + 1, "    advertise-addresses: $adv")
            return lines.joinToString("\n")
        }
        // 旧值可能是 []，也可能是多行列表，一并清掉
        var stop = at + 1
        while (stop < end && lines[stop].trimStart().startsWith("-")) stop++
        lines[at] = "    advertise-addresses: $adv"
        if (stop > at + 1) lines.subList(at + 1, stop).clear()
        return lines.joinToString("\n")
    }

    /**
     * 老配置里可能没有 signaling 段（早期 Geyser 没有这个键），补一份最小可用骨架。
     * 已有该段则原样保留，交给 patchSignalingAddress 只改地址那一行。
     */
    internal fun ensureSignalingBlock(text: String): String {
        if (text.lines().any { it.trimEnd() == "  signaling:" }) return text
        val lines = text.lines().toMutableList()
        val bed = lines.indexOfFirst { it.trimEnd() == "bedrock:" }
        if (bed < 0) return text
        var end = lines.size
        for (i in bed + 1 until lines.size) {
            val l = lines[i]
            if (l.isNotBlank() && !l.startsWith(" ")) { end = i; break }
        }
        var ins = bed + 1
        for (i in bed + 1 until end) if (lines[i].startsWith(" ")) ins = i + 1
        lines.addAll(ins, listOf(
            "  signaling:",
            "    mode: builtin",
            "    advertise-addresses: []"))
        return lines.joinToString("\n")
    }

    /** 从 YAML 某一段里删掉某个键（键不存在则原样返回） */
    internal fun removeKey(text: String, section: String, key: String): String {
        val lines = text.lines().toMutableList()
        val sec = lines.indexOfFirst { it.trimEnd() == "$section:" }
        if (sec < 0) return text
        var end = lines.size
        for (i in sec + 1 until lines.size) {
            val l = lines[i]
            if (l.isNotEmpty() && !l[0].isWhitespace() && !l.startsWith("#")) { end = i; break }
        }
        val idx = (sec + 1 until end).firstOrNull { lines[it].trimStart().startsWith("$key:") }
        if (idx != null) lines.removeAt(idx)
        return lines.joinToString("\n")
    }

    /** 整段删掉某个顶层/二级 YAML 段（段不存在则原样返回） */
    internal fun removeSection(text: String, section: String): String {
        val lines = text.lines().toMutableList()
        val sec = lines.indexOfFirst { it.trimEnd() == "  $section:" || it.trimEnd() == "$section:" }
        if (sec < 0) return text
        var end = lines.size
        for (i in sec + 1 until lines.size) {
            val l = lines[i]
            if (l.isNotBlank() && !l.startsWith(" ")) { end = i; break }
        }
        lines.subList(sec, end).clear()
        return lines.joinToString("\n")
    }

    /** 只改 YAML 里某一段（两空格缩进）下的某个键；键不存在则插到该段最后一个缩进行之后 */
    internal fun patchSection(text: String, section: String, key: String, value: String): String {
        val lines = text.lines().toMutableList()
        val sec = lines.indexOfFirst { it.trimEnd() == "$section:" }
        if (sec < 0) return text
        var end = lines.size
        for (i in sec + 1 until lines.size) {
            val l = lines[i]
            if (l.isNotEmpty() && !l[0].isWhitespace() && !l.startsWith("#")) { end = i; break }
        }
        val idx = (sec + 1 until end).firstOrNull { lines[it].trimStart().startsWith("$key:") }
        if (idx != null) {
            lines[idx] = "  $key: $value"
        } else {
            var ins = sec + 1
            for (i in sec + 1 until end) if (lines[i].startsWith(" ")) ins = i + 1
            lines.add(ins, "  $key: $value")
        }
        return lines.joinToString("\n")
    }



    /** 启动前探测 Geyser 依赖的 Mojang 登录校验接口是否可达（App 侧网络栈，3 秒超时） */
    fun mojangDiscoveryReachable(): Boolean = try {
        val c = java.net.URL(MOJANG_DISCOVERY).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 3000
        c.readTimeout = 3000
        c.requestMethod = "GET"
        c.setRequestProperty("Accept", "application/json")
        c.inputStream.use { it.readBytes().isNotEmpty() }
    } catch (_: Exception) {
        false
    }

    /** YAML 里 advanced -> bedrock -> key 的当前值（不存在返回 null） */
    internal fun advancedBedrockFlag(text: String, key: String): String? {
        val lines = text.lines()
        val adv = lines.indexOfFirst { it.trimEnd() == "advanced:" }
        if (adv < 0) return null
        var advEnd = lines.size
        for (i in adv + 1 until lines.size) {
            val l = lines[i]
            if (l.isNotBlank() && !l[0].isWhitespace() && !l.startsWith("#")) { advEnd = i; break }
        }
        val bed = (adv + 1 until advEnd).firstOrNull { lines[it].trimEnd() == "  bedrock:" } ?: return null
        var bedEnd = advEnd
        for (i in bed + 1 until advEnd) {
            val l = lines[i]
            if (l.isNotBlank() && !l.startsWith("    ") && !l.trimStart().startsWith("#")) { bedEnd = i; break }
        }
        return (bed + 1 until bedEnd).firstOrNull { lines[it].trimStart().startsWith("$key:") }
            ?.let { lines[it].substringAfter(":").trim().substringBefore(" #").trim() }
    }

    /** 设置 YAML 里 advanced -> bedrock -> key；兼容 App 精简骨架与 Geyser 自动生成的完整 config.yml */
    internal fun setAdvancedBedrockFlag(text: String, key: String, value: String): String {
        val lines = text.lines().toMutableList()
        val adv = lines.indexOfFirst { it.trimEnd() == "advanced:" }
        if (adv < 0) return text.trimEnd() + "\nadvanced:\n  bedrock:\n    $key: $value\n"
        var advEnd = lines.size
        for (i in adv + 1 until lines.size) {
            val l = lines[i]
            if (l.isNotBlank() && !l[0].isWhitespace() && !l.startsWith("#")) { advEnd = i; break }
        }
        val bed = (adv + 1 until advEnd).firstOrNull { lines[it].trimEnd() == "  bedrock:" }
        if (bed == null) {
            var ins = adv + 1
            for (i in adv + 1 until advEnd) if (lines[i].startsWith(" ")) ins = i + 1
            lines.addAll(ins, listOf("  bedrock:", "    $key: $value"))
            return lines.joinToString("\n")
        }
        var bedEnd = advEnd
        for (i in bed + 1 until advEnd) {
            val l = lines[i]
            if (l.isNotBlank() && !l.startsWith("    ") && !l.trimStart().startsWith("#")) { bedEnd = i; break }
        }
        val idx = (bed + 1 until bedEnd).firstOrNull { lines[it].trimStart().startsWith("$key:") }
        if (idx != null) {
            lines[idx] = "    $key: $value"
        } else {
            var ins = bed + 1
            for (i in bed + 1 until bedEnd) if (lines[i].startsWith("    ")) ins = i + 1
            lines.add(ins, "    $key: $value")
        }
        return lines.joinToString("\n")
    }
}