package com.keyskin.app.data

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * 多语言：跟随系统 / 简体中文 / 繁體中文 / English /日本語。
 *
 * 和 [ThemeMode] 同一套做法：Activity 在 attachBaseContext 时按设置改掉
 * Configuration 里的 locale，资源解析就会去取对应语言的 strings.xml。
 * 不走 AppCompat，纯 framework 的 createConfigurationContext 足够。
 *
 * Android 13 起还跟系统的「设置 > 应用 > 云键 > 语言」打通：
 * - 系统里指定过语言就认系统的（用户在那里改，App 界面必须跟着变）；
 * - App 内选完语言也会写回系统，两处始终是同一个值。
 */
object LocaleManager {

    const val FOLLOW_SYSTEM = "system"
    const val ZH_CN = "zh"
    const val ZH_TW = "zh-rTW"
    const val EN = "en"
    const val JA = "ja"

    private const val PREFS = "keyskin"
    private const val KEY = "app_language"

    fun get(context: Context): String {
        // 系统里指定过应用语言就以系统为准
        systemCode(context)?.let { return it }
        val raw = prefs(context)
            .getString(KEY, FOLLOW_SYSTEM) ?: FOLLOW_SYSTEM
        return when (raw) {
            ZH_CN, ZH_TW, EN, JA -> raw
            else -> FOLLOW_SYSTEM
        }
    }

    fun set(context: Context, code: String) {
        prefs(context).edit().putString(KEY, code).apply()
    }

    /** applicationContext 在 attachBaseContext 阶段还是 null，这里兜底用传入的 context */
    private fun prefs(context: Context) =
        (context.applicationContext ?: context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isFollowSystem(context: Context): Boolean = get(context) == FOLLOW_SYSTEM

    /** 当前实际生效的语言（「跟随系统」时取系统语言） */
    fun current(context: Context): String = when (val code = get(context)) {
        ZH_CN, ZH_TW, EN, JA -> code
        else -> {
            val sys = (context.applicationContext ?: context).resources.configuration.locale
            when {
                sys.language == "zh" && (sys.country == "TW" || sys.country == "HK") -> ZH_TW
                sys.language == "zh" -> ZH_CN
                sys.language == "ja" -> JA
                else -> EN
            }
        }
    }

    /** 把配置里的 locale 改成用户选的，再交给 Activity，资源就切过去了 */
    fun wrap(base: Context): Context {
        val code = get(base)
        if (code == FOLLOW_SYSTEM) return base
        val locale = localeOf(code)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    /** 当前生效语言缓存：null = 跟随系统。I18n 等没有 Context 的翻译入口靠它取语言 */
    @Volatile
    var activeLang: String? = null
        private set

    /** 全局生效：切语言时同步 Locale.setDefault + 缓存 activeLang，Service / Toast / I18n 都能跟 */
    fun applyDefault(context: Context) {
        val code = get(context)
        activeLang = if (code == FOLLOW_SYSTEM) null else code
        if (code != FOLLOW_SYSTEM) {
            Locale.setDefault(localeOf(code))
        }
    }

    /**
     * 系统「设置 > 应用 > 云键 > 语言」里指定过的语言；没指定（或 Android 12 及以下）返回 null。
     * 只读，不产生任何副作用，可以在 attachBaseContext 之类的早期阶段调用。
     */
    fun systemCode(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return runCatching {
            val lm = context.getSystemService(android.app.LocaleManager::class.java) ?: return null
            val list = lm.applicationLocales
            if (list.isEmpty) null else codeOf(list[0])
        }.getOrNull()
    }

    /**
     * 把 App 内选的语言写进系统「应用语言」（Android 13 及以上），两处保持一致。
     * 「跟随系统」就是把系统里云键的专属语言清掉。
     *
     * 返回 true 表示系统值确实被改动了 —— 这时系统会按新 locale 重建所有页面，
     * 调用方不要再自己 recreate，否则会连跳两次。
     */
    fun pushToSystem(context: Context, code: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return runCatching {
            val lm = context.getSystemService(android.app.LocaleManager::class.java) ?: return false
            val target = if (code == FOLLOW_SYSTEM) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(tagOf(code))
            }
            if (lm.applicationLocales == target) return false
            lm.applicationLocales = target
            true
        }.getOrDefault(false)
    }

    /** 系统里那个 Locale → App 内部的四语代号 */
    private fun codeOf(l: Locale): String = when {
        l.language == "zh" && (l.script == "Hant" || l.country == "TW" ||
            l.country == "HK" || l.country == "MO") -> ZH_TW
        l.language == "zh" -> ZH_CN
        l.language == "ja" -> JA
        else -> EN
    }

    /** 内部四语代号 → 写进系统用的语言标签（跟 res/xml/locale_config.xml 对齐） */
    private fun tagOf(code: String): String = when (code) {
        ZH_CN -> "zh-Hans"
        ZH_TW -> "zh-TW"
        JA -> "ja"
        else -> "en"
    }

    private fun localeOf(code: String): Locale = when (code) {
        ZH_TW -> Locale("zh", "TW")
        EN -> Locale.ENGLISH
        JA -> Locale.JAPANESE
        else -> Locale.SIMPLIFIED_CHINESE
    }
}
