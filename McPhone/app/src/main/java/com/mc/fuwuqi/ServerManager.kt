package com.mc.fuwuqi

import android.os.Environment
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/**
 * 服务器进程管理：proot 跑 java。
 * 单例持有当前运行中的服（同一时间一个），控制台输出环形缓冲。
 */
object ServerManager {
    private val backupHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var backupRunnable: Runnable? = null
    private val KEEP = 5

    private var proc: Process? = null
    @Volatile private var userStop = false
    @Volatile private var restartCount = 0
    @Volatile private var lastCrashMs = 0L
    // 崩溃自动重启前置位：让紧随的 start() 不重置 restartCount（否则连续崩溃计数永远到不了上限）
    @Volatile private var keepCrashCount = false
    @Volatile private var lastCtx: android.content.Context? = null
    @Volatile private var gen = 0                 // 每次启动/停止自增，隔离旧进程的输出泵，避免误判崩溃重启
    @Volatile private var stopDone: CountDownLatch? = null
    private var stdin: PrintWriter? = null

    @Volatile var runningId: String? = null
        private set
    @Volatile var starting: Boolean = false
        private set

    private val buf = StringBuilder()
    private val listeners = mutableListOf<(String) -> Unit>()
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    const val MAX_BUF = 100_000

    fun onLine(cb: (String) -> Unit) { synchronized(listeners) { listeners.add(cb) } }
    fun offLine(cb: (String) -> Unit) { synchronized(listeners) { listeners.remove(cb) } }

    /**
     * 清除 ANSI 颜色/光标转义（CSI/OSC）与控制字符。
     * Paper 的 log4j 即使给了 -Dterminal.ansi=false 仍可能吐出 \u001B[33;1m 这类颜色码，
     * 直接显示在 TextView 里会变成「□[33;1m」；这里在进缓冲与落盘前统一清洗。
     */
    private val ansiRe = Regex(
        "\u001B\\[[0-9;?]*[ -/]*[@-~]|\u001B\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)|\u001B[@-Z\\-_]"
    )
    private fun cleanLine(s: String): String =
        ansiRe.replace(s, "").replace('\r', ' ')
            .filter { it >= ' ' || it == '\t' }

    private fun emit(s: String) {
        val line = cleanLine(s)
        synchronized(buf) {
            buf.append(line).append('\n')
            if (buf.length > MAX_BUF) buf.delete(0, buf.length - MAX_BUF)
        }
        val snapshot = synchronized(listeners) { listeners.toList() }
        snapshot.forEach { try { it(line) } catch (_: Exception) {} }
    }

    fun consoleText(): String = synchronized(buf) { buf.toString() }

    fun logLine(s: String) { emit(s) }
    fun serverPid(): Int? = try {
        val p = proc ?: return null
        val f = p.javaClass.getDeclaredField("pid"); f.isAccessible = true; f.getInt(p)
    } catch (_: Exception) { null }

    private fun notifyCrash(ctx: android.content.Context?, restarting: Boolean) {
        try {
            val c = ctx ?: return
            val nm = c.getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            nm.createNotificationChannel(android.app.NotificationChannel("crash", "服务器崩溃", android.app.NotificationManager.IMPORTANCE_DEFAULT))
            val b = android.app.Notification.Builder(c, "crash")
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(if (restarting) "⚠️ 服务器崩溃" else "⚠️ 服务器反复崩溃")
                .setContentText(if (restarting) "正在自动重启…" else "已停止自动重启，请检查内存/插件")
                .setAutoCancel(true)
            nm.notify(3001, b.build())
        } catch (_: Exception) {}
    }
    fun isRunning(id: String): Boolean = runningId == id && proc?.isAlive == true

    /**
     * 本机局域网 IPv4。
     *
     * 优先 Wi-Fi / 热点接口：蜂窝接口（rmnet/ccmni/pdp）拿到的是运营商内网地址，
     * 局域网里的玩家根本连不上；VPN（tun/ppp）同理。这个地址既用于界面上显示，
     * 也写进 Geyser 的 signaling.advertise-addresses —— 基岩客户端就是照它去连的。
     */
    fun localIp(): String = localIps().firstOrNull() ?: ""

