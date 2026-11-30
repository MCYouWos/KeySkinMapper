package com.keyskin.app.ui

import android.content.Context
import android.view.View
import com.keyskin.app.overlay.Haptics

/**
 * 列表「长按拖动排序」的统一手感：主页按键列表和映射操作列表共用这一套参数，
 * 以后要调长按时长 / 抬起幅度，只改这里两处就一起变。
 */
object DragStyle {

    /** 长按多少毫秒开始拖（主页与映射操作列表都用这个值） */
    const val LONG_PRESS_MS = 450L

    /** 拖动中这一行的透明度 */
    const val DRAG_ALPHA = 0.9f

    /** 拖动中这一行抬起的阴影高度（dp） */
    const val DRAG_ELEVATION_DP = 8f

    /** 开始拖动时那一下触感（毫秒） */
    const val DRAG_HAPTIC_MS = 25

    /** 把被拖的行抬起来 */
    fun raise(view: View) {
        view.alpha = DRAG_ALPHA
        view.elevation = DRAG_ELEVATION_DP * view.resources.displayMetrics.density
    }

    /** 松手后复位 */
    fun reset(view: View) {
        view.alpha = 1f
        view.elevation = 0f
    }

    fun haptic(context: Context) {
        Haptics.buzz(context, DRAG_HAPTIC_MS)
    }
}
