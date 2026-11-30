package com.keyskin.app.data

import android.content.Context
import android.content.res.Configuration

/**
 * 深浅色主题：三选一 —— 跟随系统 / 固定浅色 / 固定深色。
 *
 * 不走 AppCompat：Activity 在 attachBaseContext 时按设置把配置里的 uiMode 改掉，
 * 系统就会去取 values-night 里的颜色和主题，所有界面自动跟着变。
 */
object ThemeMode {

    const val SYSTEM = "system"
    const val LIGHT = "light"
    const val DARK = "dark"

    private const val PREFS = "keyskin"
    private const val KEY = "theme_mode"

    fun get(context: Context): String {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, SYSTEM) ?: SYSTEM
        return when (raw) {
            LIGHT, DARK -> raw
            else -> SYSTEM
        }
    }

    /**
     * 模式代际：每切一次深浅色就加一。
     * 切完之后那一拍，页面上的视图还是上一套模式的资源（Activity 还没重建完），
     * 这时候如果拿新模式的派生色去刷它，必然把可读的深墨刷成暗底上的暗字。
     * 刷色那边靠这个记号认出「这批视图是旧代际的」，先放过它们，等重建后再刷。
     */
    @Volatile
    var generation: Int = 0
        private set

    fun set(context: Context, mode: String) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, mode).apply()
        generation++
    }

    fun followSystem(context: Context): Boolean = get(context) == SYSTEM

    /** 当前实际是不是深色（用于“跟随系统”时把开关状态显示对） */
    fun isDark(context: Context): Boolean = when (get(context)) {
        DARK -> true
        LIGHT -> false
        else -> {
            val mode = context.applicationContext.resources.configuration.uiMode
            (mode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
    }

    /** 按设置改掉 uiMode 后再交给 Activity，资源解析就会走 values-night */
    fun wrap(base: Context): Context {
        if (get(base) == SYSTEM) return base
        val config = Configuration(base.resources.configuration)
        val night = if (get(base) == DARK) {
            Configuration.UI_MODE_NIGHT_YES
        } else {
            Configuration.UI_MODE_NIGHT_NO
        }
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        return base.createConfigurationContext(config)
    }
}
