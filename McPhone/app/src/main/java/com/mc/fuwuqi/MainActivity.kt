package com.mc.fuwuqi

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.mc.fuwuqi.ui.BiliBottomBar
import com.mc.fuwuqi.ui.GlassEngine
import org.json.JSONObject

/**
 * 主界面：3 项悬浮低栏（服务端 / 新建 / 我的）+ 玻璃框卡片 + 顶部柔和渐变背景。
 * 保留 McPhone 全部业务逻辑（服务器存储 / 容器 / 权限门 / 崩溃钩子 / UiBus）。
 */
class MainActivity : androidx.appcompat.app.AppCompatActivity() {

    private lateinit var root: LinearLayout
    private lateinit var pages: FrameLayout
    private lateinit var bottomBar: BiliBottomBar
    private lateinit var serverBody: LinearLayout
    private lateinit var settingsHost: LinearLayout
    private var tab = BiliBottomBar.TAB_SERVERS

    override fun onCreate(b: Bundle?) {
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
            if (getSharedPreferences("app", 0).getBoolean("dark", false))
                androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
            else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO)
        super.onCreate(b)
        // 让 AppCompat 先把 uiMode 应用到当前 Resources，再构建任何 View，
        // 避免切换深浅色时「背景取日间、卡片文字取夜间」的竞态（Android 17 更易触发）。
        delegate.applyDayNight()
        installCrashHook()

        root = Ui.linear(this, true)
        // 用配置感知的 XML drawable（引用 @color/bg_top 等）铺满整屏：
        // 主题切换后背景会自动跟随 values-night，不会像代码里一次性取色的 GradientDrawable 那样滞留旧色。
        root.setBackgroundResource(R.drawable.bg_window)

        pages = FrameLayout(this)
        root.addView(pages, Ui.lp(-1, 0, 1f))
        bottomBar = BiliBottomBar(this) { switchTab(it) }
        root.addView(bottomBar, Ui.lp(-1, -2))

