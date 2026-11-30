package com.keyskin.app.ui

import com.keyskin.app.data.Palette
import com.keyskin.app.data.I18n
import com.keyskin.app.Toasts
import android.app.Activity
import com.keyskin.app.ui.DialogKeeper
import android.os.Bundle
import android.widget.TextView
import com.keyskin.app.BuildConfig
import com.keyskin.app.R
import android.widget.Toast

/**
 * 关于页：当前版本信息、更新日志、作者信息。
 * 更新日志从 assets/changelog.txt 读取，找不到就显示内置的简版。
 */
class AboutActivity : Activity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.keyskin.app.data.ThemeMode.wrap(com.keyskin.app.data.LocaleManager.wrap(newBase)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_about)

        installBackBar()

        val versionLine = runCatching {
            val info = packageManager.getPackageInfo(packageName, 0)
            val code = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            "v${info.versionName} ($code)"
        }.getOrDefault("v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")

        findViewById<TextView>(R.id.tvAboutVersion).text = "$versionLine\n$packageName"

        // 检查更新：点这一行进 App 内的「云键发布页」
        findViewById<android.view.View>(R.id.rowCheckUpdate).setOnClickListener { openReleasePage() }

        // 应用图标：自适应图标在 App 内不自动套遮罩，按圆角矩形裁切后再显示；
        // 圆角跟下方赞赏码预览图保持同一个 20dp
        findViewById<android.widget.ImageView>(R.id.ivAppIcon).clipRoundedIcon(20f)

        // 赞赏码：图片按底板圆角裁切（描边由外层底板绘制，不受裁剪影响）
        val art = findViewById<android.widget.ImageView>(R.id.ivRewardCode).apply {
            val r = (20 * resources.displayMetrics.density).toInt()
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, r.toFloat())
                }
            }
            clipToOutline = true
        }
        // 赞赏码只给简体中文看：其他语言下没有收款/扫码这一套，换成作者头像，
        // 「扫码可以支持作者」那行字也一起去掉（点开看全图的行为保留）
        if (simpleChinese()) {
            art.setImageResource(R.drawable.reward_code_thumb)
            art.contentDescription = getString(R.string.str_0007)
        } else {
            art.setImageResource(R.drawable.author_avatar)
            art.contentDescription = I18n.t("作者头像")
            findViewById<TextView>(R.id.tvRewardHint).visibility = android.view.View.GONE
        }

        art.setOnClickListener { showRewardFull() }
        findViewById<TextView>(R.id.tvAboutAuthor).text = I18n.t("作者：YouWos")

        // 外部链接：作者卡片最下面那一排线框胶囊，以后新的链接往后面 add 就行
        addAuthorLink(R.drawable.bilibili_icon, "Bilibili") { openBilibili() }
        // 源码与发行版都在 GitHub：跟在 Bilibili 后面，同一个胶囊样式
        addAuthorLink(R.drawable.github_icon, "GitHub") { openGitHub() }

        renderChangelog()

        findViewById<android.widget.Button>(R.id.btnProUnlock).setOnClickListener { onProButtonClick() }
        refreshProButton()

        runCatching { DialogKeeper.restore(this) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        DialogKeeper.onSaveInstanceState(this)
    }

    /** 检查更新：进 App 内的发布页（二级页顶栏 + WebView + 底栏复制提取码） */
    private fun openReleasePage() {
        startActivity(android.content.Intent(this, WebViewActivity::class.java))
    }

    /** 现在是不是简体中文：赞赏码只在这一种语言下显示 */
    private fun simpleChinese(): Boolean =
        com.keyskin.app.data.LocaleManager.current(this) == com.keyskin.app.data.LocaleManager.ZH_CN

    /** 作者卡片下方那一排外部链接：一颗小号线框胶囊，图标 + 文字，点开 App 内网页页 */
    private fun addAuthorLink(iconRes: Int, label: String, onClick: () -> Unit) {
        val row = findViewById<android.widget.LinearLayout>(R.id.llAuthorLinks)
        val density = resources.displayMetrics.density
        val chip = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            // 左边不留内边距：胶囊本身就在卡片内容区的左边缘，图标才能和上面几行文字对齐；
            // 留了内边距的话要么图标右移错位，要么靠负 margin 挤出去、按下时波纹左边被裁
            setPadding(
                0,
                (4 * density).toInt(),
                (12 * density).toInt(),
                (4 * density).toInt(),
            )
            isClickable = true
            // 只要水波纹，不要按下缩小再回弹（跟全 App 入口行一致）
            isFocusable = false
            // 透明底、不要描边（描边宽度给 0），按下只有水波纹
            // 并显式告诉刷色：这颗胶囊永远不要边框，别被「透明胶囊补描边」那套逻辑描上
            setTag(R.id.tag_no_stroke, true)
            background = pillRippleBackground(
                density,
                android.graphics.Color.TRANSPARENT,
                getColor(R.color.outline),
                Palette.ripple(this@AboutActivity),
                0f,
            )
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = (8 * density).toInt() }
            setOnClickListener { onClick() }
        }
        chip.addView(android.widget.ImageView(this).apply {
            setImageResource(iconRes)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            // 图标裁掉留白后是满格的，18dp 比文字显重，缩到 15dp 跟文字比例合适
            layoutParams = android.widget.LinearLayout.LayoutParams(
                (15 * density).toInt(),
                (15 * density).toInt(),
            )
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        chip.addView(TextView(this).apply {
            text = label
            textSize = 13f
            // 胶囊文字用粗体（项目里没有带粗体的 typeface 资源，用 TextView 自带的 setTypeface）
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(getColor(R.color.ink))
            // 关掉字体自带的上下留白：默认 includeFontPadding 会把行框撑高，
            // 垂直居中时字形看着比图标低一截，这里让行框贴着字形，跟图标的中线对齐
            includeFontPadding = false
            gravity = android.view.Gravity.CENTER_VERTICAL
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = (6 * density).toInt() }
        })
        row.addView(chip)
    }

    /** 哔哩哔哩：App 内网页页打开作者个人空间，底栏只留「复制URL」，不挂帮助入口 */
    private fun openBilibili() {
        startActivity(
            android.content.Intent(this, WebViewActivity::class.java)
                .putExtra(WebViewActivity.EXTRA_URL, "https://b23.tv/1doDvQk")
                .putExtra(WebViewActivity.EXTRA_TITLE, "Bilibili")
                .putExtra(WebViewActivity.EXTRA_SHOW_CODE, false)
                .putExtra(WebViewActivity.EXTRA_SHOW_HELP, false),
        )
    }

    /** GitHub 仓库：同样走 App 内网页页，不弹外部浏览器；底栏只留「复制URL」 */
    private fun openGitHub() {
        startActivity(
            android.content.Intent(this, WebViewActivity::class.java)
                .putExtra(WebViewActivity.EXTRA_URL, "https://github.com/MCYouWos/KeySkinMapper")
                .putExtra(WebViewActivity.EXTRA_TITLE, "GitHub")
                .putExtra(WebViewActivity.EXTRA_SHOW_CODE, false)
                .putExtra(WebViewActivity.EXTRA_SHOW_HELP, false),
        )
    }

    /** 点赞赏码看整张原图：全屏暗底 + 圆角大图，点任意处或返回键关闭 */
    private fun showRewardFull() {
        val dlg = android.app.Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        val dm = resources.displayMetrics
        val density = dm.density
        val size = minOf(dm.widthPixels, dm.heightPixels) - (48 * density).toInt()

        val root = android.widget.FrameLayout(this)
        root.setBackgroundColor(
            if (com.keyskin.app.data.ThemeMode.isDark(this)) 0xD9101318.toInt() else 0xB3000000.toInt()
        )

        val card = android.widget.FrameLayout(this)
        val radius = (20 * density).toInt()
        card.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = radius.toFloat()
            setColor(if (com.keyskin.app.data.ThemeMode.isDark(this@AboutActivity)) 0xFF15181D.toInt() else 0xFFFFFFFF.toInt())
        }
        card.clipToOutline = true
        card.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius.toFloat())
            }
        }

        val img = android.widget.ImageView(this)
        img.setImageResource(
            if (simpleChinese()) R.drawable.reward_code else R.drawable.author_avatar,
        )
        img.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        card.addView(img, android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT))

        // 深色模式下赞赏码本体是白底（浅色/夜间用的是同一张图），整块放大到全屏会白得刺眼。
        // 在图片上面再盖一层 35% 的纯黑：白底压成浅灰、二维码黑模块依旧清楚，扫码不受影响；
        // 只在深色模式加，浅色模式保持原样。其他语言下换成作者头像时，这层照样加
        // （用户要求：深色下放大也不让亮图闪眼）。遮罩作为 card 的子 View，自然跟随卡片圆角裁切。
        if (com.keyskin.app.data.ThemeMode.isDark(this)) {
            val scrim = android.view.View(this)
            scrim.setBackgroundColor(0x59000000)
            card.addView(scrim, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
        }

        val lp = android.widget.FrameLayout.LayoutParams(size, size)
        lp.gravity = android.view.Gravity.CENTER
        root.addView(card, lp)
        root.setOnClickListener { dlg.dismiss() }
        card.isClickable = true

        dlg.setContentView(root)
        dlg.window?.setLayout(
            android.view.WindowManager.LayoutParams.MATCH_PARENT,
            android.view.WindowManager.LayoutParams.MATCH_PARENT)
        dlg.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0x00000000))
        dlg.window?.setDimAmount(0f)
        dlg.show()
    }

    /** 按钮文字固定「调试工具」：开没开高级版都点了就输口令，口令决定开还是关 */
    private fun refreshProButton() {
        findViewById<android.widget.Button>(R.id.btnProUnlock).text = I18n.t("调试工具")
    }

    private fun onProButtonClick() {
        // 不管当前是开是关，都走同一个口令框：输「更新弹窗」口弹 What's New，
        // 输高级版口令则按当前状态切换（没开就打开，已开就关掉）
        showUnlockDialog()
    }

    /**
     * 调试工具入口：弹一个只有输入框的窗口，校验输入。
     * 口令是公开的（README 与四语说明书里都写着），这里只存加盐 SHA-256 摘要，用来挡随手乱输。
     */
    private fun showUnlockDialog() {
        val store = com.keyskin.app.data.KeyStore(this)
        val input = com.keyskin.app.ui.OutlinedEditText(this).apply {
            // 口令不再限定数字：可以输入任意字符
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setFieldLabel(I18n.t("输入口令"))
            textSize = 18f
            hint = I18n.t("输入后点确定")
            setTextColor(getColor(R.color.text_primary))
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        // 输入框自己带 24dp 内边距，圆角卡片里不会贴到边缘
        val inputWrap = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(24), dp(10), dp(24), 0)
            addView(input)
        }
        val dialog = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setView(inputWrap)
            .setPositiveButton(I18n.t("确定"), null)
            .setNegativeButton(I18n.t("取消"), null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val typed = input.text.toString().trim()
                if (typed.isEmpty()) {
                    Toasts.show(this, I18n.t("请输入口令"))
                    return@setOnClickListener
                }
                if (typed == "更新弹窗") {
                    // 口令就是这四个字：输入它才弹 What's New，
                    // 而且是跟主页升级后自动弹的那只同一个（带「查看更新日志」）
                    dialog.dismiss()
                    com.keyskin.app.ui.WhatsNew.show(this)
                } else if (digest(typed) == PRO_DIGEST) {
                    // 同一句口令管开也管关：没开就打开（附带欢迎说明），已开就关掉
                    dialog.dismiss()
                    if (store.proUnlocked) {
                        store.proUnlocked = false
                        refreshProButton()
                        Toasts.show(this, I18n.t("已关闭高级版"))
                    } else {
                        store.proUnlocked = true
                        refreshProButton()
                        showProWelcomeDialog()
                    }
                } else {
                    Toasts.show(this, I18n.t("输入不正确"))
                }
            }
        }
        DialogKeeper.track(this, dialog, "about.unlock") { act ->
            (act as? AboutActivity)?.showUnlockDialog()
        }
        dialog.fitCard(this)
        dialog.show()
        dialog.apply { applyPillButtonStyle() }
    }

    /** 输对口令后：说清楚刚刚多出了哪些东西，免得用户不知道该点哪里 */
    private fun showProWelcomeDialog() {
        val body = when (com.keyskin.app.data.LocaleManager.current(this)) {
            com.keyskin.app.data.LocaleManager.EN, com.keyskin.app.data.LocaleManager.JA -> """
                · Mapping actions: you can set a repeat mode (fixed count / repeat while held), the repeat count and the repeat interval.
                · Hold mode now also has “repeat while held (alternate)”.
                · Key edit page: auto-blink on hold + blink delay (normal / pressed image alternate while held).
                · Key edit page: state binding (while this key is held, the bound key shows its pressed image too).
                · The button at the bottom of About stays “Debug tools”; enter the passphrase once more to switch back. Nothing you already configured is deleted.
            """.trimIndent()

            com.keyskin.app.data.LocaleManager.ZH_TW -> """
                · 對映操作：可以設「重複方式」（固定次數 / 按住期間一直重複）、重複次數、重複間隔。
                · 按住方式裡多了「按住期間連發（備用）」。
                · 按鍵編輯頁：長按自動閃爍 + 閃爍延遲（按住時正常圖／按下圖來回切換）。
                · 按鍵編輯頁：狀態綁定（按下這個鍵時，綁定的另一個鍵也跟著顯示按下狀態）。
                · 關於頁底部按鈕仍是「偵錯工具」，再輸入一次口令就能退回，既有設定一筆不刪。
            """.trimIndent()

            else -> """
                · 映射操作：可以设「重复方式」（固定次数 / 按住期间一直重复）、重复次数、重复间隔。
                · 按住方式里多了「按住期间连发（备用）」。
                · 按键编辑页：长按自动闪烁 + 闪烁延迟（按住时正常图/按下图来回切）。
                · 按键编辑页：状态绑定（按下这个键时，绑定的另一个键也跟着显示按下态）。
                · 关于页底部按钮仍是「调试工具」，再输入一次口令就能退回去，已有配置一条不删。
            """.trimIndent()
        }
        val cardDlg11 = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("你已经切换到高级版"))
            .setMessage(body)
            .setPositiveButton(I18n.t("确定"), null)
            .setNegativeButton(I18n.t("查看说明书")) { _, _ ->
                startActivity(
                    android.content.Intent(this, ManualActivity::class.java)
                        .putExtra(ManualActivity.EXTRA_JUMP_PRO, true),
                )
            }
            .create()
        DialogKeeper.track(this, cardDlg11, "about.proWelcome") { act ->
            (act as? AboutActivity)?.showProWelcomeDialog()
        }
        cardDlg11.fitCard(this)
        cardDlg11.show()
        cardDlg11?.apply { applyPillButtonStyle() }
    }

    /** 加盐 SHA-256，输出的十六进制摘要用来比对，代码里不出现原始口令 */
    private fun digest(raw: String): String = runCatching {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val bytes = md.digest((SALT + raw).toByteArray())
        bytes.joinToString("") { "%02x".format(it) }
    }.getOrDefault("")

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** 更新日志分两份：标准版一份（无进阶功能相关记录），解锁后一份完整版 */
    private fun loadChangelog(): String {
        val file = if (com.keyskin.app.data.KeyStore(this).proUnlocked) "changelog.txt" else "changelog_std.txt"
        val fromAssets = runCatching {
            assets.open(file).bufferedReader().use { it.readText() }
        }.getOrNull()
        if (!fromAssets.isNullOrBlank()) return fromAssets
        return if (file == "changelog.txt") FALLBACK_LOG else FALLBACK_LOG_STD
    }

    /** 一条日志：抬头（日期 / 时间 / 版本）与条目列表 */
    private class LogEntry(
        val date: String,
        val time: String,
        val version: String,
        val code: String,
        val items: List<String>,
    )

    /** 只取最上面那一条日志（changelog 文件里最新的排在最前） */
    private fun latestEntry(raw: String): LogEntry? {
        val lines = raw.lines()
        val headIndex = lines.indexOfFirst { HEAD_RE.containsMatchIn(it) }
        if (headIndex < 0) return null
        val m = HEAD_RE.find(lines[headIndex]) ?: return null
        val items = ArrayList<String>()
        var i = headIndex + 1
        while (i < lines.size) {
            val trimmed = lines[i].trim()
            if (trimmed.isEmpty()) break
            // 原来那行字符画的横线不再进正文，改用布局里的 App 内分割线
            if (!trimmed.startsWith("═")) {
                items.add(trimmed)
            }
            i++
        }
        return LogEntry(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4], items)
    }

    /** 抬头一行：日期按语言排版，后面跟时间与版本 */
    private fun formatEntryHead(entry: LogEntry): String {
        val lang = com.keyskin.app.data.LocaleManager.current(this)
        val locale = when (lang) {
            com.keyskin.app.data.LocaleManager.EN -> java.util.Locale.ENGLISH
            com.keyskin.app.data.LocaleManager.JA -> java.util.Locale.JAPANESE
            com.keyskin.app.data.LocaleManager.ZH_TW -> java.util.Locale.TRADITIONAL_CHINESE
            else -> java.util.Locale.SIMPLIFIED_CHINESE
        }
        val pattern = when (lang) {
            com.keyskin.app.data.LocaleManager.EN -> "MMM d, yyyy"
            com.keyskin.app.data.LocaleManager.JA,
            com.keyskin.app.data.LocaleManager.ZH_TW -> "yyyy年M月d日"
            else -> "yyyy-MM-dd"
        }
        val date = runCatching {
            java.text.SimpleDateFormat(pattern, locale)
                .format(java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(entry.date)!!)
        }.getOrNull() ?: entry.date
        return "$date ${entry.time}  v${entry.version}(${entry.code})"
    }

    /** 更新日志卡片：抬头 + 正文；正文优先用当前语言的译文，没有译文才用文件里的原文 */
    private fun renderChangelog() {
        val entry = latestEntry(loadChangelog()) ?: return
        findViewById<TextView>(R.id.tvChangelogMeta).text = formatEntryHead(entry)

        val lang = com.keyskin.app.data.LocaleManager.current(this)
        val translated = com.keyskin.app.data.ChangelogText.body(entry.version, lang)
        val body = (translated ?: entry.items.joinToString("\n\n")).trim()
        findViewById<TextView>(R.id.tvAboutChangelog).text = body
    }

    private companion object {
        // changelog 抬头：2026-11-16  16:05   版本 4.4.127（versionCode 648）
        val HEAD_RE = Regex(
            "^\\s*(\\d{4}-\\d{2}-\\d{2})\\s+(\\d{1,2}:\\d{2})\\s+版本\\s+(\\S+?)（versionCode\\s+(\\d+)）",
        )

        // 口令的加盐摘要（只存摘要，不存明文）
        const val SALT = "ks#2026!v2-digest"
        const val PRO_DIGEST = "2286d391a645a8ef645dae04a02072f2b6faf742f35803c413b418e87bf1fc41"

        const val FALLBACK_LOG_STD = """2026-11-30  15:34   版本 1.0（versionCode 1）
════════════════════════════════
· 正式发行通道从 1.0 重新起算 —— 4.x 都是内部调试号，对外首个正式版统一叫 1.0（versionCode 1）；包名 com.keyskin.app 不带 .debug，可与调试版同机并存。
· 签名：改用项目自己的发布密钥（CN=YouWos / OU=KeySkin），不再是 debug 签名，可直接安装，后续正式版能覆盖升级。
· 内容与 4.5.0 一致：关于页 Bilibili 旁边新增 GitHub 入口，检查更新指向 GitHub Releases，四语说明书与 changelog 同步。

2026-11-30  15:17   版本 4.5.0（versionCode 763）
════════════════════════════════
· 加：关于页作者卡片里，Bilibili 旁边新增 GitHub 入口 —— 点开在 App 内网页页打开源码仓库，底栏只留「复制URL」，不跳外部浏览器。
· 改：「检查更新」的发布页从蓝奏云 / Google Drive 全部换成 GitHub Releases —— 简中/繁中/英/日四种语言共用同一个地址，不再需要提取码，底栏那颗「复制提取码」自动收起。
· 改：发布页的帮助正文重写，去掉「蓝奏云把 .apk 改成 .zip」那一条，换成「发布页在 GitHub，中国境内可能不稳定，可下拉刷新 / 重启 App / 换网络」。
· 规范：版本号按 README 的「主.次.补，逢十进一」归位 —— 上一个包误写成 4.4.241（补丁位出现三位），这次统一改成 4.5.0，versionCode 只 +1（763），不从 762 跳号。

2026-11-30  14:19   版本 4.4.240（versionCode 761）
════════════════════════════════
· 开源准备：高级版口令改为公开 —— README 和四语说明书都写明了「9264944243649633744543」，不再需要申请；关于页按钮文案统一叫「调试工具」，同一句口令再输一次就关闭高级版。
· 改：说明书「高级篇 · 一」删掉「解锁后按钮变成『返回标准版』」这类旧说法，按现在的真实行为重写（同一个按钮、同一句话开与关，顺带可输「更新弹窗」）。
· 加：仓库补齐开源要用的文件 —— .gitignore（挡住签名密钥和本机路径）、LICENSE（GPL-3.0）、DISCLAIMER.md（权限逐条解释与风险提示）。

2026-11-24  10:50   版本 4.4.239（versionCode 760）
════════════════════════════════
· 修：「已暂停 · 点击恢复」按钮的文字先显示黑色、约一秒后又变灰 —— 黄底上的墨色字与暂停图标是写死的配色，之前没打免刷标记，全局换色会把那颗低饱和深字按亮度就近归到当前墨色档。现在运行 / 受限 / 暂停三种实心态都打上免刷标记，字色与图标固定，不再被刷灰。

2026-11-23  00:55   版本 4.4.238（versionCode 759）
════════════════════════════════
· 改：关于页底部按钮文案固定成「调试工具」，不再随高级版状态变；点开还是那只口令框——输「更新弹窗」弹更新日志，输高级版口令则按当前状态开或关，已开启时再输一次就关闭高级版。
· 改：输入框回到最初的偏方角（2.5dp），按键预览图框也回到 2dp，胶囊那版撤掉。
· 修：上一版关闭高级版弹窗里多出来的说明文字去掉了，弹窗只剩一个输入框。

2026-11-23  00:48   版本 4.4.237（versionCode 758）
════════════════════════════════
· 修：调试版（包名带 .debug 后缀）用 Shizuku / root 一键开启无障碍没反应 —— 写进系统的组件名是短形式「包名/.overlay.TypingWatcherService」，会按 applicationId 展开成不存在的类；现在改用真实类名拼完整组件名，正式版和调试版都能开。
· 改：输入框圆角改成跟按钮完全一致的全胶囊（半径取框高的一半，也就是按钮 100dp 那一档的实际观感），标题缺口改成裁剪挖弧，标签照旧压在框线上。
· 改：关于页进入高级版后按钮叫「关闭高级版」，点它要先再输一次口令才真正关闭，避免误触；提示文案从「关闭调试」统一改成「关闭高级版」。

2026-11-21  22:56   版本 4.4.236（versionCode 757）
════════════════════════════════
· 改：全 app 的输入框原来都是小方角（2.5dp），跟按钮和卡片不是一套；现在统一改成 14dp 圆角——按键名、键码、延时、次数、震动参数，以及弹窗里的新建分组、口令输入全部一样。
· 改：按键编辑页那两个按键预览图框原来也是 2dp 方角，一起跟到 14dp，跟输入框同一个圆角。

2026-11-21  22:50   版本 4.4.235（versionCode 756）
════════════════════════════════
· 改：「配色方案」那一行按下时的水波纹原来只盖住中间内容区，左右各留一条卡片内边距；现在横向铺到卡片两侧边缘，点哪儿都是整行一起亮。

2026-11-21  22:46   版本 4.4.234（versionCode 755）
════════════════════════════════
· 改：设置页「配色方案」这一行点下去原来没有任何反馈（点了会弹窗，但没有按下感）—— 现在跟下面的「语言」行一样，按下整行浮起水波纹。

2026-11-21  22:07   版本 4.4.233（versionCode 754）
════════════════════════════════
· 改：设置页「配色方案」那一行的图标原来是深色模式的月亮（复制来的错），现在换成调色盘，和主页「主题和语言」卡上的图标一致。
· 改：配色方案弹窗里点那个色卡没有任何按下反馈，点下去像没反应 —— 现在整格铺一层水波纹，颜色取当前主色，换配色 / 切深浅色后按下去也是当前色。

2026-11-19  23:58   版本 4.4.232（versionCode 753）
════════════════════════════════
· 修：把某个键「停用」之后，它原来占的那一小块还会吃掉点击（看不见，但点那儿没反应）—— 现在停用即撤掉那一块的触摸层，图案以外照常穿透。
· 修：注入通道重启或拥堵时，抬手那一下偶尔会丢，按键就卡在按下态、要重进游戏才恢复 —— 抬手指令不再被当成过期丢掉，通道恢复后还会补一次全抬。
· 修：按键设置页那两颗「选择」按钮的描边不跟主题走 —— 描边原来画在了水波纹的遮罩层上，现在画到真正那一层。
· 改：更新后弹的 What's New 与关于页的调试入口合并成同一份实现，以后只改一处。
· 修：二级页左上角的返回箭头原来写死成蓝灰，换配色后不跟主题 —— 现在跟标题文字同一个颜色。
· 修：输入框空着时框里的提示文字（占位符）也不跟配色，一直停在写死的蓝灰 —— 现在跟着主题走。
· 修：网页明明能正常打开，却时不时弹一句「页面加载失败」—— 图片/脚本这类子资源失败、以及刷新或跳转把上一次加载打断，都不再当成整页失败。

2026-11-19  22:56   版本 4.4.231（versionCode 752）
· 链接胶囊图标缩到 15dp
· 链接胶囊图标与文字对齐微调
· 赞赏码按语言区分，作者卡加外部链接胶囊
· 授权安装权限返回后自动继续安装
· 下载进度文字改成正文同色
· 安装弹窗显示文件名，下载进度对齐标题
· 重复模式收起无用输入框，未授予胶囊统一样式
· 切语言加截图遮罩，不再闪黑
· 语言与系统「应用语言」双向同步
· 接入系统「应用语言」入口
· 修复横屏主页缺「关于」图标导致的崩溃
· 语言卡整卡覆盖水波纹
· 主页按键列表行只留水波纹
· 添加功能操作卡片按圆角裁剪
· 下拉行与添加功能操作入口只留水波纹
· 语言行恢复水波纹、去掉按下缩小
· 语言行去掉按下反馈
· 入口行水波纹恢复动画并铺满卡片宽度，图标水波纹改回圆形
· 入口行按下反馈改为整块铺满
· 图标按钮水波纹改为铺满整块热区
· 图标水波纹改为有界圆形，主页关于图标与帮助图标统一 20dip
· 帮助正文 Q 行之后间距改为 0.07
· 修帮助正文折行处的异常空白，段后间距改用 margin 精确控制
· 帮助正文改为段后间距排版（Q 后 0.10、A 后 0.25）
· 修帮助正文折行被行距 span 拉散的问题
· 帮助正文行距按行分档：段首双倍、标签行 1.5 倍、续行单倍
· 帮助正文段内行距改为 1.5 倍，段间仍双倍
· 下载进度条改为自绘圆角条，加描边，进度右端不再是方角
· 帮助正文改为段内单倍、段间双倍行距
· 下拉刷新不再显示「正在加载」，下载进度条改圆角，网页滚动条改回系统
· 帮助正文改用新文案，问答之间用双倍行距分隔，竖屏限高放宽
· 帮助弹窗改用系统 message 版式，正文与标题对齐、竖屏完整显示
· 关于/帮助图标按文字墨迹中心对齐，换语言不再偏；帮助弹窗正文左边缘对齐标题
· 主页标题右侧新增「关于」图标，发布页与 Shizuku 页新增「帮助」图标
· 网页区滚动条改用 app 内建样式
· 下载相关弹窗只能点按钮关闭，点外部和返回键都不生效
· 下载确认弹窗的文件名改为从网页标题取，不再显示哈希 .bin
· 网页页加加载提示/顶部进度条/下拉刷新；提取码按钮只在简中发布页显示
· 下载改为 App 内建下载：带进度条，下完直接弹安装
· 发布页下载完成的 .zip 自动换成 .apk，弹窗问要不要安装
· 简体中文发布页换成蓝奏云分享页，底栏加回「复制提取码」（f2wj）
· 更新日志按当前版本显示对应记录。
"""

        const val FALLBACK_LOG = """2026-11-30  15:34   版本 1.0（versionCode 1）
════════════════════════════════
· 正式发行通道从 1.0 重新起算 —— 4.x 都是内部调试号，对外首个正式版统一叫 1.0（versionCode 1）；包名 com.keyskin.app 不带 .debug，可与调试版同机并存。
· 签名：改用项目自己的发布密钥（CN=YouWos / OU=KeySkin），不再是 debug 签名，可直接安装，后续正式版能覆盖升级。
· 内容与 4.5.0 一致：关于页 Bilibili 旁边新增 GitHub 入口，检查更新指向 GitHub Releases，四语说明书与 changelog 同步。

2026-11-30  15:17   版本 4.5.0（versionCode 763）
════════════════════════════════
· 加：关于页作者卡片里，Bilibili 旁边新增 GitHub 入口 —— 点开在 App 内网页页打开源码仓库，底栏只留「复制URL」，不跳外部浏览器。
· 改：「检查更新」的发布页从蓝奏云 / Google Drive 全部换成 GitHub Releases —— 简中/繁中/英/日四种语言共用同一个地址，不再需要提取码，底栏那颗「复制提取码」自动收起。
· 改：发布页的帮助正文重写，去掉「蓝奏云把 .apk 改成 .zip」那一条，换成「发布页在 GitHub，中国境内可能不稳定，可下拉刷新 / 重启 App / 换网络」。
· 规范：版本号按 README 的「主.次.补，逢十进一」归位 —— 上一个包误写成 4.4.241（补丁位出现三位），这次统一改成 4.5.0，versionCode 只 +1（763），不从 762 跳号。

2026-11-30  14:19   版本 4.4.240（versionCode 761）
════════════════════════════════
· 开源准备：高级版口令改为公开 —— README 和四语说明书都写明了「9264944243649633744543」，不再需要申请；关于页按钮文案统一叫「调试工具」，同一句口令再输一次就关闭高级版。
· 改：说明书「高级篇 · 一」删掉「解锁后按钮变成『返回标准版』」这类旧说法，按现在的真实行为重写（同一个按钮、同一句话开与关，顺带可输「更新弹窗」）。
· 加：仓库补齐开源要用的文件 —— .gitignore（挡住签名密钥和本机路径）、LICENSE（GPL-3.0）、DISCLAIMER.md（权限逐条解释与风险提示）。

2026-11-24  10:50   版本 4.4.239（versionCode 760）
════════════════════════════════
· 修：「已暂停 · 点击恢复」按钮的文字先显示黑色、约一秒后又变灰 —— 黄底上的墨色字与暂停图标是写死的配色，之前没打免刷标记，全局换色会把那颗低饱和深字按亮度就近归到当前墨色档。现在运行 / 受限 / 暂停三种实心态都打上免刷标记，字色与图标固定，不再被刷灰。

2026-11-23  00:55   版本 4.4.238（versionCode 759）
════════════════════════════════
· 改：关于页底部按钮文案固定成「调试工具」，不再随高级版状态变；点开还是那只口令框——输「更新弹窗」弹更新日志，输高级版口令则按当前状态开或关，已开启时再输一次就关闭高级版。
· 改：输入框回到最初的偏方角（2.5dp），按键预览图框也回到 2dp，胶囊那版撤掉。
· 修：上一版关闭高级版弹窗里多出来的说明文字去掉了，弹窗只剩一个输入框。

2026-11-23  00:48   版本 4.4.237（versionCode 758）
════════════════════════════════
· 修：调试版（包名带 .debug 后缀）用 Shizuku / root 一键开启无障碍没反应 —— 写进系统的组件名是短形式「包名/.overlay.TypingWatcherService」，会按 applicationId 展开成不存在的类；现在改用真实类名拼完整组件名，正式版和调试版都能开。
· 改：输入框圆角改成跟按钮完全一致的全胶囊（半径取框高的一半，也就是按钮 100dp 那一档的实际观感），标题缺口改成裁剪挖弧，标签照旧压在框线上。
· 改：关于页进入高级版后按钮叫「关闭高级版」，点它要先再输一次口令才真正关闭，避免误触；提示文案从「关闭调试」统一改成「关闭高级版」。

2026-11-21  22:56   版本 4.4.236（versionCode 757）
════════════════════════════════
· 改：全 app 的输入框原来都是小方角（2.5dp），跟按钮和卡片不是一套；现在统一改成 14dp 圆角——按键名、键码、延时、次数、震动参数，以及弹窗里的新建分组、口令输入全部一样。
· 改：按键编辑页那两个按键预览图框原来也是 2dp 方角，一起跟到 14dp，跟输入框同一个圆角。

2026-11-21  22:50   版本 4.4.235（versionCode 756）
════════════════════════════════
· 改：「配色方案」那一行按下时的水波纹原来只盖住中间内容区，左右各留一条卡片内边距；现在横向铺到卡片两侧边缘，点哪儿都是整行一起亮。

2026-11-21  22:46   版本 4.4.234（versionCode 755）
════════════════════════════════
· 改：设置页「配色方案」这一行点下去原来没有任何反馈（点了会弹窗，但没有按下感）—— 现在跟下面的「语言」行一样，按下整行浮起水波纹。

2026-11-21  22:07   版本 4.4.233（versionCode 754）
════════════════════════════════
· 改：设置页「配色方案」那一行的图标原来是深色模式的月亮（复制来的错），现在换成调色盘，和主页「主题和语言」卡上的图标一致。
· 改：配色方案弹窗里点那个色卡没有任何按下反馈，点下去像没反应 —— 现在整格铺一层水波纹，颜色取当前主色，换配色 / 切深浅色后按下去也是当前色。

2026-11-19  23:58   版本 4.4.232（versionCode 753）
════════════════════════════════
· 修：把某个键「停用」之后，它原来占的那一小块还会吃掉点击（看不见，但点那儿没反应）—— 现在停用即撤掉那一块的触摸层，图案以外照常穿透。
· 修：注入通道重启或拥堵时，抬手那一下偶尔会丢，按键就卡在按下态、要重进游戏才恢复 —— 抬手指令不再被当成过期丢掉，通道恢复后还会补一次全抬。
· 修：按键设置页那两颗「选择」按钮的描边不跟主题走 —— 描边原来画在了水波纹的遮罩层上，现在画到真正那一层。
· 改：更新后弹的 What's New 与关于页的调试入口合并成同一份实现，以后只改一处。
· 修：二级页左上角的返回箭头原来写死成蓝灰，换配色后不跟主题 —— 现在跟标题文字同一个颜色。
· 修：输入框空着时框里的提示文字（占位符）也不跟配色，一直停在写死的蓝灰 —— 现在跟着主题走。
· 修：网页明明能正常打开，却时不时弹一句「页面加载失败」—— 图片/脚本这类子资源失败、以及刷新或跳转把上一次加载打断，都不再当成整页失败。

2026-11-19  22:56   版本 4.4.231（versionCode 752）
· 链接胶囊图标缩到 15dp
· 链接胶囊图标与文字对齐微调
· 赞赏码按语言区分，作者卡加外部链接胶囊
· 授权安装权限返回后自动继续安装
· 下载进度文字改成正文同色
· 安装弹窗显示文件名，下载进度对齐标题
· 重复模式收起无用输入框，未授予胶囊统一样式
· 切语言加截图遮罩，不再闪黑
· 语言与系统「应用语言」双向同步
· 接入系统「应用语言」入口
· 修复横屏主页缺「关于」图标导致的崩溃
· 语言卡整卡覆盖水波纹
· 主页按键列表行只留水波纹
· 添加功能操作卡片按圆角裁剪
· 下拉行与添加功能操作入口只留水波纹
· 语言行恢复水波纹、去掉按下缩小
· 语言行去掉按下反馈
· 入口行水波纹恢复动画并铺满卡片宽度，图标水波纹改回圆形
· 入口行按下反馈改为整块铺满
· 图标按钮水波纹改为铺满整块热区
· 图标水波纹改为有界圆形，主页关于图标与帮助图标统一 20dip
· 帮助正文 Q 行之后间距改为 0.07
· 修帮助正文折行处的异常空白，段后间距改用 margin 精确控制
· 帮助正文改为段后间距排版（Q 后 0.10、A 后 0.25）
· 修帮助正文折行被行距 span 拉散的问题
· 帮助正文行距按行分档：段首双倍、标签行 1.5 倍、续行单倍
· 帮助正文段内行距改为 1.5 倍，段间仍双倍
· 下载进度条改为自绘圆角条，加描边，进度右端不再是方角
· 帮助正文改为段内单倍、段间双倍行距
· 下拉刷新不再显示「正在加载」，下载进度条改圆角，网页滚动条改回系统
· 帮助正文改用新文案，问答之间用双倍行距分隔，竖屏限高放宽
· 帮助弹窗改用系统 message 版式，正文与标题对齐、竖屏完整显示
· 关于/帮助图标按文字墨迹中心对齐，换语言不再偏；帮助弹窗正文左边缘对齐标题
· 主页标题右侧新增「关于」图标，发布页与 Shizuku 页新增「帮助」图标
· 网页区滚动条改用 app 内建样式
· 下载相关弹窗只能点按钮关闭，点外部和返回键都不生效
· 下载确认弹窗的文件名改为从网页标题取，不再显示哈希 .bin
· 网页页加加载提示/顶部进度条/下拉刷新；提取码按钮只在简中发布页显示
· 下载改为 App 内建下载：带进度条，下完直接弹安装
· 发布页下载完成的 .zip 自动换成 .apk，弹窗问要不要安装
· 简体中文发布页换成蓝奏云分享页，底栏加回「复制提取码」（f2wj）
· 功能操作归入标准版说明书
· 说明书拆分为标准版/高级版
· 修复选择弹窗显示“未命名”
· 修复导入后绑定/功能操作目标失效
· 内置1配置更新，默认值微调
· 按键素材库换成新一套（50 张）
· 新用户侧边栏默认项调整
· 修复更新后功能操作需重存才生效
· 新增隐身/取消隐身功能操作
· 新增功能操作“启用按键”
· 修复主页启用状态不同步
· 功能操作按下即生效，零延迟
· 功能操作改为抬手执行，拖动不误触
· 防误触延迟改为 40ms
· 防误触延迟改为 80ms
· 修复拖动误触停用、位置回弹
· 修复停用按键再按不恢复/拖不动
· 停用按键支持再按恢复
· 已选按键列表化
· 修复更新弹窗不出现
· 更新后弹 What's New?
· 映射操作页新增“添加功能操作”
· 修复闪烁不同步到绑定键
· 新增高级版“状态绑定”
· 闪烁延迟支持点击输入
· 新增高级版“长按自动闪烁”
· 映射操作按钮去掉“需要 root”
· 无障碍与 Shizuku 状态左对齐
· root/Shizuku 状态简化并合并为一行
· 表头固定；隐藏改名隐身
· 选完素材自动关闭素材库
· 素材库更新为 54 张新素材
· 去掉说明书/关于/侧边栏三条多余提示
· 启动服务按钮只启动/恢复，不含暂停
· 按钮补齐提示；暂停时点启动服务=恢复
· Shizuku/root 在位时无障碍自动开启
· root 按钮显示真实可用状态（root 不可用 / 开 / 关）
· 关于页按钮随解锁状态切换；说明书重写
· 修标准版单发失灵
· 振动重复回到标准版；连发在标准版只吐一次，解锁后自动恢复
· 关于页新增高级版口令解锁（隐藏连发/重复项）
· 导入支持内置配置（内置1）
· 新增说明书页
· 通知栏去掉锁定布局，新增关闭并退出；主页暂停/恢复合并
· 滑条数值可点开用键盘输入
· 关于页加赞赏码（浅色白底黑码 / 深色黑底白码）
· 新增深色模式，可选跟随系统
· 主页点预览图可看按下效果
· 修 Shizuku 进程 isAlive 抛 IllegalArgumentException 导致崩溃
· 修复 Shizuku 已装却显示未安装（新包名 privileged.api）
· 删除无障碍状态后面的括号说明，统一状态刷新逻辑
· 适配 Shizuku：root 模式 / Shizuku 模式两个独立开关
· 顶部状态调整：悬浮窗与无障碍同一行，新增 Shizuku 状态
· 新增导出/导入配置包（zip，含参数与按键图片），导入支持追加/覆盖
· 素材库改为每行 3 个正方形格子，修复最右一列被切掉
· 选图来源新增“从素材库选择”，40 个内置素材 4 列正方形平铺
· 修复打字暂停没生效：放宽键盘窗口判断 + 0.8 秒兜底轮询
· 主页顶部新增“键盘：已弹出/未弹出”检测状态
· 主页顶部显示无障碍权限状态
· 侧边栏悬浮窗/无障碍权限两个按钮并排
· 列表锁定改为复选框
· 删除“云键输入法”设置入口
· 新增“打字时自动暂停服务”：软键盘弹出暂停，收回恢复
· 暂停来源独立标记，竖屏暂停不会被键盘收回误恢复
· 隐藏 / 锁定列与表头对齐
· 隐藏 / 锁定列与表头对齐
· 关于页：版本信息、更新日志、作者信息
· 主页按键列表支持长按拖动排序
· 锁定改为 🔒 / 🔓 图标，点一下切换
· 启用列 / 隐藏列
· 振动分为两层：主页“按下时振动”管按下瞬间，按钮内的振动设置管按住期间
· 打开 App 自动检测 root；崩溃记录支持一键复制
"""

    }
}
