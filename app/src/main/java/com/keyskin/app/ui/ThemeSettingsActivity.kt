package com.keyskin.app.ui

import com.keyskin.app.data.I18n
import android.app.Activity
import com.keyskin.app.ui.DialogKeeper
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.keyskin.app.R
import com.keyskin.app.data.LocaleManager
import com.keyskin.app.data.Palette
import com.keyskin.app.data.PaletteId
import com.keyskin.app.data.ThemeMode
import com.keyskin.app.data.UiPrefs

/**
 * 主题设置（二级页）：跟随系统深浅色、深色模式两个开关。
 * 后续新增的外观选项都放这一页，设置页只留一个入口。
 */
class ThemeSettingsActivity : Activity() {

    private var pendingRecreate: Runnable? = null

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(ThemeMode.wrap(com.keyskin.app.data.LocaleManager.wrap(newBase)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_theme_settings)
        installBackBar()
        initControls()

        runCatching { DialogKeeper.restore(this) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        DialogKeeper.onSaveInstanceState(this)
    }

    private fun initControls() {
        val cbFollow = findViewById<ToggleSwitch>(R.id.cbFollowSystemTheme)
        val cbDark = findViewById<ToggleSwitch>(R.id.cbDarkTheme)
        val darkNote = findViewById<android.widget.TextView>(R.id.tvDarkThemeNote)

        cbFollow.isChecked = ThemeMode.followSystem(this)
        cbDark.isChecked = ThemeMode.isDark(this)
        applyDarkEnabled(cbDark, darkNote, !cbFollow.isChecked)

        val cbPredictiveBack = findViewById<ToggleSwitch>(R.id.cbPredictiveBack)
        cbPredictiveBack.isChecked = UiPrefs.predictiveBack(this)
        cbPredictiveBack.setOnCheckedChangeListener { _, checked ->
            UiPrefs.setPredictiveBack(this, checked)
            // 开关一改就把所有还活着的页面按新状态重算一遍，当前这页立刻生效，
            // 不用先退出去、下一轮返回才看得到效果
            com.keyskin.app.ui.PredictiveBack.applyPrefEverywhere()
        }

        // 语言选择：点开单选框，选完立刻切换并重建所有页面
        val rowLang = findViewById<android.view.View>(R.id.rowLang)
        val langNote = findViewById<android.widget.TextView>(R.id.tvLangNote)
        fun refreshLangNote() {
            langNote.text = languageLabel(LocaleManager.get(this))
        }
        refreshLangNote()
        // 语言这一行是整张卡片级别的大行：之前误把按下缩放挂到了父容器（整张卡片）上，
        // 一按整张卡片就被缩成一团，松手事件没落回来时还会一直卡在缩小状态。
        // 这一行和「跟随系统」「深色模式」等其他设置行保持一致：只用水波纹，不做缩放。
        rowLang.setOnClickListener { showLanguageDialog() }

        cbFollow.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                ThemeMode.set(this, ThemeMode.SYSTEM)
                ToggleSwitch.slowColorForSwitch()
                applyDarkEnabled(cbDark, darkNote, false)
                cbDark.isChecked = ThemeMode.isDark(this)
                if (ThemeMode.isDark(this) != wasDarkBefore()) {
                    (application as? com.keyskin.app.App)?.recreateStoppedActivities(this)
                    recreateAfterSwitchAnim()
                }
            } else {
                // 取消跟随后，保留当前看起来的样子
                ThemeMode.set(this, if (cbDark.isChecked) ThemeMode.DARK else ThemeMode.LIGHT)
                ToggleSwitch.slowColorForSwitch()
                applyDarkEnabled(cbDark, darkNote, true)
            }
        }

        cbDark.setOnCheckedChangeListener { _, checked ->
            if (ThemeMode.followSystem(this)) return@setOnCheckedChangeListener
            val target = if (checked) ThemeMode.DARK else ThemeMode.LIGHT
            if (ThemeMode.get(this) == target) return@setOnCheckedChangeListener
            ThemeMode.set(this, target)
                ToggleSwitch.slowColorForSwitch()
            // 返回后要看到的那几页（主页、设置页…）现在就把它们按新主题重建好，
            // 等用户点返回直接就是成品，不会再先闪一下旧配色
            (application as? com.keyskin.app.App)?.recreateStoppedActivities(this)
            recreateAfterSwitchAnim()
        }