        buildPages()
        if (!Ui.needStorageSilent(this)) {
            setContentView(permPage())
            applyEdgeToEdge()
            return
        }
        setContentView(root)
        applyEdgeToEdge()
        autoExtractContainer()
        switchTab(BiliBottomBar.TAB_SERVERS)
        // Android 17 (API 37)：ACCESS_LOCAL_NETWORK 运行时申请
        if (android.os.Build.VERSION.SDK_INT >= 37 &&
            checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf("android.permission.ACCESS_LOCAL_NETWORK"), 37)
        }
    }

    /**
     * Android 17 (API 37) 本地网络保护：拒绝 ACCESS_LOCAL_NETWORK 会让局域网联机与
     * Geyser 基岩信令被系统拦截，这里给出明确补救入口，而不是让用户对着「连不上」猜原因。
     */
    override fun onRequestPermissionsResult(req: Int, perms: Array<String>, grants: IntArray) {
        super.onRequestPermissionsResult(req, perms, grants)
        if (req != 37) return
        val ok = grants.isNotEmpty() && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!ok) Ui.toast(this, "未授予「局域网访问」权限：同 WiFi 联机与基岩版将连不上，可在系统设置→应用权限中开启")
    }

    private fun buildPages() {
        val serverScroll = Ui.scroll(this)
        serverBody = Ui.linear(this, true).apply {
            setPadding(Ui.px(this@MainActivity, 12), Ui.px(this@MainActivity, 12),
                Ui.px(this@MainActivity, 12), Ui.px(this@MainActivity, 92))
        }
        serverScroll.addView(serverBody, ViewGroup.LayoutParams(-1, -2))
        pages.addView(serverScroll, FrameLayout.LayoutParams(-1, -1))

        val createScroll = Ui.scroll(this)
        val createBody = Ui.linear(this, true).apply {
            setPadding(Ui.px(this@MainActivity, 12), Ui.px(this@MainActivity, 12),
                Ui.px(this@MainActivity, 12), Ui.px(this@MainActivity, 92))
        }
        buildCreatePage(createBody)
        createScroll.addView(createBody, ViewGroup.LayoutParams(-1, -2))
        pages.addView(createScroll, FrameLayout.LayoutParams(-1, -1))

        val settingsScroll = Ui.scroll(this)
        settingsHost = Ui.linear(this, true).apply {
            setPadding(Ui.px(this@MainActivity, 12), Ui.px(this@MainActivity, 12),
                Ui.px(this@MainActivity, 12), Ui.px(this@MainActivity, 92))
        }
        settingsScroll.addView(settingsHost, ViewGroup.LayoutParams(-1, -2))
        pages.addView(settingsScroll, FrameLayout.LayoutParams(-1, -1))
        for (i in 0 until pages.childCount) {
            pages.getChildAt(i).visibility = if (i == BiliBottomBar.TAB_SERVERS) View.VISIBLE else View.GONE
        }
    }

    private fun buildCreatePage(host: LinearLayout) {
        host.addView(Ui.text(this, "选择服务器类型", 20f, getColor(R.color.text), true).apply {
            setPadding(Ui.px(this@MainActivity, 8), Ui.px(this@MainActivity, 6), 0, Ui.px(this@MainActivity, 10))
        })
        val items = listOf(
            arrayOf(Cores.VANILLA, "纯净服 Vanilla", "原版服务端，最贴近官方体验", "适合纯净生存、原版红石"),
            arrayOf(Cores.PAPER, "插件服 Paper", "高性能核心，支持 Bukkit / Paper 插件", "适合 Essentials、WorldEdit 等"),
            arrayOf(Cores.PURPUR, "插件服 Purpur", "Paper 优化分支，性能与可配置项更多", "适合追求优化与自定义玩法"),
            arrayOf(Cores.CROSSPLAY, "互通服 Geyser", "Java 版 + 基岩版同服联机", "手机基岩与电脑 Java 一起玩"),
        )
        items.forEach { (core, title, desc, tip) ->
            val card = Ui.card(this)
            card.setPadding(Ui.px(this@MainActivity, 18), Ui.px(this@MainActivity, 16), Ui.px(this@MainActivity, 18), Ui.px(this@MainActivity, 16))
            val row = Ui.linear(this, false)
            row.gravity = Gravity.CENTER_VERTICAL
            val col = Ui.linear(this, true)
            col.addView(Ui.text(this, title, 17f, getColor(R.color.text), true))
            col.addView(Ui.text(this, desc, 13f, getColor(R.color.text_sub)).apply {
                setPadding(0, Ui.px(this@MainActivity, 4), 0, 0)
            })
            col.addView(Ui.text(this, tip, 12f, getColor(R.color.green)).apply {
                setPadding(0, Ui.px(this@MainActivity, 6), 0, 0)
            })
            row.addView(col, Ui.lp(0, -2, 1f))
            row.addView(Ui.text(this, "去创建 ›", 14f, getColor(R.color.green), true))
            // 按所选类型准确进入对应核心的版本列表
            row.setOnClickListener {
                startActivity(Intent(this, NewServerActivity::class.java).putExtra("core", core))
            }
            card.addView(row)
            host.addView(card, Ui.lp(-1, -2).apply { bottomMargin = Ui.px(this@MainActivity, 12) })
        }
    }

    private var permShown = false

    private fun permPage(): android.view.View {
        permShown = true
        val c = Ui.linear(this, true)
        c.setBackgroundColor(getColor(R.color.bg))
        c.gravity = Gravity.CENTER
        val pad = Ui.px(this@MainActivity, 32)
        c.setPadding(pad, pad, pad, pad)
        val icon = ImageView(this)
        icon.setImageResource(R.mipmap.ic_launcher)
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        c.addView(icon, Ui.lp(Ui.px(this@MainActivity, 96), Ui.px(this@MainActivity, 96)))
        val t = Ui.text(this, "MC开服", 24f, getColor(R.color.text), true)
        t.gravity = Gravity.CENTER
        t.setPadding(0, Ui.px(this@MainActivity, 20), 0, Ui.px(this@MainActivity, 8))
        c.addView(t)
        val sub = Ui.text(this, "开服前需要「所有文件访问权限」\n用于存放服务器文件、解压容器和运行核心", 15f, getColor(R.color.text_sub))
        sub.gravity = Gravity.CENTER
        c.addView(sub)
        val btn = Ui.text(this, "授予权限", 17f, Color.WHITE, true)
        btn.gravity = Gravity.CENTER
        btn.setBackgroundResource(R.drawable.bg_btn_green)
        val bp = Ui.lp(-1, Ui.px(this@MainActivity, 52))
        bp.topMargin = Ui.px(this@MainActivity, 36)
        c.addView(btn, bp)
        btn.setOnClickListener {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                try {
                    startActivity(Intent(
                        android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                    startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            }
        }
        return c
    }

    override fun onResume() {
        super.onResume()
        if (permShown) {
            if (Ui.needStorageSilent(this)) { permShown = false; recreate() }
            return
        }
        if (Ui.needStorageSilent(this)) refreshCurrent()
        UiBus.subscribe(this) { runOnUiThread { refreshCurrent() } }
    }

    override fun onPause() {
        super.onPause()
        UiBus.unsubscribe(this)
    }

    private fun refreshCurrent() {
        when (tab) {
            BiliBottomBar.TAB_SERVERS -> render()
            BiliBottomBar.TAB_ME -> SettingsUi.render(settingsHost, this)
            else -> {}
        }
        GlassEngine.bindPage(root)
    }

    private fun switchTab(t: Int) {
        tab = t
        for (i in 0 until pages.childCount) {
            pages.getChildAt(i).visibility = if (i == t) View.VISIBLE else View.GONE
        }
        bottomBar.select(t, notify = false)
        refreshCurrent()
    }

    fun render() {
        Store.ensureDirs()
        serverBody.removeAllViews()
        addPermCard()
        if (ServerManager.runningId != null) {
            val cur = Store.findServer(ServerManager.runningId!!)
            if (cur != null) addServerCard(serverBody, cur, true)
        }
        val arr = Store.loadServers()
        var any = false
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optString("id") == ServerManager.runningId) { any = true; continue }
            any = true
            addServerCard(serverBody, o, false)
        }
        if (!any && ServerManager.runningId == null) addEmpty(serverBody)
        backfillBedrockVersion()
        GlassEngine.bindPage(root)
    }

    private var backfilling = false

    private fun backfillBedrockVersion() {
        if (backfilling) return
        val arr0 = Store.loadServers()
        var need = false
        for (i in 0 until arr0.length()) {
            val o = arr0.optJSONObject(i) ?: continue
            if (o.optString("core") == Cores.CROSSPLAY && o.optString("bedrockVersion").isEmpty()) { need = true; break }
        }
        if (!need) return
        backfilling = true
        Thread {
            try {
                val arr = Store.loadServers()
                var changed = false
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (o.optString("core") != Cores.CROSSPLAY) continue
                    if (o.optString("bedrockVersion").isNotEmpty()) continue
                    val jar = java.io.File(Store.serverDir(o.optString("id")), "plugins/Geyser-Spigot.jar")
                    val bv = Cores.bedrockVersion(jar) ?: continue
                    o.put("bedrockVersion", bv)
                    Cores.geyserVersion(jar)?.let { o.put("geyserVersion", it) }
                    changed = true
                }
                if (changed) Store.saveServers(arr)
            } catch (_: Exception) {
            } finally { backfilling = false }
        }.start()
    }

    private fun autoExtractContainer() {
        if (!Store.hasRootfs() && Ui.needStorageSilent(this)) {
            Thread {
                try { Container.ensureRootfs(applicationContext) { _ -> } } catch (_: Exception) {}
            }.start()
        }
    }

    private fun installCrashHook() {
        val app = applicationContext
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val f = java.io.File(Store.base, "crash-" + System.currentTimeMillis() + ".txt")
                f.parentFile?.mkdirs()
                f.writeText(java.io.StringWriter().apply {
                    e.printStackTrace(java.io.PrintWriter(this))
                }.toString())
            } catch (_: Exception) {}
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    private fun addPermCard() {
        if (android.os.Build.VERSION.SDK_INT >= 30 && !android.os.Environment.isExternalStorageManager()) {
            val c = Ui.card(this)
            c.setPadding(Ui.px(this@MainActivity, 18), Ui.px(this@MainActivity, 16), Ui.px(this@MainActivity, 18), Ui.px(this@MainActivity, 16))
            c.addView(Ui.text(this, "⚠ 需要文件访问权限", 16f, getColor(R.color.amber_text), true))
            val d = Ui.text(this,
                "用于存放服务器文件（/sdcard/MCFuwuqi）。点下方去系统设置，打开「允许访问所有文件」。",
                13f, getColor(R.color.text_sub))
            d.setPadding(0, Ui.px(this@MainActivity, 6), 0, Ui.px(this@MainActivity, 12))
            c.addView(d)
            val btn = Ui.text(this, "去授权", 15f, Color.WHITE, true)
            btn.gravity = Gravity.CENTER
            btn.setBackgroundResource(R.drawable.bg_btn_green)
            btn.setPadding(Ui.px(this@MainActivity, 24), Ui.px(this@MainActivity, 10), Ui.px(this@MainActivity, 24), Ui.px(this@MainActivity, 10))
            btn.setOnClickListener { Ui.needStorage(this) }
            c.addView(btn, Ui.lp(-2, -2))
            serverBody.addView(c, Ui.lp(-1, -2).also { it.bottomMargin = Ui.px(this@MainActivity, 12) })
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 9)
        }
    }

    private fun addEmpty(host: LinearLayout) {
        val box = Ui.linear(this, true)
        box.gravity = Gravity.CENTER
        box.setPadding(0, Ui.px(this@MainActivity, 70), 0, Ui.px(this@MainActivity, 70))
        box.addView(Ui.text(this, "还没有服务器", 20f, getColor(R.color.text), true))
        val s = Ui.text(this, "选一个版本，一分钟就能开服", 14f, getColor(R.color.text_sub))
        s.setPadding(0, Ui.px(this@MainActivity, 8), 0, Ui.px(this@MainActivity, 24))
        box.addView(s)
        val btn = Ui.text(this, "＋ 新建服务器", 17f, Color.WHITE, true)
        btn.gravity = Gravity.CENTER
        btn.setBackgroundResource(R.drawable.bg_btn_green)
        btn.setPadding(Ui.px(this@MainActivity, 36), Ui.px(this@MainActivity, 13), Ui.px(this@MainActivity, 36), Ui.px(this@MainActivity, 13))
        btn.setOnClickListener { startActivity(Intent(this, NewServerActivity::class.java)) }
        box.addView(btn, Ui.lp(-2, -2))
        host.addView(box)
    }

    private fun addServerCard(host: LinearLayout, o: JSONObject, running: Boolean) {
        val id = o.optString("id")
        val c = Ui.card(this)
        c.setPadding(Ui.px(this@MainActivity, 18), Ui.px(this@MainActivity, 16), Ui.px(this@MainActivity, 18), Ui.px(this@MainActivity, 16))
        val row = Ui.linear(this, false)
        row.gravity = Gravity.CENTER_VERTICAL
        val nameCol = Ui.linear(this, true)
        nameCol.addView(Ui.text(this, o.optString("name", "服务器"), 17f, getColor(R.color.text), true))
        val isCross = o.optString("core") == Cores.CROSSPLAY
        val bv = o.optString("bedrockVersion")
        val crossTag = if (isCross) " · " + (if (bv.isEmpty()) "基岩 :19132" else "基岩 $bv") else ""
        val dot = if (running) "● 运行中 · :${o.optInt("port", 25565)}$crossTag"
            else "○ ${o.optString("core")} ${o.optString("mcVersion")} · :${o.optInt("port", 25565)}$crossTag"
        val st = Ui.text(this, dot, 13f, if (running) getColor(R.color.green) else getColor(R.color.text_sub))
        st.setPadding(0, Ui.px(this@MainActivity, 4), 0, 0)
        nameCol.addView(st)
        row.addView(nameCol, Ui.lp(0, -2, 1f))
        row.addView(Ui.text(this, if (running) "控制台 ›" else "启动 ›", 15f, getColor(R.color.green), true))
        row.setOnClickListener {
            startActivity(Intent(this, ConsoleActivity::class.java).putExtra("id", id))
        }
        c.addView(row)
        host.addView(c, Ui.lp(-1, -2).also { it.topMargin = Ui.px(this@MainActivity, 12) })
    }

    /** 隐藏状态栏并全屏延伸，四边避让挖孔/刘海，手势导航只让出真正手势区 */
    private fun applyEdgeToEdge() = Ui.immersive(this, compactBottom = true)

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyEdgeToEdge()
    }
}
