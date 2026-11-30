package com.keyskin.app.data

import android.content.Context

/** 外观类开关的落盘位置（不进配置包，也不影响注入逻辑） */
object UiPrefs {

    private const val FILE = "keyskin_ui"
    private const val KEY_PREDICTIVE_BACK = "predictive_back"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** 预测性返回动画：默认开 */
    fun predictiveBack(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PREDICTIVE_BACK, true)

    fun setPredictiveBack(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PREDICTIVE_BACK, enabled).apply()
    }
}
