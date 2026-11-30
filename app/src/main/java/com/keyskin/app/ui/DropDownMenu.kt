package com.keyskin.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.keyskin.app.R

/**
 * 自绘的下拉菜单：锚在触发它的那一行上，左边缘和宽度都严格等于那一行。
 *
 * 之前用系统 Spinner，它的弹窗会按「Spinner 自身 padding + 弹窗背景 padding」再算一次水平偏移
 * （AOSP Spinner 的 computeContentWidth 里 setHorizontalOffset(spinnerPaddingLeft)），
 * 结果弹窗被推得往右偏、还比那一行更宽，看着是右对齐。
 * 这里 PopupWindow 直接 showAsDropDown(anchor, 0, dy)，位置完全可控；
 * 展开/收起动画沿用系统 Spinner 下拉那一套（淡入 + 轻微放大），条目按下走原生水波纹。
 */
object DropDownMenu {

    fun show(
        anchor: View,
        labels: List<String>,
        selected: Int,
        onPick: (Int) -> Unit,
    ) {
        val ctx = anchor.context
        val density = ctx.resources.displayMetrics.density

        var popup: PopupWindow? = null

        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (6 * density).toInt()
            setPadding(0, pad, 0, pad)
            setBackgroundResource(R.drawable.bg_spinner_popup)
        }

        labels.forEachIndexed { index, label ->
            val item = itemView(ctx, label, index == selected, density)
            item.setOnClickListener {
                popup?.dismiss()
                onPick(index)
            }
            content.addView(
                item,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        val width = anchor.width.coerceAtLeast((120 * density).toInt())

        // 先量一遍高度，再决定往下还是往上翻：跟系统下拉一样，靠近屏幕底部时钻到上方展开，
        // 不会被屏幕下沿裁掉一半
        content.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val contentHeight = content.measuredHeight

        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val screenHeight = anchor.rootView.height.takeIf { it > 0 }
            ?: ctx.resources.displayMetrics.heightPixels
        val gap = (2 * density).toInt()
        val safe = (8 * density).toInt()
        val spaceBelow = screenHeight - (loc[1] + anchor.height) - gap
        val spaceAbove = loc[1] - gap
        // 下面放不下、上面更宽裕，就翻到上方
        val dropUp = contentHeight + safe > spaceBelow && spaceAbove >= contentHeight + safe

        popup = PopupWindow(
            content,
            width,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true,
        ).apply {
            isOutsideTouchable = true
            isFocusable = true
            // 弹窗得有个非空背景（哪怕全透明），否则点空白处不会自动收起
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = 8f * density
            // 系统 Spinner 下拉的展开/收起动画
            animationStyle = R.style.DropDownAnim
        }

        // showAsDropDown 的 y 偏移是相对锚点底边：负数往上，正好把弹窗摆到这一行上方
        val yOffset = if (dropUp) -(contentHeight + anchor.height + gap) else gap
        popup.showAsDropDown(anchor, 0, yOffset)
        // 下拉菜单同样是独立窗口，补刷一次当前配色
        content.post { runCatching { AccentTint.applyToWindow(ctx, content) } }
    }

    private fun itemView(
        ctx: Context,
        label: String,
        checked: Boolean,
        density: Float,
    ): TextView = TextView(ctx).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(ctx.getColor(if (checked) R.color.ink else R.color.ink_secondary))
        if (checked) setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = false
        setPadding(
            (14 * density).toInt(), (14 * density).toInt(),
            (14 * density).toInt(), (14 * density).toInt(),
        )
        minHeight = (30 * density).toInt()
        isClickable = true
        // 原生水波纹：跟系统列表一样的按下反馈，圆角跟着弹窗走
        background = rowRipple(ctx, density)
    }

    private fun rowRipple(ctx: Context, density: Float): RippleDrawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
            setColor(Color.WHITE)
        }
        return RippleDrawable(
            ColorStateList.valueOf(ctx.getColor(R.color.ripple)),
            null,
            mask,
        )
    }
}
