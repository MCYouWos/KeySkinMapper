package com.keyskin.app.ui

import android.content.Context
import android.os.Build

/**
 * 页面「横着摆还是竖着摆」的统一判断。
 *
 * 不能再看 `configuration.orientation`：设备横着放的时候，系统小窗 / 分屏里的窗口
 * 只有巴掌宽，但 orientation 仍然是 landscape，于是底栏会被挪到左边，
 * 小窗里整页挤成一条。也不能看 `screenWidthDp`，部分 ROM 在小窗里依旧报整块屏幕的宽度。
 *
 * 这里按**当前窗口自己的像素尺寸**算（WindowMetrics，取不到再退回显示尺寸），
 * 阈值照 KernelSU Style UI Kit 的 useNavigationRail：840dp 以上，
 * 或 600dp 以上且高宽比小于 1.2 才算真的宽。
 */
object LayoutMode {

    /** 竖着摆：底栏在底部，顶栏是「标题、副标题，主操作行在下面」 */
    const val NAV_BOTTOM = 0

    /** 横着摆：底栏挪到左侧，顶栏并成一行（横屏全屏、中等宽窗口） */
    const val NAV_RAIL = 1

    /** 横着摆，但窗口又矮又窄：顶栏右侧那颗按钮只留图标（侧栏也收到 72dp） */
    const val NAV_RAIL_COMPACT = 2

    /** 底栏留在底部，但窗口接近正方形：顶栏照样用紧凑那版，不然竖着摆太占高度 */
    const val NAV_BOTTOM_COMPACT = 3

    /** 顶栏是否需要紧凑排法（不管是走侧栏还是留底栏） */
    fun headerCompact(mode: Int): Boolean =
        mode == NAV_RAIL_COMPACT || mode == NAV_BOTTOM_COMPACT

    fun mode(context: Context): Int {
        val dm = context.resources.displayMetrics
        var w = dm.widthPixels
        var h = dm.heightPixels
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val wm = context.getSystemService(android.view.WindowManager::class.java)
                val bounds = wm?.currentWindowMetrics?.bounds
                if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                    w = bounds.width()
                    h = bounds.height()
                }
            }
        }
        return mode(w, h, dm.density)
    }

    fun sideRail(context: Context): Boolean = mode(context) != NAV_BOTTOM

    /** 按像素尺寸判断（页内已能量到尺寸时直接传进来） */
    fun mode(widthPx: Int, heightPx: Int, density: Float): Int {
        if (widthPx <= 0 || heightPx <= 0 || density <= 0f) return NAV_BOTTOM
        val w = widthPx / density
        val h = heightPx / density
        return when {
            w >= 840f -> NAV_RAIL
            w >= 600f && h / w < 1.2f -> NAV_RAIL
            // 上下分屏那种又矮又宽的窗口（含 1:1 分屏、小窗拉到方形）：宽度不到 600dp，
            // 但宽比高大，竖向也不宽裕。再用贴底的摆法，标题、主操作、列表就全挤成一坨，
            // 所以这里一律走侧栏；横向也紧，顶栏用紧凑那版
            w < 600f && w > h -> NAV_RAIL_COMPACT
            else -> NAV_BOTTOM
        }
    }

    fun sideRail(widthPx: Int, heightPx: Int, density: Float): Boolean =
        mode(widthPx, heightPx, density) != NAV_BOTTOM
}