    /**
     * 收集本机所有「局域网可达」的 IPv4 地址（Wi-Fi / 热点 / 以太网 / p2p 等），
     * 排除回环、蜂窝（rmnet/ccmni/pdp）和 VPN（tun/tap/ppp）。
     * NetherNet 走 WebRTC，客户端需要拿到一个它在自己网络栈里能路由到的地址；
     * 同机自连、同 WiFi 另一台设备、开了热点的场景，各自对应的就是这些地址之一。
     * 注意：绝不要把 127.0.0.1 放进 advertise —— WebRTC/ICE 会排除 loopback 候选，
     * 写进去反而让所有玩家（含本机）握手超时。
     */
    fun localIps(): List<String> {
        val out = LinkedHashSet<String>()
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()) {
                if (!ni.isUp || ni.isLoopback) continue
                val n = ni.name.lowercase()
                if (n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("pdp") ||
                    n.startsWith("tun") || n.startsWith("tap") || n.startsWith("ppp") ||
                    n.startsWith("dummy")) continue
                for (ia in ni.inetAddresses) {
                    if (ia.isLoopbackAddress || ia !is Inet4Address) continue
                    val ip = ia.hostAddress ?: continue
                    if (ip.startsWith("169.254.")) continue
                    out.add(ip)
                }
            }
        } catch (e: Exception) {}
        return out.toList()
    }

    private fun applyProotEnv(pb: ProcessBuilder, appCtx: android.content.Context, loader: String) {
        pb.environment()["HOME"] = "/root"
        pb.environment()["PATH"] = "/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin"
        pb.environment()["LANG"] = "C.UTF-8"
        pb.environment()["LC_ALL"] = "C.UTF-8"
        pb.environment()["TERM"] = "xterm-256color"
        pb.environment()["PROOT_TMP_DIR"] = Store.runDir.absolutePath
        pb.environment()["PROOT_LOADER"] = loader
        pb.environment()["PROOT_DONT_POLLUTE_ROOTFS"] = "1"
        pb.environment()["PROOT_NO_SECCOMP"] = "1"
        pb.environment()["LD_LIBRARY_PATH"] = appCtx.applicationInfo.nativeLibraryDir
    }

    /** 启动（异步，进度经 cb 回调）。成功回调 "OK"，失败回调 "ERR:xxx" */
    fun start(ctx: android.content.Context, srv: JSONObject, cb: (String) -> Unit) {
        userStop = false
        // 崩溃自动重启路径已提前置 keepCrashCount=true，此处保留计数；用户手动启动则清零
        if (keepCrashCount) keepCrashCount = false else restartCount = 0
        lastCtx = ctx
        val sid = srv.optString("id")
        // 若已有服务器在跑，直接返回，不注册任何备份任务
        if (runningId != null || starting) { cb("ERR:已有服务器在运行"); return }
        // 快速点「停止」后立刻点「启动」：等上一次强杀收尾完成，避免新旧进程抢端口与 wakeLock
        stopDone?.let { try { it.await(3, TimeUnit.SECONDS) } catch (_: Exception) {} }
        starting = true
        // 崩溃自动重启/重复 start 会再次走到这里：先移除旧 periodic，保证任意时刻最多一个，
        // 否则旧的 periodic 因自身无条件 postDelayed 会永久每 30 分钟触发，停服后也不停。
        backupRunnable?.let { backupHandler.removeCallbacks(it) }
        val periodic = object : Runnable {
            override fun run() {
                if (userStop) return  // 用户已停服，不再续期
                if (isRunning(sid)) autoBackup(sid)
                backupHandler.postDelayed(this, 30 * 60 * 1000L)
            }
        }
        backupRunnable = periodic
        backupHandler.postDelayed(periodic, 30 * 60 * 1000L)
        Store.initInternal(ctx.applicationContext)
        Thread {
            try {
                val appCtx = ctx.applicationContext
                // Android 17 targetSdk 37：默认阻断本地网络，需 ACCESS_LOCAL_NETWORK。
                // 没授权时 Java 服仍可启动，但局域网/基岩客户端连不上，先明确提示。
                if (android.os.Build.VERSION.SDK_INT >= 37 &&
                    appCtx.checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") !=
                    android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    emit("· [Android 17] 未授予「局域网访问」权限，同 WiFi 与基岩版将无法连入；请在系统设置→应用权限中开启")
                }
                if (!Container.hasProot(appCtx)) throw RuntimeException("proot 未就绪")
                if (!Store.hasRootfs()) {
                    Container.ensureRootfs(appCtx) { emit("· $it") }
                } else {
                    Container.ensureRootfsLibs(appCtx) { emit("· $it") }
                }
                val dir = Store.serverDir(srv.optString("id"))
                dir.mkdirs()
                val serverJar = File(dir, "server.jar")
                if (!serverJar.isFile) throw RuntimeException("server.jar 缺失")
                // 不再按 MC 版本号硬编码 Java：直接读 server.jar 的 version.json / class 主版本，
                // 在已安装 JDK 中选 >= 所需版本的最小者，没有就在线下载对应 JDK（含未来 26+）。
                val required = AutoUpdate.requiredJava(serverJar)
                val jv = if (required >= 8) AutoUpdate.pickJdk(required)
                         else srv.optInt("javaVersion", Container.javaForMc(srv.optString("mcVersion")))
                if (required >= 8) emit("· 探测到服务端需要 Java $required，选用 Java $jv")
                if (!Store.hasJdk(jv)) Container.downloadJdk(jv) { emit("· $it") }
                // eula + 默认配置
                val eula = File(dir, "eula.txt")
                if (!eula.exists()) eula.writeText("#Auto\neula=true\n")
                val props = File(dir, "server.properties")
                if (!props.exists()) {
                    val custom = srv.optJSONObject("props")
                    if (custom != null) {
                        props.writeText(custom.keys().asSequence().joinToString("\n") { "$it=${custom.optString(it)}" } + "\n")
                    }
                }
                if (!props.exists()) {
                    props.writeText("server-port=${srv.optInt("port", 25565)}\n" +
                        "motd=${srv.optString("motd", "A Minecraft Server")}\n" +
                        "max-players=${srv.optInt("maxPlayers", 5)}\n" +
                        "online-mode=${srv.optBoolean("onlineMode", false)}\n" +
                        "difficulty=${srv.optString("difficulty", "easy")}\ngamemode=${srv.optString("gamemode", "survival")}\nenable-rcon=false\nspawn-protection=0\nview-distance=6\nsimulation-distance=4\nsync-chunk-writes=false\nuse-native-transport=true\nnetwork-compression-threshold=256\nmax-tick-time=-1\n")
                }
                // Paper/Purpur/互通服：关掉 watchdog 与 spark 后台采样，消除 proot 下的假死 dump 与 NaN 刷屏
                if (Cores.isBukkitLike(srv.optString("core"))) {
                    try {
                        val p = File(dir, "server.properties")
                        if (p.isFile) {
                            val txt = p.readText()
                            val tick = Regex("(?m)^max-tick-time\\s*=.*$")
                            val patched = if (tick.containsMatchIn(txt))
                                tick.replace(txt, "max-tick-time=-1")
                            else txt.trimEnd('\n') + "\nmax-tick-time=-1\n"
                            if (patched != txt) p.writeText(patched)
                        }
                        // spark 后台分析器读 /proc 内存指标在 proot 下会得到 NaN，
                        // 每 5 秒抛 NumberFormatException: Infinite or NaN；关掉后台采样，手动 /spark 仍可用
                        val sc = File(File(dir, "plugins/spark").apply { mkdirs() }, "config.json")
                        if (!sc.isFile || !sc.readText().contains("\"backgroundProfiler\"") ||
                            !sc.readText().contains("false")) {
                            sc.writeText("{\n  \"_header\": \"spark configuration file - https://spark.lucko.me/docs/Configuration\",\n  \"backgroundProfiler\": false\n}\n")
                        }
                    } catch (_: Exception) {}
                }
                // 互通服：每次启动校正 Geyser 配置（老版本 App 建的服会写成 Geyser 2.x 不认的旧键名）
                if (srv.optString("core") == Cores.CROSSPLAY) {
                    try {
                        // 基岩 26.60+ 只认 NetherNet：启动前自动补齐 Geyser / Floodgate 插件
                        Cores.ensureModernGeyser(dir) { emit("· $it") }
                        // 关键：signaling.advertise-addresses 固定成本机局域网 IP。
                        // 留空时 Geyser 通告 STUN 探到的公网地址，手机在 Wi-Fi NAT 后没有端口转发，
                        // 客户端拿到的地址连不上 —— 这就是 Terracotta / InitialConnection-149。
                        val lanIps = localIps()
                        Cores.ensureCrossplayConfig(dir, srv.optBoolean("onlineMode", false), srv.optInt("port", 25565), lanIps)
                        // Geyser 2.13.0 以 Java 26.4.1 连后端，老服的 ViaVersion 5.12.1 会被
                        // "Outdated server! I'm still on 26.x" 拒绝，这里落地 APK 内置的 5.13.2
                        Cores.ensureViaVersion(dir) { emit("· $it") }
                        // 账号绑定：仅在线模式获取官方 SQLite 扩展并开启 /linkaccount；离线模式不需要
                        Cores.ensureFloodgateLinking(dir, srv.optBoolean("onlineMode", false)) { emit("· $it") }
                        // Mojang 登录校验接口不通时 Geyser 会 disable 自己，基岩版连不上；自动降级放行
                        ensureGeyserMojangAuth(dir, srv.optString("id")) { emit("· $it") }
                        val lanIp = lanIps.firstOrNull() ?: ""
                        val addrHint = if (lanIp.isNotEmpty()) lanIp else "本机局域网IP"
                        emit("· 互通配置已校正：基岩双通道（RakNet UDP 19132 + NetherNet）。" +
                            "同机自连在「添加服务器」里地址填 127.0.0.1、端口填 19132；" +
                            "同 WiFi 其他设备地址填 $addrHint、端口同样填 19132（删旧条目重加，别从好友页进）")
                    } catch (e: Exception) { emit("· 互通配置校正失败：${e.message}") }
                    // 这版 Geyser 支持的基岩版版本区间上限：1.26.40 ~ 该版本都可连（RakNet/NetherNet 双通道）
                    Cores.bedrockVersion(File(dir, "plugins/Geyser-Spigot.jar"))?.let { bv ->
                        emit("· 基岩版 1.26.40 ~ $bv 均可连接（地址只填 IP、端口单独填 19132；首次连接需点「信任此服务器」）")
                        if (bv != srv.optString("bedrockVersion"))
                            Store.updateServer(srv.optString("id"), JSONObject().put("bedrockVersion", bv))
                    }
                }
                val mem = srv.optInt("memoryMb", 2048)
                val flags = appCtx.getSharedPreferences("app", 0)
                    .getString("jvm_flags", DEFAULT_FLAGS) ?: DEFAULT_FLAGS

                val proot = Container.prootBin(appCtx).absolutePath
                val loader = File(appCtx.applicationInfo.nativeLibraryDir, "libprootloader.so").absolutePath
                val rootfs = Store.rootfsDir().absolutePath
                val cmd = listOf(
                    proot,
                    "-r", rootfs,
                    "-0", "-w", "/sdcard" + dir.absolutePath.removePrefix("/storage/emulated/0"),
                    "-b", "/dev", "-b", "/proc", "-b", "/sys",
                    "-b", "/sdcard:/sdcard",
                    "-b", "/storage/emulated/0:/storage/emulated/0",
                    "--kill-on-exit",
                    "/opt/jdk-$jv/bin/java", "-Xms${mem}M", "-Xmx${mem}M",
                    // stdin/stdout/stderr 全链路锁 UTF-8：proot 里没有 C.UTF-8 locale 时
                    // System.in 会退回 ASCII，导致快捷指令「say 服务器开服啦」变成「??????」
                    "-Dfile.encoding=UTF-8", "-Dstdin.encoding=UTF-8",
                    "-Dterminal.jline=false", "-Dterminal.ansi=false",
                    "-Dsun.stdout.encoding=UTF-8", "-Dsun.stderr.encoding=UTF-8",
                    "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                    "-Dlog4j.skipJansi=true", "-Djansi.stripeansi=true",
                    "-Dlog4j2.formatMsgNoLookups=true",
                    // 手机上 IPv6 出口常不通但 Java 默认优先 IPv6，会导致 Geyser 连 Mojang
                    // 登录校验接口 5 秒超时后自动禁用插件、基岩版 19132 根本没监听
                    "-Djava.net.preferIPv4Stack=true"
                ) + flags.split(Regex("\\s+")).filter { it.isNotBlank() } +
                    listOf("-jar", "server.jar", "nogui")

                emit("· 启动：Java $jv / ${mem}MB / ${srv.optString("core")} ${srv.optString("mcVersion")}")
                val myGen = synchronized(this) {
                    val pb = ProcessBuilder(cmd)
                    pb.redirectErrorStream(true)
                    applyProotEnv(pb, appCtx, loader)
                    proc = pb.start()
                    runningId = srv.optString("id")
                    // 显式 UTF-8，避免依赖 Android 默认字符集导致中文命令变问号
                    stdin = PrintWriter(java.io.OutputStreamWriter(proc!!.outputStream, Charsets.UTF_8), true)
                    // 记住"这个服应该在跑"：前台服务被系统重建时靠它自动恢复
                    ServerService.markRunning(appCtx, srv.optString("id"))
                    UiBus.post()
                    ++gen
                }
                cb("OK")
                // 基岩端口启动自检：延迟扫描控制台，汇总 Geyser 关键日志，方便排查"基岩连不上"
                if (srv.optString("core") == Cores.CROSSPLAY) summarizeGeyserLog()
                // 输出泵 + logs/console.log 镜像（参照物同款）
                val logFile = File(dir, "logs/console.log").apply { parentFile?.mkdirs(); if (!exists()) writeText("") }
                val logOut = java.io.BufferedWriter(java.io.OutputStreamWriter(java.io.FileOutputStream(logFile, true), Charsets.UTF_8))
                val p = proc!!
                val startMs = System.currentTimeMillis()
                val t = Thread {
                    var serverReady = false
                    try {
                        BufferedReader(InputStreamReader(p.inputStream, Charsets.UTF_8)).use { r ->
                            while (true) {
                                val l = r.readLine() ?: break
                                emit(l)
                                // 服务端完整启动：取消 Geyser 自动更新回滚待定标记
                                if (l.contains("Done (")) {
                                    serverReady = true
                                    AutoUpdate.clearGeyserRollback(File(dir, "plugins"))
                                }
                                try { logOut.write(cleanLine(l)); logOut.newLine(); logOut.flush() } catch (_: Exception) {}
                            }
                        }
                    } catch (_: Exception) {}
                    val code = try { p.waitFor(); p.exitValue() } catch (e: Exception) {
                        try { p.destroyForcibly(); p.waitFor(5, TimeUnit.SECONDS) } catch (_: Exception) {}
                        -1
                    }
                    emit("· 进程已退出 exit=$code")
                    UiBus.post()
                    // 本轮已被 stop() 接管或已启动新进程：旧输出泵不得再改 runningId / 触发自动重启
                    if (myGen != gen) return@Thread
                    // 137 = SIGKILL：后台挂久了 java 子进程被 LMK 回收就是它。
                    // 旧代码把 137 排除在「崩溃」之外，结果被系统杀掉后永不自动重启，
                    // 而前台服务还活着、通知照常显示 —— 典型现象就是「通知在，但连不上」。
                    val killedBySystem = code == 137
                    val crashed = !userStop && runningId == srv.optString("id") &&
                        code != 0 && code != 143
                    if (killedBySystem) emit("· 服务器被系统回收（exit=137），正在恢复 …")
                    // 自动更新 Geyser 后若启动 90 秒内即崩，自动恢复上一个可用构建
                    if (crashed && !serverReady && System.currentTimeMillis() - startMs < 90_000 &&
                        srv.optString("core") == Cores.CROSSPLAY && AutoUpdate.rollbackGeyserIfNeeded(dir)) {
                        emit("· 新 Geyser 构建启动失败，已自动回滚到上一个可用版本")
                    }
                    synchronized(this) {
                        if (runningId == srv.optString("id")) {
                            runningId = null; stdin = null; proc = null
                            try { wakeLock?.takeIf { it.isHeld }?.release() } catch (_: Exception) {}
                            wakeLock = null
                        }
                    }
                    // 9/5：异常退出自动重启（连续 3 次放弃，防 OOM 死循环）
                    if (crashed) {
                        // 连续崩溃的窗口是 5 分钟：跑稳 5 分钟以上再被杀算新的一轮，
                        // 否则「后台一小时被回收」会累计到第 3 次就永久放弃重启。
                        val now = System.currentTimeMillis()
                        if (lastCrashMs == 0L || now - lastCrashMs > 5 * 60_000) restartCount = 0
                        lastCrashMs = now
                        if (restartCount >= 2) {
                            logLine("· 已连续崩溃 3 次，停止自动重启（请检查内存/插件）")
                            notifyCrash(lastCtx, false)
                            lastCtx?.let { ServerService.clearRunning(it) }
                        } else {
                            restartCount++
                            logLine("· 服务器崩溃，5 秒后自动重启（第 $restartCount 次）…")
                            notifyCrash(lastCtx, true)
                            try { Thread.sleep(5000) } catch (_: Exception) {}
                            keepCrashCount = true  // 崩溃重启：保留连续崩溃计数
                            start(lastCtx ?: return@Thread, srv) { r ->
                                logLine(if (r == "OK") "· 自动重启成功" else "· 自动重启失败：$r")
                            }
                        }
                    }
                }
                t.isDaemon = true
                t.start()
                // 唤醒锁：防深睡
                val pm = appCtx.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
                wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MCFuwuqi:server")
                wakeLock?.acquire()
            } catch (e: Exception) {
                emit("· 启动失败：${e.message}")
                cb("ERR:${e.message}")
            } finally {
                starting = false
            }
        }.start()
    }

    fun send(cmd: String): Boolean {
        val w = stdin ?: return false
        w.println(cmd); return true
    }

    /**
     * Geyser 启动时会请求 Mojang discovery 接口校验 Bedrock 登录（5 秒超时），
     * 手机网络连不上该接口就抛 AssertionError 并自动 disable 插件，表现是 Java 版能进、
     * 基岩版 19132 完全连不上。启动前探测一次，连不上就自动关掉 Xbox 登录校验放行；
     * 网络恢复后下次启动自动恢复认证。
     */
    private fun ensureGeyserMojangAuth(dir: File, srvId: String, emit: (String) -> Unit) {
        val f = File(dir, "plugins/Geyser-Spigot/config.yml")
        if (!f.isFile) return
        val ctx = lastCtx ?: return
        val prefs = ctx.getSharedPreferences("app", 0)
        val mark = "geyser_auth_auto_off:$srvId"
        val reachable = Cores.mojangDiscoveryReachable()
        try {
            val txt = f.readText()
            if (reachable) {
                if (prefs.getBoolean(mark, false)) {
                    f.writeText(Cores.setAdvancedBedrockFlag(txt, "validate-bedrock-login", "true"))
                    prefs.edit().remove(mark).apply()
                    emit("Mojang 登录接口已恢复，Geyser Xbox 认证已重新开启")
                }
            } else {
                if (Cores.advancedBedrockFlag(txt, "validate-bedrock-login") != "false") {
                    f.writeText(Cores.setAdvancedBedrockFlag(txt, "validate-bedrock-login", "false"))
                    emit("手机连不上 Mojang 登录校验接口，Geyser 会因此启动失败并禁用基岩端口")
                    emit("已自动关闭 Geyser Xbox 登录校验以放行基岩版；网络恢复后下次启动会自动恢复认证")
                }
                prefs.edit().putBoolean(mark, true).apply()
            }
        } catch (e: Exception) {
            emit("Geyser 登录校验预检失败：${e.message}")
        }
    }

    /**
     * 基岩启动自检：等到服务端 `Done (` 之后再看 Geyser 的 RakNet / NetherNet 启动结果。
     * 旧版固定 25 秒就扫，Paper 26.2 实际要 60 秒以上才加载完 Geyser，必然误报
     * 「信令未启动」；且旧版把别的插件 jar 报错也算进 Geyser 头上。这里改成：
     * 1) 轮询等 `Done (`，最多 150 秒；2) 再给 Geyser 12 秒完成注册与端口绑定；
     * 3) 只统计 Geyser 自己的日志行，不再被无关插件的 ERROR 带偏。
     */
    private fun summarizeGeyserLog() {
        Thread {
            val myGen = gen
            val deadline = System.currentTimeMillis() + 150_000
            while (System.currentTimeMillis() < deadline && myGen == gen && !userStop) {
                if (consoleText().contains("Done (")) break
                try { Thread.sleep(2000) } catch (_: Exception) { break }
            }
            try { Thread.sleep(12_000) } catch (_: Exception) {}
            if (myGen != gen || userStop) return@Thread
            val txt = consoleText()
            // 只取 Geyser 自身的日志行，排除 App 自己 emit 的提示（含 RakNet/NetherNet 字样）
            val lines = txt.lines().filter { l ->
                val s = l.trimStart()
                if (s.startsWith("·") || s.contains("[基岩诊断]")) return@filter false
                s.contains("[Geyser-Spigot]", true) || s.contains("[Geyser]", true) ||
                    s.contains("NetherNet", true) || s.contains("RakNet", true)
            }
            if (lines.isEmpty()) {
                emit("· [基岩诊断] 控制台未出现任何 Geyser 相关日志 —— 插件可能未加载（检查 plugins/ 目录与启动报错）")
                return@Thread
            }
            // 只按日志级别判错，WARN（如 Brigadier 命令补全警告）不算报错
            fun isError(l: String) =
                (l.contains("ERROR]:", true) || l.contains("[ERROR]", true) ||
                    l.contains("FATAL", true) || l.contains("Exception in thread", true)) &&
                    !l.contains("Failed to initialize Brigadier support", true)
            val key = lines.filter { l ->
                isError(l) || l.contains("Started Geyser", true) || l.contains("signaling", true) ||
                    l.contains("NetherNet", true) || l.contains("to bind", true) ||
                    l.contains("address already in use", true) || l.contains("Done (", true)
            }
            emit("· [基岩诊断] Geyser 关键日志：")
            key.takeLast(12).forEach { emit("    $it") }
            val hasErr = lines.any { isError(it) }
            val hasBind = lines.any {
                it.contains("Failed to bind", true) || it.contains("address already in use", true)
            }
            val hasSignal = lines.any {
                it.contains("Started Geyser on UDP port 19132", true) ||
                    it.contains("Built-in signaling started", true) ||
                    it.contains("NetherNet on UDP port 19133", true) ||
                    it.contains("Run /geyser help", true)
            }
            val hasDiscoveryErr = txt.contains("Unable to set up encryption", true) ||
                txt.contains("client.discovery.minecraft-services.net", true) ||
                txt.contains("Unable to fetch discovery data", true)
            when {
                hasDiscoveryErr -> emit("· [基岩诊断] Geyser 因连不上 Mojang 登录校验接口自动禁用自己 → 基岩端口未监听；App 已自动关闭 Xbox 登录校验，重启服务器即可进基岩版（网络恢复后再重启会自动恢复认证）")
                hasBind -> emit("· [基岩诊断] 端口绑定失败 —— 19132/19133 已被占用，需换端口或关掉占用者")
                hasSignal && hasErr -> emit("· [基岩诊断] Geyser 已启动但有报错；基岩仍连不上时把上面 ERROR 发给开发者")
                hasSignal -> emit("· [基岩诊断] Geyser 启动正常（RakNet UDP 19132 + NetherNet）；连不上请核对：地址栏只填 IP、端口栏填 19132；同机填 127.0.0.1；不从好友页进并点「信任此服务器」")
                hasErr -> emit("· [基岩诊断] Geyser 报错且未见启动成功日志 —— 根因在以上 ERROR 里")
                else -> emit("· [基岩诊断] 未见 Geyser 启动成功日志，请检查 plugins/Geyser-Spigot.jar 与 config.yml")
            }
        }.apply { isDaemon = true }.start()
    }

    // ---------- 自动备份（7/5） ----------
    fun autoBackup(id: String) {
        Thread {
            try {
                val dir = Store.serverDir(id)
                val world = java.io.File(dir, "world")
                if (!world.isDirectory) return@Thread
                val out = java.io.File(Store.base, "backups").apply { mkdirs() }
                val f = java.io.File(out, "${id}-${System.currentTimeMillis()}.zip")
                val zos = java.util.zip.ZipOutputStream(java.io.FileOutputStream(f))
                dir.walkTopDown().filter { it.isFile && it.name != "server.jar" &&
                    !it.name.endsWith(".part") && !it.absolutePath.contains("backups") }.forEach { file ->
                    zos.putNextEntry(java.util.zip.ZipEntry(dir.toPath().relativize(file.toPath()).toString()))
                    java.io.FileInputStream(file).use { it.copyTo(zos) }
                    zos.closeEntry()
                }
                zos.close()
                // 保留最近 KEEP 份
                out.listFiles()?.filter { it.name.startsWith("$id-") }?.sortedBy { it.name }?.let { list ->
                    if (list.size > KEEP) list.take(list.size - KEEP).forEach { it.delete() }
                }
                logLine("已自动备份：${f.name}")
            } catch (e: Exception) { logLine("自动备份失败：${e.message}") }
        }.start()
    }

    /**
     * 立即停止：点下「停止」的同一时刻就清空 runningId/UI 状态，不再等进程退出泵。
     * 后台只给 Paper 1.5 秒保存世界，超时直接强杀（proot --kill-on-exit 会连带收掉 java）。
     * 停服时不再触发整目录 zip 备份——它会和世界保存抢 IO，且备份到写了一半的存档；
     * 定时备份仍每 30 分钟在正常运行期间执行。
     * @param wait 删除服务器等场景需要等进程真正退出后再操作文件
     */
    fun stop(wait: Boolean = false): Boolean {
        userStop = true
        gen++   // 让旧输出泵失效，不会把本次主动停止误判为崩溃重启
        backupRunnable?.let { backupHandler.removeCallbacks(it) }; backupRunnable = null
        lastCtx?.let { ServerService.clearRunning(it) }
        val ok = send("stop")
        val p = synchronized(this) {
            val cur = proc
            stdin = null
            runningId = null
            UiBus.post()
            cur
        }
        val latch = CountDownLatch(1)
        stopDone = latch
        Thread {
            try {
                if (p != null) {
                    // 仅给 1.5 秒优雅保存；Geyser/WebRTC 报错卡住时不再干等 4 秒
                    val exited = try { p.waitFor(1500, TimeUnit.MILLISECONDS) } catch (_: Exception) { false }
                    if (!exited) {
                        p.destroyForcibly()
                        try { p.waitFor(2000, TimeUnit.MILLISECONDS) } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {}
            synchronized(this) {
                if (proc === p) proc = null
                try { wakeLock?.takeIf { it.isHeld }?.release() } catch (_: Exception) {}
                wakeLock = null
            }
            emit("· 服务器已停止")
            UiBus.post()
            stopDone = null
            latch.countDown()
        }.apply { isDaemon = true }.start()
        if (wait) {
            try { latch.await(4, TimeUnit.SECONDS) } catch (_: Exception) {}
        }
        return ok
    }

    const val DEFAULT_FLAGS =
        "-XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=200 " +
        "-XX:+UnlockExperimentalVMOptions -XX:+DisableExplicitGC -XX:+AlwaysPreTouch " +
        "-XX:G1NewSizePercent=30 -XX:G1MaxNewSizePercent=40 -XX:G1HeapRegionSize=8M " +
        "-XX:G1ReservePercent=20 -XX:InitiatingHeapOccupancyPercent=15 -XX:G1MixedGCCountTarget=32 " +
        "-XX:SurvivorRatio=32 -XX:+PerfDisableSharedMem -XX:MaxTenuringThreshold=1 " +
        "-Dusing.aikars.flags=https://mcflags.emc.gs -Daikars.new.flags=true"
}
