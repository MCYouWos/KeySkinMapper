package com.keyskin.app.overlay

import android.content.Context
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

/**
 * 盖在某个按键图案上的小触摸层：
 * - 轻点/按住 → 切换按下态
 * - 未锁定时拖动 → 直接移动这个键（正常运行模式下调位置）
 * 只覆盖图案本身，所以空白区域仍然是点击穿透的。
 */
class TouchCatcherView(
    context: Context,
    private val uid: String,
    private val target: OverlayView,
    private val callbacks: Callbacks,
) : View(context) {

    interface Callbacks {
        /** 手指开始拖动（还没真正移动）：用来撤销“按下就立刻执行”的功能操作 */
        fun onDragStart(uid: String)
        fun onDragMove(uid: String, dx: Float, dy: Float)
        fun onDragEnd(uid: String)
    }

    private val slop = 8f * resources.displayMetrics.density
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false

    init {
        isClickable = true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                lastX = event.rawX
                lastY = event.rawY
                dragging = false
                target.pressItem(uid, true)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (target.isItemLocked(uid)) return true
                if (!dragging) {
                    if (hypot(event.rawX - downX, event.rawY - downY) < slop) return true
                    dragging = true
                    callbacks.onDragStart(uid)
                }
                val dx = event.rawX - lastX
                val dy = event.rawY - lastY
                lastX = event.rawX
                lastY = event.rawY
                callbacks.onDragMove(uid, dx, dy)
                return true
            }

            MotionEvent.ACTION_UP -> {
                target.pressItem(uid, false)
                if (dragging) callbacks.onDragEnd(uid)
                dragging = false
                performClick()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                target.pressItem(uid, false)
                if (dragging) callbacks.onDragEnd(uid)
                dragging = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
