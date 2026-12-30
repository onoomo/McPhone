package com.mc.fuwuqi.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageView
import com.mc.fuwuqi.R

/**
 * 悬浮低栏：3 个 Tab（服务端 / 新建 / 我的），
 * 启动时默认选中服务端，浅蓝新建按钮 + 选中态浅蓝高亮与指示点。
 * 仅使用 API 24+ 基础能力，Android 7–17 表现一致。
 */
class BiliBottomBar @JvmOverloads constructor(
    context: Context,
    private val onSelect: (Int) -> Unit,
) : FrameLayout(context) {

    companion object {
        const val TAB_SERVERS = 0
        const val TAB_CREATE = 1
        const val TAB_ME = 2
    }

    private val iconViews = arrayOfNulls<AppCompatImageView>(3)
    private val dotViews = arrayOfNulls<View>(3)
    private val labelViews = arrayOfNulls<TextView>(3)
    private var selected = TAB_SERVERS
    private var centerPill: FrameLayout? = null

    private val dp: Float get() = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    init {
        val wrap = FrameLayout(context)
        val wrapLp = FrameLayout.LayoutParams(-1, -2).apply {
            gravity = Gravity.BOTTOM
            leftMargin = px(12)
            rightMargin = px(12)
            bottomMargin = px(4)
        }
        addView(wrap, wrapLp)

        val glass = GlassFrameLayout(context).apply {
            painter.backgroundEnabled = false
            painter.blurEnabled = false
            painter.strokeEnabled = false
        }
        wrap.addView(glass, FrameLayout.LayoutParams(-1, px(60)))

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        glass.addView(row, FrameLayout.LayoutParams(-1, -1))

        val items = listOf(
            Triple("服务端", R.drawable.ic_bili_server, false),
            Triple("新建", R.drawable.ic_bili_plus, true),
            Triple("我的", R.drawable.ic_bili_me, false),
        )
        items.forEachIndexed { index, (label, icon, center) ->
            val tab = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setOnClickListener { select(index) }
            }
            val iconHolder = FrameLayout(context)
            if (center) {
                val pill = FrameLayout(context).apply {
                    background = roundedBg(context.getColor(R.color.green), px(17))
                    val iv = AppCompatImageView(context).apply {
                        setImageResource(icon)
                        setColorFilter(Color.WHITE)
                    }
                    addView(iv, FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
                    setOnClickListener { select(index) }
                }
                centerPill = pill
                iconHolder.addView(pill, FrameLayout.LayoutParams(px(46), px(34), Gravity.CENTER))
            } else {
                val iv = AppCompatImageView(context).apply { setImageResource(icon) }
                iconViews[index] = iv
                iconHolder.addView(iv, FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
                val dot = View(context).apply {
                    background = roundedBg(context.getColor(R.color.green), px(2))
                    visibility = View.INVISIBLE
                }
                dotViews[index] = dot
                iconHolder.addView(
                    dot,
                    FrameLayout.LayoutParams(px(4), px(4), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply {
                        topMargin = px(31)
                    },
                )
            }
            tab.addView(iconHolder, LinearLayout.LayoutParams(-1, px(40)))
            val tv = TextView(context).apply {
                text = label
                textSize = 11f
                gravity = Gravity.CENTER
                setPadding(0, px(1), 0, 0)
                paint.isFakeBoldText = true
            }
            labelViews[index] = tv
            tab.addView(tv, LinearLayout.LayoutParams(-1, -2))
            row.addView(tab, LinearLayout.LayoutParams(0, -2, 1f))
        }
        select(TAB_SERVERS, notify = false)
    }

    @SuppressLint("UseCompatLoadingForDrawables")
    private fun roundedBg(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadius = radius.toFloat()
        }

    fun select(index: Int, notify: Boolean = true) {
        selected = index
        val active = context.getColor(R.color.green)
        val inactive = context.getColor(R.color.text_sub)
        for (i in 0 until 3) {
            val on = i == index
            iconViews[i]?.setColorFilter(if (on) active else inactive)
            labelViews[i]?.setTextColor(if (on) active else inactive)
            dotViews[i]?.visibility = if (on) View.VISIBLE else View.INVISIBLE
        }
        centerPill?.let { pill ->
            val target = if (index == TAB_CREATE) 1.06f else 1.0f
            ValueAnimator.ofFloat(pill.scaleX, target).apply {
                duration = 160
                addUpdateListener { pill.scaleX = it.animatedValue as Float; pill.scaleY = pill.scaleX }
                start()
            }
        }
        if (notify) onSelect(index)
    }

    fun current(): Int = selected
}
