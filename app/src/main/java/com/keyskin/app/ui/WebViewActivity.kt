package com.keyskin.app.ui

import com.keyskin.app.data.Palette
import com.keyskin.app.data.I18n
import com.keyskin.app.Toasts
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.TextView
import com.keyskin.app.R

/**
 * App 内网页页：默认打开云键发布页，也可由 Intent 指定地址/标题，
 * 目前 Shizuku 帮助页的「下载 Shizuku」就复用这个页面打开 GitHub 发行版页。
 *
 * 顶栏沿用二级页样式（返回箭头 + 标题），底栏「复制URL」+「复制提取码」两颗按钮
 * （不需要提取码的页面传 EXTRA_SHOW_CODE=false，右钮收掉）。
 */
class WebViewActivity : Activity() {

    /** 弹窗里正等着确认的那次下载；横竖屏重建时靠它把弹窗原样弹回来 */
    private var pendingDownload: DownloadInfo? = null

    /** 固定的返回逻辑引用：PredictiveBack 靠引用相等判断要不要重装回调 */
    private val backHook: () -> Unit = { goBackOrExit() }

    /** 当前页面地址：底栏「复制URL」复制的就是它，随 Intent / 语言变化 */
    private var pageUrl: String = ""

    /** 一次网页下载请求的原始信息（DownloadListener 的参数 + 推断出来的文件名） */
    private class DownloadInfo(
        val url: String,
        val userAgent: String?,
        val contentDisposition: String?,
        val mimetype: String?,
        val name: String,
        val size: Long,
    )

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(
            com.keyskin.app.data.ThemeMode.wrap(com.keyskin.app.data.LocaleManager.wrap(newBase)),
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_web)

        // 同一页兼做「云键发布页」和「Shizuku 发行版」：地址、标题都从 Intent 取
        pageUrl = intent.getStringExtra(EXTRA_URL)?.takeIf { it.isNotBlank() } ?: releasePageUrl()
        val pageTitle = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
            ?: getString(R.string.str_0159)
        findViewById<TextView>(R.id.tvPageTitle).text = pageTitle
        // 顶栏返回箭头也走「先退网页、再退页面」，和系统返回键一致；
        // 标题右侧挂「帮助」图标，点开是当前页面那一套常见问题（不需要的页面传 false 就不挂）
        val showHelpEntry = intent.getBooleanExtra(EXTRA_SHOW_HELP, true)
        installBackBar(
            onBack = backHook,
            onHelp = if (showHelpEntry) ({ showHelp() }) else null,
        )

        // 底栏两按钮：只有简体中文的发布页才有「复制提取码」（蓝奏云要提取码才打得开）；
        // 其他语言走 Google Drive，不需要提取码，Shizuku 发行版页也不显示——
        // 这两种情况都只留一颗「复制URL」铺满
        val showCode = intent.getBooleanExtra(EXTRA_SHOW_CODE, pageUrl == RELEASE_PAGE_URL_ZH)
        val btnCopyUrl = findViewById<Button>(R.id.btnCopyUrl)
        val btnCopyCode = findViewById<Button>(R.id.btnCopyCode)
        if (!showCode) {
            btnCopyCode.visibility = android.view.View.GONE
            (btnCopyUrl.layoutParams as android.widget.LinearLayout.LayoutParams).marginEnd = 0
            btnCopyUrl.layoutParams = btnCopyUrl.layoutParams
        }

