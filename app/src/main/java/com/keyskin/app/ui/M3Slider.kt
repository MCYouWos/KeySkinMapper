package com.keyskin.app.ui

import com.keyskin.app.data.Palette
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.SeekBar
import com.keyskin.app.R

/**
 * Material 3 Expressive 滑条（按 material3 1.5.x 的 Slider 规格自绘）：
 * · 轨道 16dp 高、满圆角；已选段主色，未选段淡容器色
 * · 把手 4dp × 44dp 竖向胶囊，主色，两侧各留 6dp 空隙把轨道断开
 * · 轨道右端 4dp 端点小圆点，拉满时隐去
 *
 * 触摸由本控件自己处理（按下即跟手滑动），并向监听器回调 fromUser = true，
 * 因此 setMax / setProgress / setOnSeekBarChangeListener 用法与原生 SeekBar 一致。
 */
class M3Slider @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.seekBarStyle
) : SeekBar(context, attrs, defStyleAttr) {

    private val d = resources.displayMetrics.density
    private val trackH = 16f * d
    private val trackHPressed = 8f * d
    private val handleW = 4f * d
    private val handleWPressed = 2f * d
    private val handleH = 30f * d
    private val gap = 6f * d
    /** 左右各内缩 2dp：留一点点，轨道端点不会顶到卡片边线，视觉上仍与上面的文字对齐 */
    private val sidePad = 2f * d
    private val stopR = 2f * d
    private val stopInset = 10f * d

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    private val cActive get() = Palette.primary(context)
    private val cInactive get() = Palette.sliderTrack(context)
    /** 描边色：和主按钮的描边同源，滑条看起来才和按钮一个体系 */
    private val cStroke get() = Palette.primaryBorder(context)
    /**
     * 未选段描边：跟滑条上方那行标签同色（当前主题墨）。
     * 原来写死 context.getColor(R.color.ink)，深色模式下就是一根纯白线，
     * 切配色/切深浅也不会跟着变，所以在 getter 里现取。
     */
    private val cStrokeInactive get() = Palette.ink(context)
    private val strokeW = 1.2f * d

    private var pressFrac = 0f
    private var pressAnim: android.animation.ValueAnimator? = null

    private var userListener: OnSeekBarChangeListener? = null
    private var dragging = false
    /** 这次手势判定成了纵向滑动（滚页面），后面的 MOVE 一律忽略，也不改值 */
    private var verticalGesture = false
    private var slop = 0
    private var downX = 0f
    private var downY = 0f

    init {
        setProgressDrawable(null)
        thumb = null
        thumbOffset = 0
        splitTrack = false
        minimumHeight = (48f * d).toInt()
        // 左右各内缩 2dp：轨道两端跟卡片里文字的左/右边界基本齐平（以前多缩 12dp，
        // 滑条看起来比上面的标签往里缩了一截；完全不缩又会顶到卡片边线）
        setPadding(sidePad.toInt(), 0, sidePad.toInt(), 0)
        slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
        // 去掉系统 SeekBar 的背景涟漪：热点算不到位置时会画在左上角，变成一团灰圆
        setBackground(null)
    }

    /** 监听器由本控件持有：拖动时按 fromUser = true 回调；代码 setProgress 仍按 fromUser = false 回调 */
    override fun setOnSeekBarChangeListener(l: SeekBar.OnSeekBarChangeListener?) {
        userListener = l
        super.setOnSeekBarChangeListener(l)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val h = (48f * d).toInt() + paddingTop + paddingBottom
        if (measuredHeight < h) setMeasuredDimension(measuredWidth, h)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 按下只记坐标：不抢手势、不改值，等方向判清楚再说
                downX = event.x
                downY = event.y
                dragging = false
                verticalGesture = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (verticalGesture) return true
                if (!dragging) {
                    val dx = Math.abs(event.x - downX)
                    val dy = Math.abs(event.y - downY)
                    // 纵向位移先过阈值 → 判为滚页面，这次手势不再当滑条用
                    if (dy > slop && dy > dx) {
                        verticalGesture = true
                        return true
                    }
                    if (dx <= slop) return true
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    isPressed = true
                    animatePress(true)
                    userListener?.onStartTrackingTouch(this)
                }
                applyFromX(event.x)
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (verticalGesture) {
                    verticalGesture = false
                    return true
                }
                if (dragging) {
                    applyFromX(event.x)
                    dragging = false
                    isPressed = false
                    animatePress(false)
                    userListener?.onStopTrackingTouch(this)
                    performClick()
                } else if (Math.abs(event.x - downX) <= slop && Math.abs(event.y - downY) <= slop) {
                    // 纯点按（没拖动）：按点到的位置跳值
                    applyFromX(event.x)
                    userListener?.onStartTrackingTouch(this)
                    userListener?.onStopTrackingTouch(this)
                    performClick()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                verticalGesture = false
                if (dragging) {
                    dragging = false
                    isPressed = false
                    animatePress(false)
                    userListener?.onStopTrackingTouch(this)
                }
                return true
            }
        }
        return true
    }

    /** 按下/松开时轨道 16dp ↔ 8dp 的收细动画 */
    private fun animatePress(pressed: Boolean) {
        pressAnim?.cancel()
        val from = pressFrac
        val to = if (pressed) 1f else 0f
        pressAnim = android.animation.ValueAnimator.ofFloat(from, to).apply {
            duration = 160L
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener {
                pressFrac = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun applyFromX(x: Float) {
        val left = paddingLeft.toFloat()
        val avail = (width - paddingRight).toFloat() - left
        if (avail <= 0f) return
        val frac = ((x - left) / avail).coerceIn(0f, 1f)
        val lower = if (android.os.Build.VERSION.SDK_INT >= 26) min else 0
        val span = max - lower
        val target = lower + Math.round(frac * span)
        if (target == progress) return
        // 先摘掉系统的监听器，避免 progress 赋值再回抛一次 fromUser = false
        super.setOnSeekBarChangeListener(null)
        progress = target
        super.setOnSeekBarChangeListener(userListener)
        invalidate()
        userListener?.onProgressChanged(this, target, true)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val left = paddingLeft.toFloat()
        val right = (w - paddingRight).toFloat()
        if (right - left < trackH) return

        val th = trackH + (trackHPressed - trackH) * pressFrac
        val hw = handleW + (handleWPressed - handleW) * pressFrac
        val rOut = th / 2f
        val rIn = 2f * d
        val radiiFull = floatArrayOf(
            rOut, rOut, rIn, rIn, rIn, rIn, rOut, rOut
        )
        val radiiSmall = floatArrayOf(
            rIn, rIn, rOut, rOut, rOut, rOut, rIn, rIn
        )

        val cy = h / 2f
        val top = cy - th / 2f
        val bot = cy + th / 2f

        val lower = if (android.os.Build.VERSION.SDK_INT >= 26) min else 0
        val span = max - lower
        val frac = if (span > 0) (progress - lower).toFloat() / span else 0f
        val hx = left + (right - left) * frac

        paint.alpha = if (isEnabled) 255 else 140

        // 先填色再描一圈 1.2dp 细边，和弹窗 / 页面按钮的描边保持同一观感
        fun drawPillPath(fill: Int, stroke: Int) {
            paint.style = Paint.Style.FILL
            paint.color = fill
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = strokeW
            paint.color = stroke
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.FILL
        }

        fun drawDot(fill: Int, stroke: Int, cx: Float, cyy: Float, r: Float) {
            paint.style = Paint.Style.FILL
            paint.color = fill
            canvas.drawCircle(cx, cyy, r, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = strokeW
            paint.color = stroke
            canvas.drawCircle(cx, cyy, r, paint)
            paint.style = Paint.Style.FILL
        }

        // 未选段（底色淡，描边也用淡一档的墨色，避免整条太重）
        val iLeft = (hx + hw / 2f + gap).coerceAtMost(right)
        if (right > iLeft) {
            path.reset()
            path.addRoundRect(iLeft, top, right, bot, radiiSmall, Path.Direction.CW)
            drawPillPath(cInactive, cStrokeInactive)
        }

        // 已选段
        val aRight = (hx - hw / 2f - gap).coerceAtLeast(left)
        if (aRight > left) {
            path.reset()
            path.addRoundRect(left, top, aRight, bot, radiiFull, Path.Direction.CW)
            drawPillPath(cActive, cStroke)
        }

        // 端点小圆点
        if (frac < 0.995f) {
            drawDot(cActive, cStroke, right - stopInset, cy, stopR)
        }

        // 竖向胶囊把手
        path.reset()
        path.addRoundRect(
            hx - hw / 2f, cy - handleH / 2f, hx + hw / 2f, cy + handleH / 2f,
            hw / 2f, hw / 2f, Path.Direction.CW
        )
        // 把手只有 4dp 宽，再描边会糊成一条，这里只填色不描边
        paint.style = Paint.Style.FILL
        paint.color = cActive
        canvas.drawPath(path, paint)

        paint.alpha = 255
    }
}
