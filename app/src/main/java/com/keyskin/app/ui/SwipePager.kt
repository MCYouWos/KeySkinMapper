package com.keyskin.app.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Scroller

/**
 * 极简左右翻页容器：子 View 按顺序横向排开，手指横向拖才拦截，
 * 竖向滚动留给子 View（列表 / 设置页的 ScrollView）自己处理。
 * 松手按“拖过半屏”或“快速滑动”决定翻到哪一页，其余情况回弹。
 */
class SwipePager @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewGroup(context, attrs) {

    private val scroller = Scroller(context)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    var currentPage: Int = 0
        private set

    /** 页号变化时回调（点击底部按钮、滑动、代码切页都会走到这里） */
    var onPageChanged: ((Int) -> Unit)? = null

    private var dragging = false
    private var lastX = 0f
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var lastMoveX = 0f
    /** 这一串手势的按下点落在横向滚动容器（分组条）上：整串手势都归它，滚到头也不翻页 */
    private var downOnHScroller = false

    private val contentWidth: Int get() = (width - paddingLeft - paddingRight).coerceAtLeast(1)
    private val contentHeight: Int get() = (height - paddingTop - paddingBottom).coerceAtLeast(1)
    private val pageWidth: Int get() = if (childCount > 0) contentWidth else 1
    private val maxScroll: Int get() = (childCount - 1).coerceAtLeast(0) * pageWidth

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val cw = MeasureSpec.makeMeasureSpec(
            (w - paddingLeft - paddingRight).coerceAtLeast(1), MeasureSpec.EXACTLY
        )
        val ch = MeasureSpec.makeMeasureSpec(
            (h - paddingTop - paddingBottom).coerceAtLeast(1), MeasureSpec.EXACTLY
        )
        for (i in 0 until childCount) getChildAt(i).measure(cw, ch)
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        // 内边距要参与排版：横屏时上下要给状态栏/导航栏留位置
        val w = contentWidth
        val h = contentHeight
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            child.layout(paddingLeft + i * w, paddingTop,
                paddingLeft + (i + 1) * w, paddingTop + h)
        }
        scrollTo(currentPage * w, 0)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                downTime = ev.eventTime
                lastX = ev.x
                lastMoveX = ev.x
                dragging = false
                downOnHScroller = isOnHorizontalScroller(ev.x, ev.y)
                if (!scroller.isFinished) scroller.abortAnimation()
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX
                val dy = ev.y - downY
                // 落在滑条上时不抢手势，否则调节器一拖就变成翻页；
                // 按下点落在分组条上时整串手势都归分组条：滚到头继续拖也不会翻页
                if (!dragging && !downOnHScroller && !isOnSlider(ev.x, ev.y) &&
                    kotlin.math.abs(dx) > touchSlop &&
                    kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.4f
                ) {
                    // 横向意图明确：这一串手势归自己，子 View 收到 cancel
                    dragging = true
                    lastX = ev.x
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
        }
        return false
    }

    /**
     * 按下点是不是落在横向滚动容器上（分组条那种 HorizontalScrollView）。
     * 是的话整串手势都让给容器自己滚，滚到头也只是停在边界，不会切成翻页。
     */
    private fun isOnHorizontalScroller(x: Float, y: Float): Boolean {
        for (i in 0 until childCount) {
            val page = getChildAt(i) as? ViewGroup ?: continue
            val ox = (page.left - scrollX).toFloat()
            if (x < ox || x > ox + page.width) continue
            if (hitHorizontalScroller(page, x, y, ox, 0f)) return true
        }
        return false
    }

    private fun hitHorizontalScroller(
        parent: android.view.ViewGroup, x: Float, y: Float, ox: Float, oy: Float,
    ): Boolean {
        for (i in 0 until parent.childCount) {
            val c = parent.getChildAt(i)
            if (c.visibility != View.VISIBLE) continue
            val cl = ox + c.left
            val ct = oy + c.top
            if (x >= cl && x <= cl + c.width && y >= ct && y <= ct + c.height) {
                if (c is android.widget.HorizontalScrollView) return true
            }
            if (c is android.view.ViewGroup &&
                hitHorizontalScroller(c, x, y, cl - c.scrollX, ct - c.scrollY)
            ) return true
        }
        return false
    }

    /** 按下点是不是压在某个 SeekBar（滑条）上——这类子 View 自己吃横向拖动 */
    private fun isOnSlider(x: Float, y: Float): Boolean {
        for (i in 0 until childCount) {
            val page = getChildAt(i) as? ViewGroup ?: continue
            val ox = (page.left - scrollX).toFloat()
            if (x < ox || x > ox + page.width) continue
            if (hitSlider(page, x, y, ox, 0f)) return true
        }
        return false
    }

    private fun hitSlider(parent: android.view.ViewGroup, x: Float, y: Float, ox: Float, oy: Float): Boolean {
        for (i in 0 until parent.childCount) {
            val c = parent.getChildAt(i)
            if (c.visibility != View.VISIBLE) continue
            val cl = ox + c.left
            val ct = oy + c.top
            if (x >= cl && x <= cl + c.width && y >= ct && y <= ct + c.height) {
                if (c is android.widget.SeekBar) return true
            }
            if (c is android.view.ViewGroup &&
                hitSlider(c, x, y, cl - c.scrollX, ct - c.scrollY)
            ) return true
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                lastX = ev.x
                if (!scroller.isFinished) scroller.abortAnimation()
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = lastX - ev.x
                lastMoveX = ev.x
                lastX = ev.x
                val target = (scrollX + dx.toInt()).coerceIn(0, maxScroll)
                scrollTo(target, 0)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val w = pageWidth
                val passed = ev.eventTime - downTime < 260 &&
                    kotlin.math.abs(lastMoveX - downX) > w / 5f
                val nearest = if (passed) {
                    if (lastMoveX < downX) currentPage + 1 else currentPage - 1
                } else {
                    val offset = scrollX + w / 2
                    (offset / w).coerceIn(0, childCount - 1)
                }
                settleTo(nearest.coerceIn(0, childCount - 1))
                dragging = false
            }
        }
        return true
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, 0)
            postInvalidateOnAnimation()
        }
    }

    /** 切到第 index 页；animate 为 false 时直接跳过去 */
    fun setPage(index: Int, animate: Boolean = true) {
        val target = index.coerceIn(0, childCount - 1)
        if (!animate || width == 0) {
            currentPage = target
            scrollTo(target * pageWidth, 0)
            onPageChanged?.invoke(target)
            return
        }
        settleTo(target)
    }

    private fun settleTo(index: Int) {
        val target = index * pageWidth
        if (target == scrollX) {
            if (currentPage != index) {
                currentPage = index
                onPageChanged?.invoke(index)
            }
            return
        }
        scroller.startScroll(scrollX, 0, target - scrollX, 0, 220)
        if (currentPage != index) {
            currentPage = index
            onPageChanged?.invoke(index)
        }
        postInvalidateOnAnimation()
    }

    override fun scrollTo(x: Int, y: Int) {
        super.scrollTo(x.coerceIn(0, maxScroll), y)
    }

    /** 给子 View 用的“这一页里有横向可滚的东西吗”——目前不需要，保留默认行为 */
    override fun shouldDelayChildPressedState(): Boolean = false
}
