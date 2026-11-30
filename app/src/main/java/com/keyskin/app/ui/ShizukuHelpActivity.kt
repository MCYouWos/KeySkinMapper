package com.keyskin.app.ui

import com.keyskin.app.data.I18n
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.util.TypedValue
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.keyskin.app.R
import com.keyskin.app.Toasts

/**
 * 「Shizuku 未安装」弹窗里点「帮助」进来的说明页：
 * 按「小标题 + 段落」分组排版，正文比普通说明文字大一号，换行由代码控。
 */
class ShizukuHelpActivity : ComponentActivity() {

    companion object {
        private const val DOWNLOAD_URL = "https://github.com/RikkaApps/Shizuku/releases"
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.keyskin.app.data.ThemeMode.wrap(com.keyskin.app.data.LocaleManager.wrap(newBase)))
    }

    /** 每一节：小标题 + 若干段（段落之间自动空一行） */
    private val sections = listOf(
        "一、安装" to listOf(
            "1. 用浏览器打开 Shizuku 的官方发布页：\ngithub.com/RikkaApps/Shizuku/releases",
            "2. 下载最新版本的 apk（文件名形如 Shizuku-v13.x.x.apk），装到手机上。",
            "3. 也可以在应用商店搜「Shizuku」，有的商店能直接装到同款正版。",
        ),
        "二、启动 Shizuku 服务" to listOf(
            "Shizuku 装好后必须先「启动服务」，否则它什么都不能做。手机重启后也需要重新启动一次。",
            "1. 手机已 root（Magisk / KernelSU / APatch）：\n打开 Shizuku，点「通过 root 启动」，等它显示已启动。",
            "2. 手机没 root（Android 11 及以上）：\n打开开发者选项 → 打开「无线调试」→ 在 Shizuku 里点「通过无线调试启动」→ 按提示配对（配对码在无线调试页里）→ 配对完成后返回点启动。",
            "3. 手机没 root 且系统低于 Android 11：\n只能用电脑 adb 启动，按 Shizuku 页面里的提示操作一次即可。",
        ),
        "三、给云键授权" to listOf(
            "1. 回到云键，打开设置页，点「Shizuku 模式：关」那颗按钮。",
            "2. 系统会弹出 Shizuku 的授权请求，选「始终允许」。",
            "3. 按钮变成绿色「Shizuku 模式：开」，说明通道通了。",
        ),
        "四、常见问题" to listOf(
            "· 提示「Shizuku 没有运行」：服务没起来，回去按第二步重新启动；root 手机可以在 Shizuku 里打开开机自启。",
            "· 点按钮一直在申请权限：去系统设置 → 应用 → Shizuku → 权限里确认云键没有被拒绝；必要时在 Shizuku 里「撤销授权」后重新申请。",
            "· 点了「关闭并退出」之后：工作模式会被写回关闭，下次启动需要重新点一次 Shizuku 模式按钮并授权。",
            "· Shizuku 与 root 模式可以同时开着：注入优先走 root，root 不可用时自动退回 Shizuku。",
        ),
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_shizuku_help)
        installBackBar()

        val density = resources.displayMetrics.density
        val ink = resources.getColor(R.color.text_primary, theme)
        val secondary = resources.getColor(R.color.ink_secondary, theme)
        val body = findViewById<LinearLayout>(R.id.llShizukuHelpBody)

        sections.forEachIndexed { index, (title, paragraphs) ->
            val tvTitle = TextView(this).apply {
                text = I18n.t(title)
                setTextColor(ink)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, if (index == 0) (4 * density).toInt() else (18 * density).toInt(), 0, 0)
            }
            body.addView(tvTitle)

            paragraphs.forEach { para ->
                val tv = TextView(this).apply {
                    text = I18n.t(para)
                    // 用节序号判断，别拿中文字面判（换成英文/日文界面这一判断就失效了）
                    setTextColor(if (index == sections.lastIndex) secondary else ink)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setLineSpacing(6f * density, 1f)
                    setPadding(0, (8 * density).toInt(), 0, 0)
                }
                body.addView(tv)
            }
        }

        // 底栏左：复制官方下载地址（拿去浏览器里自己装）
        findViewById<Button>(R.id.btnCopyShizukuUrl).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Shizuku", DOWNLOAD_URL))
            Toasts.show(this, I18n.t("已复制链接"))
        }

        // 底栏右：直接用 App 内的网页页打开 Shizuku 的 GitHub 发行版页，
        // 页面里的 apk 走系统下载（该页没有提取码，把那颗按钮收掉）
        findViewById<Button>(R.id.btnDownloadShizuku).setOnClickListener {
            startActivity(
                android.content.Intent(this, WebViewActivity::class.java)
                    .putExtra(WebViewActivity.EXTRA_URL, DOWNLOAD_URL)
                    .putExtra(WebViewActivity.EXTRA_TITLE, I18n.t("Shizuku 发行版"))
                    .putExtra(WebViewActivity.EXTRA_SHOW_CODE, false),
            )
        }

        // 底栏两颗按钮的文案在外语下偏长，按各自实际宽度缩字号，保持单行完整显示
        FitText.button(findViewById(R.id.btnCopyShizukuUrl))
        FitText.button(findViewById(R.id.btnDownloadShizuku))
    }
}
