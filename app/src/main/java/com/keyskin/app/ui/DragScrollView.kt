package com.keyskin.app.ui

import com.keyskin.app.data.Palette
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.ScrollView
import com.keyskin.app.R
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 带可拖动滚动条的 ScrollView。
 *
 * 上一版一直像「一根粘在列表上的线」，根因在画布坐标：
 * ScrollView 的 dispatchDraw 拿到的是**内容坐标**的画布——父容器画它之前已经按
 * (mTop - scrollY) 平移过了，所以直接按视口坐标画，滚动条就会跟着内容一起上下跑，
 * 永远不在右侧该出现的位置。绘制前必须 canvas.translate(0, scrollY) 把画布搬回视口坐标。
 *
 * 这一版的行为：
 * - 滚动条固定在右边，长度 = 可视高度 / 内容高度，位置 = scrollY / 可滚距离，只按比例移动；
 * - 右侧 28dp 整条区域按住即可拖动：按在细条上直接跟手拖，按在轨道空白处先跳到该处再拖；
 * - 只要一动就立刻出现（不做淡入，避免滑了两下才看见），静止约 1.2 秒后淡出；
 * - 只是滚页面时保持很淡（[SCROLL_VISIBILITY]），按住它拖动才整根上色；
 * - 手势用视口坐标（自身滚动不会改变 onTouchEvent 收到的坐标），位移严格等于手指位移。
 */
class DragScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ScrollView(context, attrs, defStyleAttr) {