        // ---- 配色方案：只换强调色，纸色与文字不动 ----
        val rowPalette = findViewById<android.view.View>(R.id.rowPalette)
        val tvPaletteTitle = findViewById<android.widget.TextView>(R.id.tvPaletteTitle)
        val tvPaletteNote = findViewById<android.widget.TextView>(R.id.tvPaletteNote)
        val swatch = findViewById<android.view.View>(R.id.vPaletteSwatch)
        tvPaletteTitle.text = I18n.t("配色方案")
        fun refreshPaletteRow() {
            val id = Palette.current(this)
            tvPaletteNote.text = id.displayName(LocaleManager.get(this))
            val d = resources.displayMetrics.density
            swatch.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(Palette.primary(this@ThemeSettingsActivity))
                setStroke((1.4f * d).toInt(), Palette.primaryBorder(this@ThemeSettingsActivity))
            }
        }
        refreshPaletteRow()
        rowPalette.setOnClickListener { showPaletteDialog() }
    }

    /** 8 套配色的色卡：点哪套立刻生效，后台页面一起重建好 */
    private fun showPaletteDialog() {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val body = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(2))
        }
        body.addView(android.widget.TextView(this).apply {
            text = I18n.t("配色方案")
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.text_primary))
            includeFontPadding = false
            // 说明文案已删，不额外补高度，标题和列表之间只留一点自然间距
            setPadding(0, 0, 0, dp(10))
        })

        val current = Palette.current(this)
        var dlg: android.app.Dialog? = null
        var line: android.widget.LinearLayout? = null
        PaletteId.values().forEachIndexed { i, id ->
            if (i % 2 == 0) {
                line = android.widget.LinearLayout(this).apply {
                    orientation = android.widget.LinearLayout.HORIZONTAL
                    layoutParams = android.widget.LinearLayout.LayoutParams(-1, dp(44))
                }
                body.addView(line)
            }
            val cell = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                layoutParams = android.widget.LinearLayout.LayoutParams(0, -1, 1f)
                setPadding(dp(4), 0, dp(4), 0)
                // 按下反馈：整格铺一层当前主色的水波纹，圆角跟弹窗里其它按压区一致。
                // 原来只挂了点击监听、没有任何视觉反馈，点下去像没反应；颜色现取，
                // 切配色 / 切深浅色后按下去也是当前主色，不会停在天空蓝。
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Palette.ripple(this@ThemeSettingsActivity)),
                    null,
                    android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                        cornerRadius = 12f * d
                        setColor(0xFFFFFFFF.toInt())
                    }
                )
            }
            cell.addView(android.view.View(this).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(id.lightPrimary)
                    setStroke((1.2f * d).toInt(), id.lightBorder)
                }
                // 色卡展示的是各套配色自己的主色，不能被当前主题刷掉
                tag = AccentTint.TAG_NO_TINT
                layoutParams = android.widget.LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                    rightMargin = dp(8)
                }
            })
            cell.addView(android.widget.TextView(this).apply {
                text = id.displayName(LocaleManager.get(this@ThemeSettingsActivity))
                textSize = 15f
                setTextColor(getColor(R.color.text_primary))
                if (id == current) setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            cell.setOnClickListener {
                if (id == Palette.current(this@ThemeSettingsActivity)) {
                    dlg?.dismiss()
                    return@setOnClickListener
                }
                Palette.select(this@ThemeSettingsActivity, id)
                ToggleSwitch.slowColorForSwitch()
                dlg?.dismiss()
                // 换色的收尾：
                // 1) 先盖一层截图遮罩，整页重建时不会闪白；
                // 2) 就地刷一遍，当前页立刻变色（不必等重建）；
                // 3) 后台页全部重建，它们 onCreate 里取色的部分（图标 tint、生成的背景）才会跟着变；
                // 4) 当前页 220ms 后自己重建，把这些只取一次色的地方一次补全。
                runCatching {
                    if (com.keyskin.app.ui.TransitionVeil.show(this)) {
                        // 遮罩已经铺上，重建交给它后面去关
                    }
                }
                (application as? com.keyskin.app.App)?.retintAll()
                (application as? com.keyskin.app.App)?.recreateStoppedActivities(this@ThemeSettingsActivity)
                recreateAfterSwitchAnim()
            }
            line?.addView(cell)
        }

        val dialog = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setView(body)
            .setNegativeButton(I18n.t("关闭"), null)
            .create()
        dlg = dialog
        dialog.fitCard(this)
        DialogKeeper.track(this, dialog, "theme.palette") { act ->
            (act as? ThemeSettingsActivity)?.showPaletteDialog()
        }
        dialog.show()
        dialog.applyPillButtonStyle()
    }

    private fun languageLabel(code: String): String = when (code) {
        LocaleManager.ZH_CN -> getString(R.string.lang_zh_cn)
        LocaleManager.ZH_TW -> getString(R.string.lang_zh_tw)
        LocaleManager.EN -> getString(R.string.lang_en)
        LocaleManager.JA -> getString(R.string.lang_ja)
        else -> getString(R.string.lang_follow_system)
    }

    private fun showLanguageDialog() {
        val codes = listOf(
            LocaleManager.FOLLOW_SYSTEM,
            LocaleManager.EN,
            LocaleManager.ZH_CN,
            LocaleManager.ZH_TW,
            LocaleManager.JA,
        )
        val labels = codes.map { languageLabel(it) }.toTypedArray()
        val current = LocaleManager.get(this)
        val checked = codes.indexOf(current).coerceAtLeast(0)
        val density = resources.displayMetrics.density

        // 点选只是先记下来，按「确定」才真正切换：避免手一滑就整 App 换语言
        var pending = checked

        // 仍然是系统那套单选框列表（圆点 + 行间距都是原生的），
        // 只把标题换成「标题 + 一行小字」的自定义标题：
        // setMessage 和 setSingleChoiceItems 一起用会把这个版本的列表挤掉，所以走自定义标题
        val head = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(
                (24 * density).toInt(), (20 * density).toInt(),
                (24 * density).toInt(), (2 * density).toInt(),
            )
        }
        head.addView(android.widget.TextView(this).apply {
            text = getString(R.string.lang_title)
            textSize = 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.text_primary))
            includeFontPadding = false
        })
        head.addView(android.widget.TextView(this).apply {
            text = I18n.t("语言翻译不一定 100% 正确")
            textSize = 12f
            setTextColor(getColor(R.color.ink_hint))
            setPadding(0, (6 * density).toInt(), 0, 0)
        })

        val dlg = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setCustomTitle(head)
            .setSingleChoiceItems(labels, checked) { _, which -> pending = which }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.confirm) { _, _ ->
                val code = codes[pending]
                if (code == LocaleManager.get(this)) return@setPositiveButton
                // 重建前先把当前界面截成一张遮罩盖上去：页面销毁重建时不会露出黑底
                com.keyskin.app.ui.TransitionVeil.show(this)
                LocaleManager.set(this, code)
                // Android 13+ 同时写进系统「应用语言」，两处始终是同一个值
                val systemChanged = LocaleManager.pushToSystem(this, code)
                LocaleManager.applyDefault(this)
                if (systemChanged) {
                    // 系统值改了，系统会按新 locale 重建页面（包括后台那些），这里不再自己重建
                } else {
                    // 把不在前台的页面当场重建，本页最后也重建一次，全部界面一起换语言
                    (application as? com.keyskin.app.App)?.recreateStoppedActivities(this)
                    if (!isFinishing && !isDestroyed) recreate()
                }
            }
            .create()
        dlg.fitCard(this)
        DialogKeeper.track(this, dlg, "theme.language") { act ->
            (act as? ThemeSettingsActivity)?.showLanguageDialog()
        }
        dlg.show()
        dlg.apply { applyPillButtonStyle() }
    }

    private fun applyDarkEnabled(cbDark: ToggleSwitch, note: android.widget.TextView, enabled: Boolean) {
        cbDark.isEnabled = enabled
        cbDark.alpha = if (enabled) 1f else 0.5f
        note.text = if (enabled) I18n.t("关闭跟随系统后可单独开关") else I18n.t("正在跟随系统，先关掉上一项")
    }

    /** 开关动画 180ms，等它播完再重建，否则滑块会被重建直接“闪现”掉 */
    private fun recreateAfterSwitchAnim() {
        // 连点 / 连着换配色时不丢弃请求：把上一次的计时取消、重新排一次，
        // 保证最后一定重建一次。以前这里用「已排过就直接 return」，
        // 快速连切时会漏掉重建 —— 结果控件已经换成新配色，纸色还停在上一套，要重启才恢复。
        pendingRecreate?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }
        // 重建前先把这个界面凝固成一张截图遮罩：新页面画好之后由 App 那边淡出，
        // 切深浅色就不会是一下子变亮 / 变暗，而是「旧界面渐隐、新界面露出来」。
        // 换主题色那条路已经铺过，这里只补没铺的情况。
        runCatching {
            if (!com.keyskin.app.ui.TransitionVeil.isActive()) {
                com.keyskin.app.ui.TransitionVeil.show(this)
            }
        }
        val task = Runnable {
            pendingRecreate = null
            if (!isFinishing && !isDestroyed) recreate()
        }
        pendingRecreate = task
        Handler(Looper.getMainLooper()).postDelayed(task, 220)
    }

    private fun wasDarkBefore(): Boolean {
        val mode = resources.configuration.uiMode
        return (mode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
    }
}
