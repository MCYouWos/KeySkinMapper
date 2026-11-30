package com.keyskin.app.ui

import android.graphics.Paint
import android.widget.TextView

/**
 * 并排按钮的文字自适应。
 *
 * 为什么不用 `android:autoSizeTextType`：它只在 API 26 起生效，而且一旦和
 * ellipsize 撞上会先给省略号，不是我们要的「宁可小一点也要完整显示」。
 * 这里直接拿文字的 [Paint] 量宽度：从 [maxSp] 起步，放不下就 0.5sp 一档往下缩，
 * 缩到 [minSp] 为止。只缩不放，避免和布局测量来回抖动。
 */
object FitText {

    /** 布局完成后按按钮实际宽度自适应一次（GONE / 还没量出宽度的直接跳过） */
    fun button(btn: TextView, maxSp: Float = 15.5f, minSp: Float = 9.5f) {
        btn.post { fit(btn, maxSp, minSp) }
    }

    private fun fit(btn: TextView, maxSp: Float, minSp: Float) {
        val text = btn.text?.toString().orEmpty()
        if (text.isEmpty()) return
        // 可用宽度 = 按钮宽度减去左右内边距，再留 2px 余量防止临界处又折行
        val inner = btn.width - btn.paddingLeft - btn.paddingRight - 2
        if (inner <= 0) return

        val paint = Paint(btn.paint)
        val density = btn.resources.displayMetrics.scaledDensity
        var sp = maxSp
        while (sp > minSp) {
            paint.textSize = sp * density
            if (paint.measureText(text) <= inner) break
            sp -= 0.5f
        }
        if (sp < minSp) sp = minSp

        val current = btn.textSize / density
        if (current > sp) btn.setTextSize(sp)
    }
}
