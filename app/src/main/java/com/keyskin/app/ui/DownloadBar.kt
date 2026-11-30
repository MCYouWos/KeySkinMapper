package com.keyskin.app.ui

import com.keyskin.app.data.Palette
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.keyskin.app.R
import kotlin.math.min

/**
 * 下载弹窗里的圆角进度条，照 app 内 [M3Slider] 的观感自绘：
 *
 * · 轨道（slider_track）与已下载段（primary）都是满圆角胶囊，和设置页滑条同一个体系；
 * · 两者各自再描一圈 1.2dp 细边——未完成段用墨色、已完成段用主按钮描边色，跟弹窗按钮同一观感；
 * · 系统 ProgressBar 的进度右端会被 clip 切成方角，这里按实际宽度重新算圆角，短进度也是圆头。
 *
 * 对外只暴露 max / progress 两个入口，调用处仍然按 ProgressBar 的写法用。
 */
class DownloadBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var max: Int = 100

    var progress: Int = 0
        set(value) {
            field = value.coerceIn(0, if (max > 0) max else 0)
            invalidate()
        }

    private val d = resources.displayMetrics.density
    /** 条本身的高度：8dp，描边画在它的外侧，所以控件高度再多留一点 */
    private val barH = 8f * d
    private val strokeW = 1.2f * d
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val cTrack = context.getColor(R.color.slider_track)
    private val cActive get() = Palette.primary(context)
    private val cStrokeTrack = context.getColor(R.color.ink)
    private val cStrokeActive get() = Palette.primaryBorder(context)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val need = (barH + strokeW * 2f + d).toInt()
        setMeasuredDimension(
            resolveSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(need, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val cy = h / 2f
        val top = cy - barH / 2f
        val bot = cy + barH / 2f
        // 左右各让出半个描边宽，描边才不会被控件边界切掉
        val left = strokeW / 2f + 0.5f
        val right = w - strokeW / 2f - 0.5f
        if (right - left <= barH) return
        val r = barH / 2f

        // 先填色再描细边，跟滑条、按钮的描边同一套画法
        fun pill(l: Float, t: Float, rr: Float, b: Float, radius: Float, fill: Int, stroke: Int) {
            paint.style = Paint.Style.FILL
            paint.color = fill
            canvas.drawRoundRect(l, t, rr, b, radius, radius, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = strokeW
            paint.color = stroke
            canvas.drawRoundRect(l, t, rr, b, radius, radius, paint)
            paint.style = Paint.Style.FILL
        }

        pill(left, top, right, bot, r, cTrack, cStrokeTrack)

        val span = right - left
        val frac = if (max > 0) (progress.toFloat() / max).coerceIn(0f, 1f) else 0f
        val filled = span * frac
        if (filled > strokeW) {
            // 不到一个圆角宽时右端也收成圆头，避免方角
            pill(left, top, left + filled, bot, min(r, filled / 2f), cActive, cStrokeActive)
        }
    }
}