    private val dp = resources.displayMetrics.density
    private val trackWidth = 3f * dp
    private val thumbWidth = 7f * dp
    private val edgeInset = 5f * dp
    private val minThumbHeight = 40f * dp
    private val grabZoneWidth = 28f * dp
    private val thumbGrabSlack = 12f * dp

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = context.getColor(R.color.ink_hint)
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Palette.primary(context)
    }

    private val thumbRect = RectF()
    private val trackRect = RectF()

    private var barTop = 0f
    private var barHeight = 0f
    private var trackTop = 0f
    private var trackHeight = 0f
    private var barAlpha = 0f

    private var fadeAnim: ValueAnimator? = null
    private val hideRunnable = Runnable { fadeTo(0f) }

    private var dragging = false
    private var downY = 0f
    private var downScroll = 0
    private var snapTravel = 0f
    private var snapSpan = 0

    /** 内容超过这个高度就被截断成可滚动区域；0 表示不限制（默认行为不变） */
    var maxHeightPx: Int = 0
        set(value) {
            field = value
            requestLayout()
        }

    init {
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        setWillNotDraw(false)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val max = maxHeightPx
        if (max > 0 && measuredHeight > max) setMeasuredDimension(measuredWidth, max)
    }

    /** 最大可滚距离：子 View 高度与框架上报值取较大者。 */
    private fun scrollSpan(viewport: Int): Int {
        val childSpan = if (childCount > 0) {
            getChildAt(0).height + paddingTop + paddingBottom - viewport
        } else {
            0
        }
        val apiSpan = computeVerticalScrollRange() - computeVerticalScrollExtent()
        return max(max(childSpan, apiSpan), 0)
    }

    /** 按当前 scrollY 换算滚动条在**视口坐标**里的位置；内容不够滚时返回 false。 */
    private fun measureBar(): Boolean {
        val viewport = height - paddingTop - paddingBottom
        if (viewport <= 0) return false
        val span = scrollSpan(viewport)
        if (span <= 0) return false

        trackTop = paddingTop + edgeInset
        trackHeight = viewport - edgeInset * 2
        val content = viewport + span
        val ratio = viewport.toFloat() / content.toFloat()
        barHeight = min(trackHeight, max(trackHeight * ratio, minThumbHeight))
        val travel = trackHeight - barHeight
        val f = (scrollY.toFloat() / span.toFloat()).coerceIn(0f, 1f)
        barTop = trackTop + travel * f

        // 贴在控件右边（也就是屏幕边）画，不受内容内边距影响：内边距是留给文字的，滚动条不能跑到文字栏里，
        // 否则为了避开它就得给正文加右边距，整段文字看着就偏左了
        val right = width - edgeInset
        thumbRect.set(right - thumbWidth, barTop, right, barTop + barHeight)
        trackRect.set(
            right - thumbWidth / 2f - trackWidth / 2f,
            trackTop,
            right - thumbWidth / 2f + trackWidth / 2f,
            trackTop + trackHeight
        )
        return true
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!measureBar() || barAlpha <= 0.01f) return
        // 画布此刻是内容坐标：先平移回视口坐标，滚动条才钉在右边
        canvas.save()
        canvas.translate(0f, scrollY.toFloat())
        // 轨道只在按住拖动时出现，平时不画，免得右侧多出一条常驻灰线
        if (dragging) {
            trackPaint.alpha = (40 * barAlpha).roundToInt()
            canvas.drawRoundRect(trackRect, trackWidth / 2f, trackWidth / 2f, trackPaint)
        }
        val radius = thumbWidth / 2f
        thumbPaint.alpha = (255 * barAlpha).roundToInt()
        canvas.drawRoundRect(thumbRect, radius, radius, thumbPaint)
        canvas.restore()
    }

    private fun fadeTo(target: Float) {
        fadeAnim?.cancel()
        if (abs(barAlpha - target) < 0.01f) return
        // 出现要立刻（一滑动就得看见），消失才做淡出动画
        if (target > barAlpha) {
            barAlpha = target
            invalidate()
            return
        }
        fadeAnim = ValueAnimator.ofFloat(barAlpha, target).apply {
            duration = 300L
            addUpdateListener {
                barAlpha = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /**
     * 显示滚动条：
     * - 只是滚页面（没碰它）→ 淡到 [SCROLL_VISIBILITY]，几乎只是一点痕迹；
     * - 手指按在它上面拖动 → 目标 1，整根上色；
     * - 静止 [HOLD_MS] 后淡出到 0。
     */
    private fun showBar(hold: Boolean = true) {
        removeCallbacks(hideRunnable)
        fadeTo(if (dragging) 1f else SCROLL_VISIBILITY)
        if (hold) postDelayed(hideRunnable, HOLD_MS)
    }

    /** 按下点是否落在右侧抓取带里（纵向不限，整根细条的上下位置都能抓）。 */
    private fun inGrabZone(ev: MotionEvent): Boolean {
        val viewport = height - paddingTop - paddingBottom
        if (viewport <= 0) return false
        if (scrollSpan(viewport) <= 0) return false
        return ev.x >= width - grabZoneWidth
    }

    private fun startDrag(ev: MotionEvent) {
        if (!measureBar()) return
        dragging = true
        snapSpan = scrollSpan(height - paddingTop - paddingBottom)
        snapTravel = trackHeight - barHeight

        // 按在细条本体上：不跳，直接跟手拖；按在轨道空白处：先把滚动条挪到手指位置
        val onThumb = ev.y >= thumbRect.top - thumbGrabSlack && ev.y <= thumbRect.bottom + thumbGrabSlack
        if (!onThumb && snapTravel > 0f) {
            val f = ((ev.y - trackTop - barHeight / 2f) / snapTravel).coerceIn(0f, 1f)
            scrollTo(0, (f * snapSpan).roundToInt())
            measureBar()
        }
        downY = ev.y
        downScroll = scrollY
        showBar(hold = false)
        parent?.requestDisallowInterceptTouchEvent(true)
        invalidate()
    }

    private fun moveDrag(ev: MotionEvent) {
        if (snapTravel <= 0f || snapSpan <= 0) return
        val target = downScroll + (ev.y - downY) * snapSpan / snapTravel
        scrollTo(0, target.roundToInt().coerceIn(0, snapSpan))
        invalidate()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && inGrabZone(ev)) {
            startDrag(ev)
            if (dragging) {
                // 抓取带里的按下归滚动条，内容区不再接手这一串手势
                return true
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (dragging) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> moveDrag(ev)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    showBar()
                }
            }
            return true
        }
        return super.onTouchEvent(ev)
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (!dragging) showBar()
        invalidate()
    }

    private companion object {
        const val HOLD_MS = 1200L

        /** 只滚页面时滚动条的可见度：很淡的一层痕迹，按住拖动才整根上色 */
        const val SCROLL_VISIBILITY = 0.18f
    }
}
