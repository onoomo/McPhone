package com.mc.fuwuqi

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import com.mc.fuwuqi.ui.GlassLinearLayout

/** UI 小工具：B 站风格玻璃框栏 + 通用组件（全 API 24+ 兼容） */
@SuppressLint("StaticFieldLeak")
object Ui {
    fun px(a: Activity, dp: Int): Int = (a.resources.displayMetrics.density * dp).toInt()

    fun linear(a: Activity, vert: Boolean, pad: Int = 0): LinearLayout {
        val l = LinearLayout(a)
        l.orientation = if (vert) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        if (pad > 0) l.setPadding(px(a, pad), px(a, pad), px(a, pad), px(a, pad))
        return l
    }

    fun text(a: Activity, s: String, size: Float, color: Int, bold: Boolean = false): TextView {
        val t = TextView(a)
        t.text = s
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, size)
        t.setTextColor(color)
        if (bold) t.paint.isFakeBoldText = true
        return t
    }

    /** 玻璃框卡片：替换原有实心卡片，20+ 页面全部自动获得毛玻璃质感 */
    fun card(a: Activity): GlassLinearLayout {
        val l = GlassLinearLayout(a)
        l.orientation = LinearLayout.VERTICAL
        l.painter.cornerDp = 18f
        l.painter.tintAlpha = 0.76f
        return l
    }

    /**
     * 页面渐变背景：直接用 Activity 当前资源配置解析颜色，保证与卡片/文字同深浅色。
     * 只依赖 windowBackground 时，部分系统深色模式/OEM 反色会出现「浅蓝底 + 深色卡片」的错位。
     */
    fun pageBackground(a: Activity): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(a.getColor(R.color.bg_top), a.getColor(R.color.bg_top2), a.getColor(R.color.bg))
        )

    fun lp(w: Int, h: Int): LinearLayout.LayoutParams = LinearLayout.LayoutParams(w, h)

    fun lp(w: Int, h: Int, weight: Float): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(w, h, weight)

    fun toast(a: Activity, s: String) = Toast.makeText(a, s, Toast.LENGTH_SHORT).show()

    /**
     * 隐藏状态栏 + 内容全屏延伸，并完整避让挖孔/刘海四边安全区（Android 7–17 统一）。
     *
     * 竖屏打孔避让顶部，横屏侧孔避让左右，底部兼顾导航手势区与输入法。
     * compactBottom=true 时手势导航只让出 systemGestures，避免悬浮低栏被抬高。
     */
    fun immersive(a: Activity, compactBottom: Boolean = false) {
        Store.initInternal(a.applicationContext)
        val w = a.window
        w.statusBarColor = Color.TRANSPARENT
        w.navigationBarColor = Color.TRANSPARENT
        WindowCompat.setDecorFitsSystemWindows(w, false)
        // Android 15+ 让内容延伸到四边挖孔，短边模式下横屏仍可能留黑边
        if (Build.VERSION.SDK_INT >= 35) {
            val lp = w.attributes
            lp.layoutInDisplayCutoutMode =
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            w.attributes = lp
        }
        val controller = androidx.core.view.WindowInsetsControllerCompat(w, w.decorView)
        controller.systemBarsBehavior =
            androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars())

        val content = a.findViewById<ViewGroup>(android.R.id.content)
        // 安全区 padding 加在页面 root 而非 content：让 root 背景铺满包括挖孔在内的整屏，
        // 只把内容推入安全区，避免顶部出现一条与渐变背景割裂的白色留白。
        val target = content?.getChildAt(0) ?: content
        if (Build.VERSION.SDK_INT >= 30) {
            content.setOnApplyWindowInsetsListener { _, insets ->
                val wi = insets as android.view.WindowInsets
                val c = cutoutInsets(a, wi)
                val nav = wi.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
                val gesture = wi.getInsets(android.view.WindowInsets.Type.systemGestures()).bottom
                val ime = wi.getInsets(android.view.WindowInsets.Type.ime()).bottom
                val bottom = if (compactBottom && gesture > 0 && nav > gesture) gesture else nav
                target?.setPadding(c.left, c.top, c.right, maxOf(bottom, c.bottom, ime))
                insets
            }
        } else {
            @Suppress("DEPRECATION")
            w.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
            content.setOnApplyWindowInsetsListener { _, insets ->
                val c = cutoutInsets(a, insets)
                target?.setPadding(c.left, c.top, c.right, maxOf(insets.systemWindowInsetBottom, c.bottom))
                insets
            }
        }
    }

    private data class SafeInsets(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0)

    /** 四边挖孔安全区：同时兼容旧 displayCutout.safeInset* 与 API 30+ Type.displayCutout() */
    private fun cutoutInsets(a: Activity, insets: android.view.WindowInsets): SafeInsets {
        if (Build.VERSION.SDK_INT < 28) return SafeInsets()
        val dc = insets.displayCutout
        val api30 = if (Build.VERSION.SDK_INT >= 30)
            insets.getInsets(android.view.WindowInsets.Type.displayCutout()) else null
        // 部分 OEM 在隐藏状态栏时 safeInsetTop 返回 0，用状态栏高度兜底
        val fallbackTop = if (dc != null && dc.safeInsetTop == 0) {
            val id = a.resources.getIdentifier("status_bar_height", "dimen", "android")
            if (id > 0) a.resources.getDimensionPixelSize(id) else 0
        } else 0
        return SafeInsets(
            left = maxOf(dc?.safeInsetLeft ?: 0, api30?.left ?: 0),
            top = maxOf(dc?.safeInsetTop ?: 0, api30?.top ?: 0, fallbackTop),
            right = maxOf(dc?.safeInsetRight ?: 0, api30?.right ?: 0),
            bottom = maxOf(dc?.safeInsetBottom ?: 0, api30?.bottom ?: 0),
        )
    }

    fun scroll(a: Activity): android.widget.ScrollView {
        val s = android.widget.ScrollView(a)
        s.isFillViewport = true
        s.scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
        return s
    }

    /** 只判断不跳转 */
    fun needStorageSilent(a: Activity): Boolean =
        Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()

    fun needStorage(a: Activity): Boolean {
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            try {
                a.startActivity(android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION,
                    android.net.Uri.parse("package:${a.packageName}")))
            } catch (e: Exception) {
                a.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
            toast(a, "需要「所有文件访问权限」存放服务器文件")
            return false
        }
        return true
    }

    fun notifGranted(a: Activity): Boolean =
        Build.VERSION.SDK_INT < 33 || a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    /** B 站风格玻璃顶栏（悬浮圆角 + 浅蓝返回键 + 浅蓝操作文字） */
    fun topBar(a: Activity, title: String, sub: String = "", right: Pair<String, View.OnClickListener>? = null): View {
        val bar = GlassLinearLayout(a)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.painter.cornerDp = 22f
        bar.painter.tintAlpha = 0.86f
        bar.layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = px(a, 12)
            rightMargin = px(a, 12)
            topMargin = px(a, 8)
            bottomMargin = px(a, 8)
        }
        bar.setPadding(px(a, 10), px(a, 14), px(a, 14), px(a, 14))
        val back = text(a, "←", 22f, a.getColor(R.color.green), true)
        back.setPadding(px(a, 8), 0, px(a, 12), 0)
        back.setOnClickListener { a.finish() }
        val col = linear(a, true)
        col.addView(text(a, title, 20f, a.getColor(R.color.text), true))
        if (sub.isNotEmpty()) {
            val st = text(a, sub, 12.5f, a.getColor(R.color.text_sub))
            st.setPadding(0, px(a, 2), 0, 0)
            col.addView(st)
        }
        val mid = linear(a, false)
        mid.addView(col)
        bar.addView(back)
        bar.addView(mid, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (right != null) {
            val r = text(a, right.first, 16f, a.getColor(R.color.green), true)
            r.setPadding(px(a, 14), px(a, 6), px(a, 6), px(a, 6))
            r.setOnClickListener(right.second)
            bar.addView(r)
        }
        return bar
    }
}
