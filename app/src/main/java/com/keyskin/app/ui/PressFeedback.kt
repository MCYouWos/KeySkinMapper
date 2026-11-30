package com.keyskin.app.ui

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

/**
 * 给不是 Button 的“按钮”（比如带描边的 TextView / LinearLayout）补一套按下缩小反馈。
 * Button 走主题里的 stateListAnimator，不需要这个。
 */
fun View.attachPressScale(pressedScale: Float = 0.94f, downMs: Long = 90) {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                v.animate().cancel()
                // downMs 小一点：轻点时也能看出「缩下去」，不会还没到目标值就松手了
                v.animate().scaleX(pressedScale).scaleY(pressedScale)
                    .setDuration(downMs).setInterpolator(DecelerateInterpolator()).start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_OUTSIDE -> {
                v.animate().cancel()
                v.animate().scaleX(1f).scaleY(1f)
                    .setDuration(200).setInterpolator(OvershootInterpolator(2.4f)).start()
            }
        }
        false
    }
}


/**
 * 全 App 按钮统一动画：递归扫一遍界面，给「长得像按钮」的可点击视图补上
 * 和设置页、权限卡片组一致的按下缩小 + Q 弹回弹（系统 Button 走主题里的
 * stateListAnimator，这里跳过，避免两套动画打架）。
 *
 * 判定有两条路：
 * 1) 背景是 App 的按钮类 drawable（bg_btn_* / bg_pill_* / bg_tab_pill / bg_icon_button）；
 * 2) 兜底：可点击 + 可聚焦 + 高度不超过 60dp（按钮、胶囊都是 40~50dp，列表行更高），
 *    这样即使背景是代码里临时画的渐变胶囊也能吃到反馈。
 * 列表行、卡片、开关、滑条一律排除，不会整行跟着缩。
 */
fun applyButtonPressScale(root: View, scale: Float = 0.93f) {
    if (root !is android.widget.Button && root !is android.widget.SeekBar &&
        root !is com.keyskin.app.ui.ToggleSwitch &&
        root.isClickable && root.background != null && isButtonLike(root)
    ) {
        root.attachPressScale(scale)
    }
    if (root is ViewGroup) {
        for (i in 0 until root.childCount) applyButtonPressScale(root.getChildAt(i), scale)
    }
}

private fun isButtonLike(view: View): Boolean {
    // 明确是按钮背景
    if (matchesButtonBackground(view)) return true
    // 兜底：按钮的典型形状（矮而可聚焦），列表行 / 卡片都比这高
    val h = view.height.takeIf { it > 0 } ?: view.layoutParams?.height ?: 0
    return view.isFocusable && h in 1..(60f * view.resources.displayMetrics.density).toInt()
}

private fun matchesButtonBackground(view: View): Boolean {
    val cs = view.background?.constantState ?: return false
    return BUTTON_BG_IDS.any { id ->
        runCatching { view.context.getDrawable(id)?.constantState == cs }.getOrDefault(false)
    }
}

private val BUTTON_BG_IDS = intArrayOf(
    com.keyskin.app.R.drawable.bg_btn_primary,
    com.keyskin.app.R.drawable.bg_btn_outline,
    com.keyskin.app.R.drawable.bg_btn_soft,
    com.keyskin.app.R.drawable.bg_btn_secondary,
    com.keyskin.app.R.drawable.bg_btn_ghost,
    com.keyskin.app.R.drawable.bg_btn_danger,
    com.keyskin.app.R.drawable.bg_btn_fab,
    com.keyskin.app.R.drawable.bg_btn_text,
    com.keyskin.app.R.drawable.bg_pill_ink,
    com.keyskin.app.R.drawable.bg_pill_ink_border,
    com.keyskin.app.R.drawable.bg_pill_seal,
    com.keyskin.app.R.drawable.bg_tab_pill,
    com.keyskin.app.R.drawable.bg_icon_button,
)
