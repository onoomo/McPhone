package com.mc.fuwuqi.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.mc.fuwuqi.R
import kotlin.math.max
import kotlin.math.min

/**
 * 全 Android 7–17 兼容的毛玻璃引擎。
 *
 * 不使用 RenderScript（API 31 废弃）、RenderEffect（API 31+）或 BlurMaskFilter
 * （硬件加速下不可靠），统一采用「页面级截图 → 降采样 → 盒式模糊 → 双线性放大」，
 * 整页只捕获一次，所有玻璃栏/玻璃卡片共享同一张模糊缓存，滚动与刷新开销极低。
 */
object GlassEngine {

    private val surfaces = LinkedHashSet<GlassSurface>()
    private var cachedBlur: Bitmap? = null
    private var cachedRootWidth = 1
    private var cachedRootHeight = 1
    private val cachedRootLoc = IntArray(2)
    private var cachedUiMode = -1
    private var capturing = false

    fun register(surface: GlassSurface) {
        surfaces += surface
    }

    fun unregister(surface: GlassSurface) {
        surfaces -= surface
    }

    /** 页面内容变化后调用：重新捕获整页背景并通知所有玻璃组件重绘。 */
    fun bindPage(root: View?) {
        if (root == null || capturing) return
        root.post {
            if (root.width <= 0 || root.height <= 0 || capturing) return@post
            // 深浅色切换后丢弃旧主题模糊缓存，避免日间浅蓝模糊叠到夜间卡片上变成深灰块
            val uiMode = root.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK
            if (cachedUiMode != -1 && cachedUiMode != uiMode) cachedBlur = null
            cachedUiMode = uiMode
            capturing = true
            val sample = 0.16f
            val sw = max(1, (root.width * sample).toInt())
            val sh = max(1, (root.height * sample).toInt())
            val small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(small)
            canvas.scale(sw / root.width.toFloat(), sh / root.height.toFloat())
            val prev = surfaces.map { it.view().visibility }
            try {
                surfaces.forEach { it.view().visibility = View.INVISIBLE }
                root.draw(canvas)
            } catch (_: Throwable) {
                // 绘制中的临时状态异常不应影响页面
            } finally {
                surfaces.forEachIndexed { i, s -> s.view().visibility = prev[i] }
                capturing = false
            }
            cachedBlur = boxBlur(boxBlur(small, 2), 2)
            cachedRootWidth = root.width
            cachedRootHeight = root.height
            root.getLocationOnScreen(cachedRootLoc)
            surfaces.forEach { it.view().invalidate() }
        }
    }

    /** 把缓存中对应 target 所在区域的模糊背景绘制到 target 的 canvas 上。 */
    fun drawBlurFor(target: View, canvas: Canvas, paint: Paint) {
        val bmp = cachedBlur ?: return
        val loc = IntArray(2)
        target.getLocationOnScreen(loc)
        val sxRatio = bmp.width.toFloat() / cachedRootWidth
        val syRatio = bmp.height.toFloat() / cachedRootHeight
        val x = ((loc[0] - cachedRootLoc[0]) * sxRatio).toInt()
        val y = ((loc[1] - cachedRootLoc[1]) * syRatio).toInt()
        val w = (target.width * sxRatio).toInt().coerceAtLeast(1)
        val h = (target.height * syRatio).toInt().coerceAtLeast(1)
        if (x >= bmp.width || y >= bmp.height) return
        val src = Rect(
            x.coerceAtLeast(0),
            y.coerceAtLeast(0),
            min(bmp.width, x + w),
            min(bmp.height, y + h),
        )
        if (src.isEmpty) return
        val dst = RectF(
            (src.left - x) / sxRatio,
            (src.top - y) / syRatio,
            (src.right - x) / sxRatio,
            (src.bottom - y) / syRatio,
        )
        canvas.drawBitmap(bmp, src, dst, paint)
    }

