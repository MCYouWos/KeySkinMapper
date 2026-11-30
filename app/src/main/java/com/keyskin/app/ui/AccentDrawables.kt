package com.keyskin.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import com.keyskin.app.data.Palette

/**
 * 跟配色一起变的 drawable。
 *
 * 布局 XML 里的背景是编译期定死的 @color/primary，换不了，
 * 所以按钮这类「实心胶囊」在页面建好后用这里现画一个，颜色取当前方案。
 */
object AccentDrawables {

    private fun dp(ctx: Context, v: Float) = (v * ctx.resources.displayMetrics.density).toInt()

    /** 实心主按钮：主色填充 + 深一档描边 + 主色水波纹，圆角 100dp 的胶囊 */
    fun primaryPill(ctx: Context): Drawable {
        val r = dp(ctx, 100f).toFloat()
        val fill = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
            setColor(Palette.primary(ctx))
            setStroke(dp(ctx, 1.4f), Palette.primaryBorder(ctx))
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
            setColor(0x33FFFFFF)
        }
        return RippleDrawable(ColorStateList.valueOf(Palette.ripple(ctx)), fill, mask)
    }

    /** 底部导航选中态的淡色胶囊 */
    fun tabPill(ctx: Context): Drawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(ctx, 100f).toFloat()
        setColor(Palette.tabPill(ctx))
    }

    /** 单选框：圆形，未选中是主题色细环，选中是主题色实心 + 中心小圆点（别做成方形） */
    fun radioButton(ctx: Context): Drawable {
        val d = ctx.resources.displayMetrics.density
        val size = dp(ctx, 18f)

        val off = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(android.graphics.Color.TRANSPARENT)
            setStroke((1.4f * d).toInt(), Palette.primaryBorder(ctx))
            setSize(size, size)
        }
        // 选中：外圈是空心的一圈线，里面一颗实心圆点（之前反了：外圈填实、中心挖白点）
        val ring = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(android.graphics.Color.TRANSPARENT)
            setStroke((1.6f * d).toInt().coerceAtLeast(1), Palette.primary(ctx))
            setSize(size, size)
        }
        val dot = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Palette.primary(ctx))
            setSize(dp(ctx, 9f), dp(ctx, 9f))
        }
        val on = LayerDrawable(arrayOf(ring, dot))
        on.setLayerSize(1, dp(ctx, 9f), dp(ctx, 9f))
        on.setLayerGravity(1, android.view.Gravity.CENTER)

        return android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), on)
            addState(intArrayOf(), off)
        }
    }

    /**
     * 复选框 / 单选框：未选中是主题色细框，选中是主题色实心 + 白勾。
     * 原来这两种是写死的墨色框 + @color/primary 实心，换配色时框线还是墨色。
     */
    fun checkBox(ctx: Context): Drawable {
        val d = ctx.resources.displayMetrics.density
        val box = dp(ctx, 16f)

        val off = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 2f * d
            setColor(android.graphics.Color.TRANSPARENT)
            setStroke((1.2f * d).toInt(), Palette.primaryBorder(ctx))
            setSize(box, box)
        }

        val fill = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 2f * d
            setColor(Palette.primary(ctx))
            setSize(box, box)
        }
        val tick = ctx.getDrawable(com.keyskin.app.R.drawable.ic_check)
        val on = LayerDrawable(arrayOf(fill, tick))
        on.setLayerSize(1, dp(ctx, 10f), dp(ctx, 10f))
        on.setLayerGravity(1, android.view.Gravity.CENTER)

        return android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), on)
            addState(intArrayOf(), off)
        }
    }
}
