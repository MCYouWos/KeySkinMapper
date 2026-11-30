package com.keyskin.app.ui

import android.graphics.Rect
import android.view.View
import android.widget.TextView
import androidx.core.view.doOnLayout

/**
 * 让圆形小图标在视觉上对到文字中间。
 *
 * 父容器给 `center_vertical` 只能对齐 TextView 的**外框**，而外框上下被字体的
 * ascent/descent 占着，所以图标看上去总比字低两三像素。这里按「文字的墨迹中心」对齐：
 *
 * - 汉字、假名这类方块字重心比几何中心略低，取基线往上 0.35em（中文下实测最稳）；
 * - 拉丁文按实际笔画包围盒算（`getTextBounds`），全大写的 About 与含小写的
 *   KeySkin release page 各得各的中心，不会换语言就偏掉。
 *
 * 等真正布局完成后再量（`doOnLayout`，不是 `post`——post 可能早于首次布局，量出来是 0）；
 * 写法是赋值而不是累加，重复调用、转屏重建、切语言都不会漂。
 */
fun alignIconToText(icon: View, text: TextView) {
    text.doOnLayout {
        if (text.height <= 0 || icon.height <= 0) return@doOnLayout
        val baseline = text.baseline.toFloat()
        if (baseline <= 0f) return@doOnLayout

        val ratio = if (hasWideGlyphs(text.text)) 0.35f else latinInkRatio(text)
        val target = text.top + baseline - text.textSize * ratio
        val baseCenter = (icon.top + icon.bottom) / 2f - icon.translationY
        icon.translationY = target - baseCenter
    }
}

/** 是否含汉字/假名：它们的墨迹重心比拉丁小写字母更靠下，居中系数要单独给 */
private fun hasWideGlyphs(s: CharSequence): Boolean {
    for (c in s) {
        val code = c.code
        if (code in 0x2E80..0x9FFF) return true      // 汉字（含扩展）
        if (code in 0xF900..0xFAFF) return true      // 兼容汉字
        if (code in 0x3040..0x30FF) return true      // 平假名、片假名
        if (code in 0xFF01..0xFF60) return true      // 全角标点/字母
    }
    return false
}

/**
 * 拉丁文的视觉中心：用笔画包围盒（相对基线，top 为负）的垂直中点折成 em 比例。
 * 量不出来（字体异常）时退回小写字母的 x 高度中心 0.26em。
 */
private fun latinInkRatio(text: TextView): Float {
    val ink = Rect()
    val s = text.text.toString()
    if (s.isEmpty()) return 0.26f
    text.paint.getTextBounds(s, 0, s.length, ink)
    if (ink.height() <= 0) return 0.26f
    return -(ink.top + ink.bottom) / 2f / text.textSize
}
