package com.keyskin.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.widget.TextView

/**
 * 带描边的文字按钮：先用描边色按 STROKE 画一遍字，再用字色按 FILL 盖上去，
 * 得到真正的「黑边黄字」效果（setShadowLayer 只会糊出一圈阴影）。
 * 用法跟普通 TextView 一样，额外设置 [strokeWidth] / [strokeColor] 即可。
 */
class StrokeTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : TextView(context, attrs) {

    /** 描边宽度（像素），0 表示不描边 */
    var strokeWidth: Float = 0f
    /** 描边颜色 */
    var strokeColor: Int = Color.BLACK

    override fun onDraw(canvas: Canvas) {
        val px = strokeWidth
        if (px <= 0f) {
            super.onDraw(canvas)
            return
        }
        val p = paint
        val fillColor = p.color
        p.style = Paint.Style.STROKE
        p.strokeWidth = px
        p.strokeJoin = Paint.Join.ROUND
        p.color = strokeColor
        super.onDraw(canvas)
        p.style = Paint.Style.FILL
        p.color = fillColor
        super.onDraw(canvas)
    }
}