    /** 三次盒式模糊（水平 + 垂直，各两轮），纯 Kotlin，API 24+ 稳定。 */
    private fun boxBlur(src: Bitmap, radius: Int): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val tmp = IntArray(pixels.size)
        val out = IntArray(pixels.size)
        blurHorizontal(pixels, tmp, w, h, radius)
        blurVertical(tmp, out, w, h, radius)
        val dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        dst.setPixels(out, 0, w, 0, 0, w, h)
        return dst
    }

    private fun blurHorizontal(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val window = 2 * r + 1
        for (y in 0 until h) {
            var sumA = 0; var sumR = 0; var sumG = 0; var sumB = 0
            val row = y * w
            for (k in -r..r) {
                val p = src[row + k.coerceIn(0, w - 1)]
                sumA += p ushr 24; sumR += (p shr 16) and 0xFF
                sumG += (p shr 8) and 0xFF; sumB += p and 0xFF
            }
            for (x in 0 until w) {
                dst[row + x] = (sumA / window shl 24) or
                    (sumR / window shl 16) or (sumG / window shl 8) or (sumB / window)
                val out = src[row + (x - r).coerceIn(0, w - 1)]
                val inn = src[row + (x + r + 1).coerceIn(0, w - 1)]
                sumA += (inn ushr 24) - (out ushr 24)
                sumR += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                sumG += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                sumB += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }

    private fun blurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val window = 2 * r + 1
        for (x in 0 until w) {
            var sumA = 0; var sumR = 0; var sumG = 0; var sumB = 0
            for (k in -r..r) {
                val p = src[k.coerceIn(0, h - 1) * w + x]
                sumA += p ushr 24; sumR += (p shr 16) and 0xFF
                sumG += (p shr 8) and 0xFF; sumB += p and 0xFF
            }
            for (y in 0 until h) {
                dst[y * w + x] = (sumA / window shl 24) or
                    (sumR / window shl 16) or (sumG / window shl 8) or (sumB / window)
                val out = src[(y - r).coerceIn(0, h - 1) * w + x]
                val inn = src[(y + r + 1).coerceIn(0, h - 1) * w + x]
                sumA += (inn ushr 24) - (out ushr 24)
                sumR += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                sumG += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                sumB += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }
}

interface GlassSurface {
    fun view(): View
    fun refreshBlur()
}

/** 玻璃质感绘制委托：圆角裁剪 + 模糊/半透明底 + 顶部高光 + 1px 描边。 */
class GlassPainter(private val view: View) {
    var cornerDp: Float = 18f
    var tintAlpha: Float = 0.72f
    var strokeEnabled: Boolean = true
    var blurEnabled: Boolean = true
    var backgroundEnabled: Boolean = true

    private val path = Path()
    private val blurPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { isAntiAlias = true }
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.4f }

    fun draw(canvas: Canvas) {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (w <= 0 || h <= 0 || !backgroundEnabled) return
        val r = cornerDp * view.resources.displayMetrics.density
        path.reset()
        path.addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(path)
        if (blurEnabled) {
            GlassEngine.drawBlurFor(view, canvas, blurPaint)
        }
        val ctx = view.context
        tintPaint.color = blendWithAlpha(ctx.getColor(R.color.glass_tint), tintAlpha)
        canvas.drawRect(0f, 0f, w, h, tintPaint)
        // 顶部高光，模拟玻璃折光
        val gloss = ctx.getColor(R.color.glass_gloss)
        glossPaint.shader = android.graphics.LinearGradient(
            0f, 0f, 0f, h * 0.55f,
            gloss, Color.TRANSPARENT, android.graphics.Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h * 0.55f, glossPaint)
        canvas.restore()

        if (strokeEnabled) {
            strokePaint.color = ctx.getColor(R.color.glass_stroke)
            val inset = 0.7f
            canvas.drawRoundRect(inset, inset, w - inset, h - inset, r, r, strokePaint)
        }
    }

    private fun blendWithAlpha(color: Int, alpha: Float): Int {
        val a = (Color.alpha(color) * alpha).toInt().coerceIn(0, 255)
        return (a shl 24) or (color and 0x00FFFFFF)
    }
}

/** 玻璃 LinearLayout：直接替换 Ui.card()，所有现有页面自动获得玻璃框。 */
open class GlassLinearLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : LinearLayout(context, attrs), GlassSurface {

    val painter = GlassPainter(this)

    init {
        setWillNotDraw(false)
        GlassEngine.register(this)
    }

    override fun view(): View = this
    override fun refreshBlur() = invalidate()

    override fun dispatchDraw(canvas: Canvas) {
        painter.draw(canvas)
        super.dispatchDraw(canvas)
    }

    override fun onDetachedFromWindow() {
        GlassEngine.unregister(this)
        super.onDetachedFromWindow()
    }
}

/** 玻璃 FrameLayout：用于底部悬浮低栏、顶部玻璃栏。 */
open class GlassFrameLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : FrameLayout(context, attrs), GlassSurface {

    val painter = GlassPainter(this)

    init {
        setWillNotDraw(false)
        GlassEngine.register(this)
    }

    override fun view(): View = this
    override fun refreshBlur() = invalidate()

    override fun dispatchDraw(canvas: Canvas) {
        painter.draw(canvas)
        super.dispatchDraw(canvas)
    }

    override fun onDetachedFromWindow() {
        GlassEngine.unregister(this)
        super.onDetachedFromWindow()
    }
}
