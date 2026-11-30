package com.keyskin.app.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Build
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.keyskin.app.data.UiPrefs
import java.util.WeakHashMap

/**
 * 预测性返回（Android 13+ 手势返回预览）。
 *
 * 系统只有在「App 没有注册返回回调」时，才会在返回手势过程中播放
 * 整个 Activity 的预测动画。所以这里的策略是：
 *  - 开关打开、页面此时不需要拦截返回 → 撤销回调，交给系统默认，动画由系统播；
 *  - 开关关闭、或页面此刻确实要拦截返回（比如编辑页有未保存改动）→ 注册回调。
 *
 * 需要拦截的页面用 [setCallback] 在状态变化时反复调用即可，状态稳定时不会重装。
 */
object PredictiveBack {

    const val API = Build.VERSION_CODES.TIRAMISU

    private val registered = WeakHashMap<Activity, OnBackInvokedCallback>()
    private val current = WeakHashMap<Activity, (() -> Unit)>()

    /** install 过的页面及其自己的拦截逻辑（null = 这一页只需要系统默认返回） */
    private val tracked = WeakHashMap<Activity, (() -> Unit)?>()

    /** 页面创建时调用一次：按开关决定是否交给系统默认 */
    fun install(activity: Activity, custom: (() -> Unit)? = null) {
        if (Build.VERSION.SDK_INT < API) return
        tracked[activity] = custom
        apply(activity)
    }

    /**
     * 开关切换后调用：把还活着的页面全部按最新开关重算一遍。
     * 这样在设置页按一下开关，当前页的下一次返回就立刻走新逻辑，
     * 不用先退出页面、等它下次重建才生效。
     */
    fun applyPrefEverywhere() {
        if (Build.VERSION.SDK_INT < API) return
        tracked.keys.toList().forEach { activity ->
            if (activity.isDestroyed || activity.isFinishing) {
                tracked.remove(activity)
                registered.remove(activity)
                current.remove(activity)
            } else {
                runCatching { apply(activity) }
            }
        }
    }

    /** 按当前开关 + 这一页自己的拦截需求算一次，然后落到注册/撤销上 */
    private fun apply(activity: Activity) {
        val custom = tracked[activity]
        setCallback(activity, UiPrefs.predictiveBack(activity).not() || custom != null, custom)
    }

    /**
     * enabled = 需要自己接管返回（已注册则保持，不重复注册）
     * custom 为空时直接 finish。
     */
    @SuppressLint("NewApi")
    fun setCallback(activity: Activity, enabled: Boolean, custom: (() -> Unit)? = null) {
        if (Build.VERSION.SDK_INT < API) return
        val old = registered[activity]
        if (enabled) {
            val sameLogic = current[activity] === custom && old != null
            if (sameLogic) return
            if (old != null) {
                activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(old)
                registered.remove(activity)
            }
            val cb = OnBackInvokedCallback {
                (custom ?: { activity.finish() })?.invoke()
            }
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb,
            )
            registered[activity] = cb
            if (custom != null) current[activity] = custom
        } else if (old != null) {
            activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(old)
            registered.remove(activity)
            current.remove(activity)
        }
    }
}
