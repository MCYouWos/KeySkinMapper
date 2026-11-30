package com.keyskin.app.ui

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.ImageView

/**
 * 页面重建时的「截图遮罩」过渡。
 *
 * 换语言 / 重建页面时 Activity 的窗口会整个移除再新建，中间那一帧没有任何内容，
 * 只剩主题的 windowBackground（深色模式下就是全黑），看起来就是闪一下。
 *
 * 这里在重建前把当前界面画成一张位图，用独立的系统窗口（TYPE_APPLICATION_OVERLAY，
 * 靠 App 本来就有的悬浮窗权限）盖在最上层：它不属于任何 Activity，页面销毁重建都不会
 * 带走它，所以从视觉上是「旧界面凝固 → 新界面画好 → 淡出」，中间不会露黑。
 *
 * 拿不到悬浮窗权限、或截图失败时 show() 返回 false，调用方照原样重建即可，不影响功能。
 */
object TransitionVeil {

    private var overlay: View? = null
    private var wm: WindowManager? = null
    private val handler = Handler(Looper.getMainLooper())

    fun isActive(): Boolean = overlay != null

    /** 盖一层当前界面的快照；成功返回 true */
    fun show(activity: Activity): Boolean {
        if (overlay != null) return true
        val app: Context = activity.applicationContext
        if (!Settings.canDrawOverlays(app)) return false
        return runCatching {
            val decor = activity.window?.decorView ?: return false
            if (decor.width <= 0 || decor.height <= 0) return false
            val shot = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            decor.draw(Canvas(shot))

            val manager = app.getSystemService(WindowManager::class.java) ?: return false
            val view = ImageView(app).apply {
                setImageBitmap(shot)
                scaleType = ImageView.ScaleType.FIT_XY
                isClickable = false
                isFocusable = false
            }
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            )
            manager.addView(view, lp)
            overlay = view
            wm = manager
            // 兜底：万一新页面一直没来（进程被杀、页面被 finish），1.5 秒后自己撤掉
            handler.postDelayed({ dismiss() }, 1500)
            true
        }.getOrDefault(false)
    }

    /** 新界面已画好：淡出这层快照 */
    fun dismiss() {
        val v = overlay ?: return
        val manager = wm
        overlay = null
        wm = null
        handler.removeCallbacksAndMessages(null)
        runCatching {
            // 360ms 的淡出：切深浅色时是整页由亮转暗 / 由暗转亮，快了一晃眼，慢一点更护眼
            v.animate().alpha(0f).setDuration(360).withEndAction {
                runCatching { manager?.removeView(v) }
            }.start()
        }.onFailure {
            runCatching { manager?.removeView(v) }
        }
    }
}
