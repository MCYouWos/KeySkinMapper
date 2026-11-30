package com.keyskin.app.ui

import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView

/**
 * App 内显示应用图标：@mipmap/ic_launcher 是自适应图标（背景层 + 前景层两张图），
 * 在普通 ImageView 里渲染时不会套用系统的图标遮罩，整块画布会露成直角方块。
 * 这里给控件挂一个圆角 outline 并打开 clipToOutline，把图标按圆角矩形裁出来。
 *
 * 注意：部分定制 ROM（如 MagicOS 9 / Android 15）上 CardView 内嵌图片的
 * cornerRadius 裁切会失效，而 clipToOutline 走的是控件自身的渲染裁剪，稳定生效，
 * 赞赏码那张图用的也是同一套办法。
 */
fun ImageView.clipRoundedIcon(radiusDp: Float) {
    val radiusPx = radiusDp * resources.displayMetrics.density
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            if (view.width > 0 && view.height > 0) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            } else {
                outline.setEmpty()
            }
        }
    }
    clipToOutline = true
    // 尺寸或主题变化后让系统重新取一次 outline，避免圆角对不上
    addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.invalidateOutline() }
}