        val web = findViewById<WebView>(R.id.webRelease)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // 不按「桌面 980px 宽」排版再整体缩放：Google Drive 那个下载提示页没有 viewport 声明，
            // 一开宽视口 + 概览缩放，整页就被缩成屏幕中间一小条、字看不清。
            // 关掉后页面按屏幕宽度排版，有 viewport 的站（123 云盘 / GitHub）照旧自适应。
            useWideViewPort = false
            loadWithOverviewMode = false
            // 万一遇到确实排得很宽的页面，还能双指捏合放大（不显示 +/- 浮动按钮）
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            cacheMode = WebSettings.LOAD_DEFAULT
        }

        // 深色模式下光糊一层黑是不够的：白底和白纸上的黑字会被一起压暗，对比度掉了，
        // 字反而更糊。所以先让 WebView 自己做算法暗化——页面白底转深底、文字提亮，
        // 图片和彩色元素保持原样，可读性跟浅色模式一样。遮罩只留 12%，纯粹压一下
        // Drive 那种大片白blank的亮度，暗化生效时几乎看不出来。
        val dark = com.keyskin.app.data.ThemeMode.isDark(this)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            web.settings.setAlgorithmicDarkeningAllowed(dark) // Android 13+：算法暗化
        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            web.settings.forceDark = if (dark) WebSettings.FORCE_DARK_ON else WebSettings.FORCE_DARK_OFF
        }
        findViewById<android.view.View>(R.id.webScrim).visibility =
            if (dark) android.view.View.VISIBLE else android.view.View.GONE

        web.setBackgroundColor(getColor(R.color.window_bg))

        // 加载进度与提示：网页区顶部一条 3dp 蓝条跟着走，页面还没铺满时给一句「正在加载」；
        // 但下拉刷新时不叠这句——用户已经看到下拉的转圈了，只需要顶部这条细进度条
        val progress = findViewById<android.widget.ProgressBar>(R.id.webProgress)
        // 顶部这条加载进度条的颜色来自资源里写死的 @color/primary（永远是天空蓝），
        // 换配色后不会跟手，这里按当前主色重设
        progress.progressTintList =
            android.content.res.ColorStateList.valueOf(Palette.primary(this))
        val hint = findViewById<TextView>(R.id.webHint)
        hint.text = I18n.t("正在加载")
        // 本次加载是否由下拉刷新手势发起（只有首次/跳转才显示「正在加载」）
        var byPullRefresh = false
        // 失败提示的去重状态：同一个地址短时间内只提示一次
        var lastErrorUrl = ""
        var lastErrorAt = 0L

        // 下拉刷新：只在网页自己滚到最顶时才允许下拉，页面中段横着拉不会误触发
        val refresh = findViewById<androidx.swiperefreshlayout.widget.SwipeRefreshLayout>(R.id.webRefresh)
        refresh.setColorSchemeColors(Palette.primary(this))
        refresh.setProgressBackgroundColorSchemeColor(getColor(R.color.surface_container_lowest))
        refresh.setOnChildScrollUpCallback { _, _ -> web.canScrollVertically(-1) }
        refresh.setOnRefreshListener {
            byPullRefresh = true
            web.reload()
        }

        // WebView 自己不会报进度，得靠 WebChromeClient 的 onProgressChanged
        web.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progress.progress = newProgress
                if (newProgress >= 100) {
                    progress.visibility = android.view.View.GONE
                    hint.visibility = android.view.View.GONE
                    refresh.isRefreshing = false
                }
            }
        }

        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                progress.progress = 0
                progress.visibility = android.view.View.VISIBLE
                // 下拉刷新发起的这次加载不弹文字提示，只留顶部的细进度条
                hint.visibility = if (byPullRefresh) {
                    android.view.View.GONE
                } else {
                    android.view.View.VISIBLE
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                // 有些页面进度停在 90 就加载完了，收尾时统一收掉
                progress.visibility = android.view.View.GONE
                hint.visibility = android.view.View.GONE
                refresh.isRefreshing = false
                byPullRefresh = false
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                // 只有主文档失败才算「页面加载失败」。图片、脚本、统计请求、favicon 这些
                // 子资源挂了，页面本身照样能正常看 —— 以前不区分，任一个 404 都会弹一次提示，
                // 还会把进度条提前收掉，看起来就是「页面明明正常却报失败」。
                if (request != null && !request.isForMainFrame) return

                val desc = error?.description?.toString().orEmpty()
                // 上一次加载被中止不是失败：下拉刷新、连点链接、重定向覆盖都会走到这里
                if (error?.errorCode == WebViewClient.ERROR_UNKNOWN &&
                    desc.contains("ERR_ABORTED", ignoreCase = true)
                ) {
                    return
                }

                progress.visibility = android.view.View.GONE
                hint.visibility = android.view.View.GONE
                refresh.isRefreshing = false
                byPullRefresh = false

                // 同一地址 3 秒内只提示一次：页面自己重试、一次导航触发多次回调时不会连弹
                val url = request?.url?.toString().orEmpty()
                val now = android.os.SystemClock.uptimeMillis()
                if (url == lastErrorUrl && now - lastErrorAt < 3000) return
                lastErrorUrl = url
                lastErrorAt = now
                Toasts.show(this@WebViewActivity, I18n.t("页面加载失败"))
            }

            // 每跳一层都重新决定返回键是「退网页」还是「退页面」
            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                syncBackBehaviour(view)
            }
        }
        web.loadUrl(pageUrl)

        // 网页里点下载先弹一次确认，确认后由 App 自己下载（不走系统下载器）：
        // 系统下载器下完的完成广播在部分机型上不来，而且 .zip 只会躺在通知栏里
        web.setDownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                Toasts.show(this, I18n.t("这个链接暂时不能下载"))
                return@setDownloadListener
            }
            askDownload(
                DownloadInfo(
                    url = url,
                    userAgent = userAgent,
                    contentDisposition = contentDisposition,
                    mimetype = mimetype,
                    name = guessDownloadName(url, contentDisposition, mimetype, web.title),
                    size = contentLength,
                ),
            )
        }

        btnCopyUrl.setOnClickListener { copyToClipboard(pageUrl, I18n.t("已复制链接")) }
        btnCopyCode.setOnClickListener { copyExtractCode() }

        // 底栏两颗并排按钮：外语文案比中文长，按按钮实际宽度把字号往下缩一点，
        // 保证单行完整显示，不折行也不出省略号
        FitText.button(btnCopyUrl)
        if (btnCopyCode.visibility == android.view.View.VISIBLE) FitText.button(btnCopyCode)

        // 横竖屏重建：把确认弹窗连同那次下载一起弹回来（其他页面同样走 DialogKeeper）
        pendingDownload = savedInstanceState?.let { b ->
            b.getString("dl.url")?.let { url ->
                DownloadInfo(
                    url = url,
                    userAgent = b.getString("dl.ua"),
                    contentDisposition = b.getString("dl.cd"),
                    mimetype = b.getString("dl.mime"),
                    name = b.getString("dl.name").orEmpty(),
                    size = b.getLong("dl.size", -1L),
                )
            }
        }
        DialogKeeper.restore(this)
    }

    /**
     * 返回键口径：网页里还有上一层就在网页里退，退到底了才离开页面。
     * 预测性返回（Android 13+）也要跟着改——能退网页就注册自己接管返回，
     * 退到底再交回给系统，保留整页的预测动画。
     */
    private fun syncBackBehaviour(web: WebView?) {
        if (web == null) return
        val canGoBack = web.canGoBack()
        val pref = com.keyskin.app.data.UiPrefs.predictiveBack(this)
        PredictiveBack.setCallback(this, !pref || canGoBack, if (canGoBack) backHook else null)
    }

    /** 在网页内返回一层；返回 false 表示已经没有上一层 */
    private fun goBackInWeb(): Boolean {
        val web = findViewById<WebView>(R.id.webRelease) ?: return false
        if (!web.canGoBack()) return false
        web.goBack()
        return true
    }

    /** 顶栏箭头与系统返回共用：先退网页，退不动再离开页面 */
    private fun goBackOrExit() {
        if (!goBackInWeb()) finish()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!goBackInWeb()) super.onBackPressed()
    }

    override fun onDestroy() {
        // 页面退了就把正在下的拉倒，别让线程在后台继续写文件
        ApkDownloader.cancel()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingDownload?.let {
            outState.putString("dl.url", it.url)
            outState.putString("dl.ua", it.userAgent)
            outState.putString("dl.cd", it.contentDisposition)
            outState.putString("dl.mime", it.mimetype)
            outState.putString("dl.name", it.name)
            outState.putLong("dl.size", it.size)
        }
        DialogKeeper.onSaveInstanceState(this)
    }

    /** 下载前的确认弹窗：说清文件名和大小，选「下载」才真的开始 */
    private fun askDownload(info: DownloadInfo) {
        pendingDownload = info
        val size = sizeText(info.size)
        val head = if (size.isBlank()) info.name else info.name + " · " + size
        val dialog = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("要下载这个文件吗？"))
            .setMessage(head + "\n" + I18n.t("下载完会直接问你要不要安装"))
            .setNegativeButton(I18n.t("取消"), null)
            .setPositiveButton(I18n.t("下载")) { _, _ ->
                pendingDownload?.let { startDownload(it) }
            }
            .create()
        // 下载相关弹窗一律不让点外面或按返回键关掉：必须自己点「取消」或「下载」
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        DialogKeeper.track(this, dialog, "web.download") { act ->
            (act as? WebViewActivity)?.pendingDownload?.let { (act as WebViewActivity).askDownload(it) }
        }
        dialog.setOnDismissListener { pendingDownload = null }
        dialog.fitCard(this)
        dialog.show()
        dialog.applyPillButtonStyle()
    }

    /**
     * App 自己下载：带上网页的 UA / Cookie / Referer 去拉，
     * 下完在私有目录里落地成 .apk，然后弹「现在安装吗」。
     * 不走系统下载器——它下完的完成广播在部分机型上根本不发。
     */
    private fun startDownload(info: DownloadInfo) {
        ApkDownloader.download(this, info.url, info.userAgent, pageUrl, info.name)
    }

    /**
     * 下载文件名：蓝奏云这类网盘的下载地址是一串哈希路径，Content-Disposition 又不给名字，
     * 直接按 URL 推会得到「e0b8787f38cdeae88982b2848d6448d1.bin」这种谁都不想看到的文件名。
     * 这种情况改从网页标题里抓（文件页标题就是「KeySkin-V1.0-release.zip」这类），
     * 抓不到再退回一个中性的 KeySkin.apk——反正落地后一律当安装包处理。
     */
    private fun guessDownloadName(url: String, cd: String?, mime: String?, pageTitle: String?): String {
        val raw = android.webkit.URLUtil.guessFileName(url, cd, mime)
        val ext = raw.substringAfterLast('.', "").lowercase()
        val stem = raw.substringBeforeLast('.')
        // 纯哈希名（一长串十六进制）也当没有名字
        val hashLike = stem.length >= 24 && stem.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
        val useless = ext.isEmpty() || ext == "bin" || hashLike
        if (!useless) return raw

        val t = pageTitle.orEmpty().trim()
        if (t.isNotBlank()) {
            // 标题里带扩展名的那一截才是文件名，前后的站名、栏目名都丢掉
            Regex("[A-Za-z0-9._()\\[\\]\\-\\u4e00-\\u9fa5]+?\\.(apk|zip)", RegexOption.IGNORE_CASE)
                .find(t)
                ?.value
                ?.let { return it.trim() }
        }
        return "KeySkin.apk"
    }

    /** 文件大小文案：位数少就按 KB，超过 1MB 按 MB；网页没给长度就空着 */
    private fun sizeText(bytes: Long): String {
        if (bytes <= 0) return ""
        val kb = bytes / 1024.0
        return if (kb >= 1024) {
            String.format(java.util.Locale.US, "%.1f MB", kb / 1024)
        } else {
            String.format(java.util.Locale.US, "%.0f KB", kb)
        }
    }

    /**
     * 发布页地址按语言分：简体中文指向蓝奏云分享页（正式发布页，要提取码），
     * 其他语言指向 Google Drive 那个公开文件夹。
     */
    private fun releasePageUrl(): String {
        val zh = com.keyskin.app.data.LocaleManager.current(this) ==
            com.keyskin.app.data.LocaleManager.ZH_CN
        return if (zh) RELEASE_PAGE_URL_ZH else RELEASE_PAGE_URL_OTHER
    }

    /** 复制一段文字并提示一句 */
    private fun copyToClipboard(text: String, toast: String) {        runCatching {
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("KeySkin", text))
            Toasts.show(this, toast)
        }
    }

    /** 复制提取码：没填就明确说一句，不静默 */
    private fun copyExtractCode() {
        if (EXTRACT_CODE.isBlank()) {
            Toasts.show(this, I18n.t("提取码还没填"))
            return
        }
        copyToClipboard(EXTRACT_CODE, I18n.t("已复制提取码"))
    }

    /**
     * 帮助弹窗：正文按页面分三套——简体中文发布页（多一条讲 .zip）、其他语言的发布页、Shizuku 下载页。
     *
     * 正文是一段放在 app 自绘滚动区里的文字，左边缘按「帮助」标题实测对齐（和别的弹窗同一个左边界）；
     * 每一条问答之间不插空行，改用双倍行距拉开。竖屏上限放到「屏幕减标题按钮」，整段放得下就不滚。
     * 弹窗允许点外面或按返回键关掉，转屏靠 [DialogKeeper] 登记的重建方式弹回来。
     */
    private fun showHelp() {
        val zhBody = when (pageUrl) {
            RELEASE_PAGE_URL_ZH -> HELP_RELEASE_ZH
            RELEASE_PAGE_URL_OTHER -> HELP_RELEASE
            else -> HELP_SHIZUKU
        }
        val body = helpContentView(I18n.t(zhBody))
        val dialog = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("帮助"))
            .setView(body)
            .setPositiveButton(I18n.t("确定"), null)
            .create()
        DialogKeeper.track(this, dialog, "web.help") { act ->
            (act as? WebViewActivity)?.showHelp()
        }
        dialog.fitCard(this)
        dialog.show()
        dialog.applyPillButtonStyle()
        // 正文左边缘对到「帮助」标题那条竖线：各机型标题自带的内边距不一样，量出来再设
        dialog.alignListToTitle(I18n.t("帮助"), body)
    }

    /**
     * 帮助正文容器：每个逻辑行是一个 TextView，段与段的距离用 margin 精确给——Q 后 0.07cm、A 后 0.25cm，
     * 一段内折行交给 TextView 自己排，就是正常单倍行距，不会被拉出空白。
     * 整段放得下就一直完整显示，不出现框内滚动。
     */
    private fun helpContentView(text: String): android.view.View {
        val density = resources.displayMetrics.density
        val landscape = resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        // 段后间距：1cm ≈ 63dp，所以 Q 后 0.07cm ≈ 4.4dp、A 后 0.25cm ≈ 15.7dp
        val pxPerCm = density * 160f / 2.54f
        val afterQ = (0.07f * pxPerCm).toInt()
        val afterA = (0.25f * pxPerCm).toInt()

        val col = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            // 左边由 alignListToTitle 按标题左边缘赋值；右边留一截避让滚动条的拇指
            setPadding(0, (6 * density).toInt(), (12 * density).toInt(), (2 * density).toInt())
        }
        var prevRole = 0
        for (line in text.split("\n")) {
            if (line.isBlank()) continue
            val role = when {
                line.startsWith("Q:") -> 1
                line.startsWith("A:") -> 2
                else -> 0
            }
            // 上一条是 Q 就留 0.10，是 A 就留 0.25
            val topGap = when (prevRole) {
                1 -> afterQ
                2 -> afterA
                else -> 0
            }
            val tv = TextView(this).apply {
                this.text = line
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(getColor(R.color.ink))
                setLineSpacing(0f, 1f)
            }
            col.addView(
                tv,
                android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = topGap },
            )
            prevRole = role
        }

        // 竖屏把标题、按钮、卡片内边距这些占位扣掉，剩下的都给正文；横屏按统一的长列表限高
        val limit = if (landscape) {
            cardListHeight(this)
        } else {
            resources.displayMetrics.heightPixels - (200 * density).toInt()
        }
        return DragScrollView(this).apply {
            maxHeightPx = limit
            addView(
                col,
                android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
    }

    companion object {
        /** 指定要打开的地址；不传就是云键发布页 */
        const val EXTRA_URL = "extra_url"

        /** 指定二级页标题；不传就用「云键发布页」 */
        const val EXTRA_TITLE = "extra_title"

        /** 是否显示「复制提取码」按钮，默认显示（Shizuku 这类页面传 false） */
        const val EXTRA_SHOW_CODE = "extra_show_code"

        /** 是否显示顶栏右上角的「帮助」入口，默认显示（作者外部链接这类页面传 false） */
        const val EXTRA_SHOW_HELP = "extra_show_help"

        /** 简体中文的发布页地址（蓝奏云分享页，打开时要提取码） */
        private const val RELEASE_PAGE_URL_ZH = "https://wwbxj.lanzoul.com/b00ctkx8hg"

        /** 其他语言的发布页地址（Google Drive 公开文件夹，不需要提取码，拿到就能下） */
        private const val RELEASE_PAGE_URL_OTHER =
            "https://drive.google.com/drive/folders/1ADxrEHkZ_88MhFQd_6VoiWXcng9CSLbe"

        /** 蓝奏云分享页的提取码 */
        private const val EXTRACT_CODE = "f2wj"

        // ---------- 帮助正文（简体中文原文，实际显示走 I18n 按当前语言翻译） ----------
        /** 简体中文发布页：多一条「为什么下载的不是 .apk」 */
        private const val HELP_RELEASE_ZH =
            "Q:发布页打不开？打不开网页？\n" +
                "A:简体中文下使用蓝奏云，其他语言下使用Google Drive，请确保使用了正确的语言。\n" +
                "Q:无法下载？点击下载后网页加载失败？\n" +
                "A:尝试下拉刷新网页，或者重启APP。\n" +
                "Q:为什么下载的不是.apk安装包？\n" +
                "A:由于蓝奏云免费版限制分享.apk文件，开发者将.apk拓展名直接改为了.zip。APP下载.zip文件后自动改名为.apk并弹出安装。"

        /** 其他语言的发布页（Google Drive，不涉及 .zip 改名，少一条） */
        private const val HELP_RELEASE =
            "Q:发布页打不开？打不开网页？\n" +
                "A:简体中文下使用蓝奏云，其他语言下使用Google Drive，请确保使用了正确的语言。\n" +
                "Q:无法下载？点击下载后网页加载失败？\n" +
                "A:尝试下拉刷新网页，或者重启APP。"

        /** Shizuku 下载页（跳到 GitHub releases） */
        private const val HELP_SHIZUKU =
            "Q：打不开网页？\nA：中国境内访问 GitHub 可能不稳定，请尝试下拉刷新网页、重启 App，或者更换网络环境后重试。"
    }
}
