package com.keyskin.app.ui

import android.app.Activity
import android.app.Dialog
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * 让弹窗在横竖屏切换（Activity 重建）后自动重新弹出来。
 *
 * 系统的行为是：配置变化时 Activity 被销毁重建，挂在它窗口上的所有 Dialog 一起被 dismiss，
 * 于是弹窗一旋转就消失。这里在弹窗创建时顺手登记「怎么重建它」，并在旧 Activity
 * 保存状态时记下此刻仍在显示的那一个，新 Activity 起来后照原样重放一次。
 *
 * 用法：创建完 AlertDialog 后
 *   DialogKeeper.track(this, dialog, "main.quit") { act -> (act as? MainActivity)?.confirmQuit() }
 * Activity 里两处接线：
 *   onSaveInstanceState -> DialogKeeper.onSaveInstanceState(this)
 *   onCreate 末尾        -> DialogKeeper.restore(this)
 */
object DialogKeeper {

    private class Entry(
        val key: String,
        val dialogRef: WeakReference<Dialog>,
        val rebuild: (Activity) -> Unit,
    )

    private val live = WeakHashMap<Activity, MutableList<Entry>>()
    private var pending: Entry? = null

    /** 登记一个弹窗的重建方式；key 用来区分同一个 Activity 里的不同弹窗 */
    fun track(activity: Activity, dialog: Dialog, key: String, rebuild: (Activity) -> Unit) {
        val list = live.getOrPut(activity) { mutableListOf() }
        list.removeAll { it.key == key }
        list.add(Entry(key, WeakReference(dialog), rebuild))
    }

    /** 在 Activity.onSaveInstanceState 里调用：记下此刻仍在显示的那个弹窗 */
    fun onSaveInstanceState(activity: Activity) {
        val entry = live[activity]?.firstOrNull { it.dialogRef.get()?.isShowing == true } ?: return
        pending = entry
    }

    /** 在新 Activity 的 onCreate 末尾调用：把上个实例里没关掉的弹窗重弹一次 */
    fun restore(activity: Activity) {
        val entry = pending ?: return
        pending = null
        runCatching { entry.rebuild(activity) }
    }
}
