package com.keyskin.app.ui

import android.Manifest
import android.app.AlertDialog
import android.graphics.Typeface
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.keyskin.app.ui.DialogKeeper
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import com.keyskin.app.data.I18n
import com.keyskin.app.MainActivity
import com.keyskin.app.R
import com.keyskin.app.Toasts
import com.keyskin.app.data.KeyStore
import com.keyskin.app.data.LocaleManager
import com.keyskin.app.overlay.Shell
import rikka.shizuku.Shizuku

/**
 * 新用户第一次打开 App 时的导览：先讲清楚云键是干什么的，
 * 再一步一步带他把悬浮窗 / 无障碍 / 工作模式配好，最后进主页。
 * 走完一次就在配置里记一笔，以后不再弹。
 */
class OnboardingActivity : ComponentActivity() {

    companion object {
        private const val SHIZUKU_HELP_REQUEST = 9911
        private const val KEY_STEP = "onb_step"
        /** 首次安装时问过语言没有：问过一次就不再弹 */
        private const val KEY_LANG_ASKED = "onb_lang_asked"
        private val TOTAL_STEPS = 5

        /** 从设置页“重新看导览”进来时带这个 extra：不算首次安装，跳过时不再确认 */
        const val EXTRA_REPLAY = "extra_replay"
    }

    private lateinit var store: KeyStore
    private lateinit var tvTitle: TextView
    private lateinit var tvStep: TextView
    private lateinit var body: LinearLayout
    private lateinit var btnBack: Button
    private lateinit var btnNext: Button
    private lateinit var btnManual: android.view.View
    private lateinit var svOnb: android.widget.ScrollView
    private var step = 0

    /** true = 从设置页重看导览：跳过不弹确认框，走完直接回到设置页 */
    private var replay = false

    /** 上一次画的是第几步：用来判断是往前翻还是往回翻，动画方向跟着走 */
    private var lastRenderedStep = -1

    /** 换页动画进行中，避免连点把两次切换叠在一起 */
    private var animatingStep = false

    private val density by lazy { resources.displayMetrics.density }

    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        if (Shell.shizukuGranted() || grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            store.useShizukuMode = true
            Toasts.show(this, I18n.t("已开启 Shizuku 工作模式"))
        } else {
            Toasts.show(this, I18n.t("Shizuku 授权被拒绝"), true)
        }
        render()
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.keyskin.app.data.ThemeMode.wrap(com.keyskin.app.data.LocaleManager.wrap(newBase)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_onboarding)
        store = KeyStore(this)
        // 旋转屏幕会重建 Activity：把停在第几步带回来，别每次都跳回欢迎页
        step = savedInstanceState?.getInt(KEY_STEP, 0) ?: 0
        replay = intent?.getBooleanExtra(EXTRA_REPLAY, false) ?: false

        tvTitle = findViewById(R.id.tvOnbTitle)
        tvStep = findViewById(R.id.tvOnbStep)
        body = findViewById(R.id.llOnbBody)
        btnBack = findViewById(R.id.btnOnbBack)
        btnNext = findViewById(R.id.btnOnbNext)
        svOnb = findViewById(R.id.svOnb)
        btnManual = findViewById<android.view.View>(R.id.btnOnbManual)
        btnManual.setOnClickListener {
            startActivity(Intent(this, ManualActivity::class.java))
        }

        // 首次安装的导览：跳过要先确认（权限还没配）；从设置页重看时直接退出，不弹框
        findViewById<TextView>(R.id.tvOnbSkip).setOnClickListener {
            if (replay) finish() else confirmSkip()
        }
        btnBack.setOnClickListener {
            if (step > 0) goToStep(step - 1)
        }
        btnNext.setOnClickListener {
            if (step >= TOTAL_STEPS - 1) {
                finishOnboarding()
                return@setOnClickListener
            }
            // 权限 / 工作模式还没配好时，别一声不响就放进主页。
            // 从设置页「重新查看导览」进来也一样拦，只有「跳过」那颗不弹
            if (step == 1 && !permissionsReady()) {
                confirmPermissionsNext()
            } else if (step == 2 && !workModeReady()) {
                confirmWorkModeNext()
            } else {
                goToStep(step + 1)
            }
        }

        runCatching { Shizuku.addRequestPermissionResultListener(shizukuListener) }
        render(animated = false)

        runCatching { DialogKeeper.restore(this) }
        askLanguageFirst()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        DialogKeeper.onSaveInstanceState(this)
        outState.putInt(KEY_STEP, step)
    }

    override fun onResume() {
        super.onResume()
        // 从系统设置 / Shizuku / 说明书回来，权限状态可能变了，只重画内容，不重放进场动画
        render(animated = false)
    }

    override fun onDestroy() {
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuListener) }
        super.onDestroy()
    }

    /**
     * 换页：先把当前内容淡出（加一点位移），换完内容再淡入。
     * 单独做「先出后进」，往回翻也不会出现文字直接闪现的情况。
     */
    private fun goToStep(target: Int) {
        if (animatingStep) return
        // 往回翻不做「先淡出再换内容」：那一步会留出一帧空白，看起来就是卡一下
        if (target < step) {
            step = target
            render(animated = true)
            return
        }
        animatingStep = true
        val dir = 1
        body.animate()
            .alpha(0f)
            .translationY((-10 * dir) * density)
            .setDuration(100)
            .withEndAction {
                step = target
                animatingStep = false
                render(animated = true)
            }
            .start()
        tvTitle.animate().alpha(0.4f).setDuration(100).start()
        tvStep.animate().alpha(0.4f).setDuration(100).start()
    }

    // ---------------- 每一步的内容 ----------------

    /**
     * 第一次装完 App 进来，先弹一次语言选择（系统单选框 + 确定，跟设置页的语言弹窗同一套），
     * 选完立刻按新语言重建这一页；问过一次就写进配置，以后不再打扰。
     */
    private fun askLanguageFirst() {
        if (replay) return
        val sp = getSharedPreferences("keyskin", MODE_PRIVATE)
        if (sp.getBoolean(KEY_LANG_ASKED, false)) return
        sp.edit().putBoolean(KEY_LANG_ASKED, true).apply()

        val codes = listOf(
            LocaleManager.FOLLOW_SYSTEM,
            LocaleManager.EN,
            LocaleManager.ZH_CN,
            LocaleManager.ZH_TW,
            LocaleManager.JA,
        )
        val labels = codes.map { code ->
            when (code) {
                LocaleManager.ZH_CN -> getString(R.string.lang_zh_cn)
                LocaleManager.ZH_TW -> getString(R.string.lang_zh_tw)
                LocaleManager.EN -> getString(R.string.lang_en)
                LocaleManager.JA -> getString(R.string.lang_ja)
                else -> getString(R.string.lang_follow_system)
            }
        }.toTypedArray()
        val current = LocaleManager.get(this)
        var pending = codes.indexOf(current).coerceAtLeast(0)
        val d = density

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * d).toInt(), (20 * d).toInt(), (24 * d).toInt(), (2 * d).toInt())
            addView(TextView(this@OnboardingActivity).apply {
                text = I18n.t("选择界面语言")
                textSize = 22f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(getColor(R.color.text_primary))
                includeFontPadding = false
            })
            addView(TextView(this@OnboardingActivity).apply {
                text = I18n.t("语言翻译不一定 100% 正确")
                textSize = 12f
                setTextColor(getColor(R.color.ink_hint))
                setPadding(0, (6 * d).toInt(), 0, 0)
            })
            addView(TextView(this@OnboardingActivity).apply {
                text = I18n.t("之后可以在「设置 → 语言」里改")
                textSize = 12f
                setTextColor(getColor(R.color.ink_hint))
                setPadding(0, (2 * d).toInt(), 0, 0)
            })
        }

        val dlg = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setCustomTitle(head)
            .setSingleChoiceItems(labels, pending) { _, which -> pending = which }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.confirm) { _, _ ->
                val code = codes[pending]
                if (code != LocaleManager.get(this)) {
                    LocaleManager.set(this, code)
                    LocaleManager.applyDefault(this)
                    recreate()
                }
            }
            .create()
        DialogKeeper.track(this, dlg, "onboarding.language") { act ->
            (act as? OnboardingActivity)?.askLanguageFirst()
        }
        dlg.fitCard(this)
        dlg.show()
        dlg.applyPillButtonStyle()
    }

    private fun render(animated: Boolean = true) {
        tvStep.text = if (step == 0) I18n.t("开始之前") else I18n.t("第 {0} 步 / 共 {1} 步", step, TOTAL_STEPS - 1)
        // 第一步没有「上一步」，按钮整行留给「下一步」（足行宽）
        btnBack.visibility = if (step == 0) View.GONE else View.VISIBLE
        btnNext.text = if (step < TOTAL_STEPS - 1) I18n.t("下一步") else I18n.t("开始使用")
        // 「查看说明书」只在第一页出现，且是无填充的描边按钮
        btnManual.visibility = if (step == 0) View.VISIBLE else View.GONE
        // 第一页没有左侧按钮时，竖屏把主按钮左边距去掉（和「查看说明书」等宽对齐）；
        // 横屏两个按钮并排，留够空隙别黏在一起
        val landscape = resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val gap = when {
            step != 0 -> (10 * density).toInt()
            landscape -> (26 * density).toInt()
            else -> 0
        }
        (btnNext.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            lp.marginStart = gap
            btnNext.layoutParams = lp
        }

        body.removeAllViews()
        when (step) {
            0 -> renderIntro()
            1 -> renderPermissions()
            2 -> renderWorkMode()
            3 -> renderNotify()
            else -> renderDone()
        }

        if (animated) {
            // 换页时才给微动效：内容区沿翻页方向浮入，标题与步数同时淡一下
            val forward = step >= lastRenderedStep
            val shift = (if (forward) 22 else -22) * density
            // 先把滚动位置归零，否则页面高度变了会被夹到一个突兀的位置
            svOnb.scrollTo(0, 0)
            val backward = step < lastRenderedStep
            // 淡入但不留空窗：内容一换上来就带一点透明度、立刻可见，再淡到 1，中间不会有空白帧
            body.alpha = if (backward) 0.55f else 0.35f
            body.translationY = if (backward) (-12 * density) else shift
            body.post {
                body.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(if (backward) 140 else 180)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .start()
            }
            tvTitle.alpha = 0.3f
            tvTitle.animate().alpha(1f).setDuration(180).start()
            tvStep.alpha = 0.3f
            tvStep.animate().alpha(1f).setDuration(180).start()
            btnManual.alpha = if (step == 0) 0f else 1f
            if (step == 0) {
                btnManual.animate().alpha(1f).setDuration(180).start()
            }
            btnBack.alpha = if (step == 0) 0f else 0.3f
            if (step != 0) btnBack.animate().alpha(1f).setDuration(180).start()
        } else {
            // 返回页面 / 权限状态变化：内容直接呈现，不带位移与淡入，避免下沉或卡顿
            body.alpha = 1f
            body.translationY = 0f
            tvTitle.alpha = 1f
            tvStep.alpha = 1f
            btnManual.alpha = if (step == 0) 1f else 0f
            btnBack.alpha = if (step == 0) 0f else 1f
        }
        lastRenderedStep = step
    }

    private fun renderIntro() {
        tvTitle.text = I18n.t("欢迎使用云键")

        // 软件图标：让人一进来就知道打开的是哪个 App
        body.addView(android.widget.ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(
                (84 * density).toInt(),
                (84 * density).toInt(),
            ).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                bottomMargin = (18 * density).toInt()
            }
            contentDescription = I18n.t("云键图标")
            clipRoundedIcon(17f)
        })
        heading(I18n.t("云键能做什么"))
        para(I18n.t("把屏幕上的悬浮按键映射成真实的按键输入：游戏里按悬浮键＝按 Q/E/数字键，横屏游戏、竖屏聊天都能用。"))
        heading(I18n.t("两步就能跑起来"))
        para(I18n.t("1. 授予「悬浮窗」权限，按键才画得出来。\n2. 选一个工作模式（root 或 Shizuku），按键才注入得进系统。"))
        heading(I18n.t("无障碍是可选项"))
        para(I18n.t("它只服务于「竖屏时暂停服务」和「打字时自动暂停」；不开也能正常映射，只是这两个功能不生效。"))
        heading(I18n.t("接下来"))
        para(I18n.t("下面几页带你逐项配好权限与通道，配完就能加按键、启动服务。"))
    }

    private fun renderPermissions() {
        tvTitle.text = I18n.t("权限")
        val overlayOk = Settings.canDrawOverlays(this)
        val a11yOk = isA11yEnabled()

        statusLine(I18n.t("悬浮窗权限"), overlayOk)
        para(I18n.t("必需。没有它，屏幕上不会显示任何按键。"))
        actionButton(
            if (overlayOk) I18n.t("已授予") else I18n.t("去授予悬浮窗权限"),
            enabled = !overlayOk,
            ok = overlayOk,
        ) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                ),
            )
        }

        statusLine(I18n.t("无障碍权限"), a11yOk)
        para(I18n.t("可选。用于「竖屏时暂停服务」和「打字时自动暂停」；不开也能映射，只是这两个功能不生效。"))
        actionButton(
            if (a11yOk) I18n.t("已开启") else I18n.t("去开启无障碍权限"),
            enabled = !a11yOk,
            ok = a11yOk,
        ) {
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        para(I18n.t("提示：在系统无障碍列表里找到「云键」并打开开关即可。"))
    }

    private fun renderWorkMode() {
        tvTitle.text = I18n.t("工作模式")
        val rootOk = Shell.suBinary() != null
        val shizukuInstalled = Shell.shizukuInstalled(this)
        val shizukuGranted = Shell.shizukuGranted()
        // 配置里 root 模式默认是开的，但本机没有 root 时不能沿用这个默认值，
        // 否则第一次装完打开导览会显示“root 模式：已开启”，和“未检测到 root”自相矛盾
        if (store.useRootMode && !rootOk) store.useRootMode = false

        para(I18n.t("云键靠一条「高权限通道」把按键注入系统，二选一即可：root 手机用 root，免 root 用 Shizuku。"))

        statusLine(I18n.t("root 模式"), rootOk && store.useRootMode)
        actionButton(
            when {
                store.useRootMode -> I18n.t("root 模式：已开启")
                rootOk -> I18n.t("使用 root 模式")
                else -> I18n.t("未检测到 root")
            },
            enabled = !store.useRootMode && rootOk,
            ok = store.useRootMode,
        ) {
            store.useRootMode = true
            Shell.sync(this)
            Toasts.show(this, I18n.t("已开启 root 工作模式"))
            render()
        }
        if (!rootOk) para(I18n.t("本机没有检测到 root，继续用 Shizuku 也可以。"))

        statusLine(I18n.t("Shizuku 模式"), shizukuGranted && store.useShizukuMode)
        actionButton(
            when {
                !shizukuInstalled -> I18n.t("Shizuku 未安装")
                store.useShizukuMode -> I18n.t("Shizuku 模式：已开启")
                !Shell.shizukuRunning() -> I18n.t("Shizuku 未运行")
                !shizukuGranted -> I18n.t("申请 Shizuku 授权")
                else -> I18n.t("使用 Shizuku 模式")
            },
            // 未安装也要能点：点了直接进 Shizuku 帮助页（和侧边栏那颗按钮一个行为）
            enabled = !store.useShizukuMode,
            ok = store.useShizukuMode,
        ) {
            when {
                !Shell.shizukuInstalled(this) ->
                    startActivity(Intent(this, ShizukuHelpActivity::class.java))
                !Shell.shizukuRunning() -> {
                    val launch = Shell.shizukuLaunchIntent(this)
                    if (launch != null) {
                        Toasts.show(this, I18n.t("请先在 Shizuku 里启动服务"))
                        runCatching { startActivity(launch) }
                    } else {
                        Toasts.show(this, I18n.t("没找到 Shizuku 应用，可能被卸载了"), true)
                    }
                }
                !Shell.shizukuGranted() -> runCatching { Shizuku.requestPermission(SHIZUKU_HELP_REQUEST) }
                else -> {
                    store.useShizukuMode = true
                    Shell.sync(this)
                    Toasts.show(this, I18n.t("已开启 Shizuku 工作模式"))
                    render()
                }
            }
        }
        para(if (rootOk || shizukuGranted) I18n.t("看起来通道已经通了，点「下一步」继续。") else I18n.t("两项都还没打通也能先进主页，之后在设置页里补。"))
    }

    // ---------------- 通知权限 ----------------

    /** 用户有没有真正拿到通知权限（Android 13 以下系统默认就算有） */
    private fun hasNotifyPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** 状态栏通知有没有被真正打开（用户可能在系统里单独关掉过这个 App 的通知） */
    private fun notifyUsable(): Boolean =
        hasNotifyPermission() && NotificationManagerCompat.from(this).areNotificationsEnabled()

    private fun notifyAskedBefore(): Boolean =
        getSharedPreferences("keyskin", MODE_PRIVATE).getBoolean("notify_asked", false)

    private fun markNotifyAsked() {
        getSharedPreferences("keyskin", MODE_PRIVATE).edit().putBoolean("notify_asked", true).apply()
    }

    /** 申请过、被拒、且系统已不再弹窗（勾了「不再询问」）→ 只能去设置页手动开 */
    private fun notifyPermanentlyDenied(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasNotifyPermission() && notifyAskedBefore() &&
            !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)

    private val notifyLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        markNotifyAsked()
        if (!granted) Toasts.show(this, I18n.t("没有拿到通知权限，状态栏不会有运行提示"), true)
        render(animated = false)
    }

    /**
     * 通知权限：只影响状态栏那条前台服务提示，不影响按键映射本身，
     * 所以允许直接跳过，拒绝也不挡着进主页。
     */
    private fun renderNotify() {
        tvTitle.text = I18n.t("通知权限")
        val usable = notifyUsable()
        val needSystemSettings = notifyPermanentlyDenied() || !NotificationManagerCompat.from(this).areNotificationsEnabled()

        statusLine(I18n.t("通知权限"), usable)
        para(I18n.t("云键跑前台服务时会在状态栏挂一条通知，显示服务在跑、已暂停还是受限运行，顺带能一键暂停/恢复。"))
        para(I18n.t("拒绝也不影响按键映射，只是看不到这条提示，从这个界面也停不掉服务而已，可以在设置页里随时补上。"))

        actionButton(
            when {
                usable -> I18n.t("已授予")
                notifyPermanentlyDenied() -> I18n.t("去系统设置里打开")
                else -> I18n.t("授予通知权限")
            },
            enabled = !usable,
            ok = usable,
        ) {
            if (needSystemSettings) {
                runCatching {
                    startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                    )
                }
            } else {
                notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (!usable) {
            para(
                if (notifyPermanentlyDenied())
                    I18n.t("系统已经不再弹这个权限框了，只能去「设置 → 通知」里手动打开；也可以点「下一步」跳过。")
                else I18n.t("点「下一步」可以直接跳过，之后在设置页里补。")
            )
        }
    }

    private fun renderDone() {
        tvTitle.text = I18n.t("可以开始了")
        para(I18n.t("权限和工作模式都配好了。回主页点「启动服务」，按键就会出现在屏幕上。"))
        heading(I18n.t("日常使用"))
        para(I18n.t("· 主页「新增按键」：加按键、选图标、绑键码，尺寸 / 不透明度 / 振动都能单独调。\n· 设置页按需要补权限、调按键整体缩放与不透明度、导入导出配置。\n· 「关闭并退出」会停掉服务与注入进程；直接从后台滑掉则保持原状态。"))
        heading(I18n.t("小提示"))
        para(I18n.t("第一次启动若提示缺权限，弹窗里点「修复」会直接打开设置页，那里能补齐。"))
    }

    // ---------------- 小工具 ----------------

    private fun heading(text: String) {
        body.addView(TextView(this).apply {
            this.text = text
            setTextColor(resources.getColor(R.color.text_primary, theme))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, (16 * density).toInt(), 0, (6 * density).toInt())
        })
    }

    private fun para(text: String) {
        body.addView(TextView(this).apply {
            this.text = text
            setTextColor(resources.getColor(R.color.text_primary, theme))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(5f * density, 1f)
            setPadding(0, (6 * density).toInt(), 0, 0)
        })
    }

    /** 一行「名称 + 已/未」的状态，绿色代表已就绪 */
    private fun statusLine(name: String, ok: Boolean) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, (14 * density).toInt(), 0, 0)
        }
        row.addView(TextView(this).apply {
            text = name
            setTextColor(resources.getColor(R.color.text_primary, theme))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        row.addView(TextView(this).apply {
            text = if (ok) I18n.t("  已就绪") else I18n.t("  待配置")
            setTextColor(if (ok) getColor(R.color.success) else getColor(R.color.warn))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding((8 * density).toInt(), 0, 0, 0)
        })
        body.addView(row)
    }

    /**
     * 一行操作按钮。
     * - enabled：还能点（描边样式）
     * - ok：这一项已经完成（透明底不变，只把描边换成绿色，文字也淡一点，不再整块变灰）
     */
    private fun actionButton(
        label: String,
        enabled: Boolean,
        ok: Boolean = false,
        onClick: () -> Unit,
    ) {
        val btn = Button(this).apply {
            text = label
            isEnabled = enabled
            alpha = if (enabled || ok) 1f else 0.55f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = when {
                // 已完成项与侧边栏的「可用」按钮一致：绿色实心胶囊 + 墨色细描边 + 白字
                ok -> android.graphics.drawable.GradientDrawable().apply {
                    setColor(0xFF2E7D32.toInt())
                    cornerRadius = 100f * density
                    setStroke((1.4f * density).toInt(), 0xFF1E5423.toInt())
                }
                enabled -> resources.getDrawable(R.drawable.bg_btn_outline, theme)
                else -> AccentDrawables.primaryPill(this@OnboardingActivity)
            }
            setTextColor(
                when {
                    ok -> 0xFFFFFFFF.toInt()
                    else -> resources.getColor(R.color.ink, theme)
                },
            )
            setPadding((16 * density).toInt(), 0, (16 * density).toInt(), 0)
            // 高度跟底栏那排按钮同源（竖屏 42、横屏 36）
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                resources.getDimensionPixelSize(R.dimen.home_action_btn_height),
            ).apply { topMargin = (12 * density).toInt() }
            setOnClickListener { onClick() }
        }
        body.addView(btn)

        // 横屏：整页很宽，授权按钮不再拉满一行，改成跟底栏「下一步」等宽、靠左对齐
        if (resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        ) {
            btn.post {
                val nextW = btnNext.width
                val lp = btn.layoutParams as? LinearLayout.LayoutParams
                if (nextW > 0 && lp != null) {
                    lp.width = nextW
                    lp.gravity = android.view.Gravity.START
                    btn.layoutParams = lp
                }
            }
        }
    }

    // ---------------- 收尾 ----------------

    private fun isA11yEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_accessibility_services") ?: ""
        val on = Settings.Secure.getInt(contentResolver, "accessibility_enabled", 0) == 1
        if (!on) return false
        // 组件名必须用 ComponentName 拼：短形式「包名/.overlay.X」会被按 applicationId 展开，
        // 调试版带 .debug 后缀就会展开成不存在的类，系统里那条存了但服务起不来
        val comp = android.content.ComponentName(
            this,
            com.keyskin.app.overlay.TypingWatcherService::class.java,
        ).flattenToString()
        return enabled.split(':').any {
            val c = it.trim()
            c == comp || c == "$packageName/.overlay.TypingWatcherService"
        }
    }

    private fun confirmSkip() {
        val dlg = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("跳过导览？"))
            .setMessage(I18n.t("权限和工作模式还没配好，之后可以在设置页里随时补。"))
            // 右边那颗「继续导览」是有颜色的主按钮，左边「跳过」走次要的描边样式
            .setPositiveButton(I18n.t("继续导览"), null)
            .setNegativeButton(I18n.t("跳过")) { _, _ -> finishOnboarding() }
            .create()
        DialogKeeper.track(this, dlg, "onboarding.skip") { act -> (act as? OnboardingActivity)?.confirmSkip() }
        dlg.fitCard(this)
        dlg.show()
        dlg.apply { applyPillButtonStyle() }
    }

    /** 悬浮窗与无障碍都授了，这一页才算配好 */
    private fun permissionsReady(): Boolean = Settings.canDrawOverlays(this) && isA11yEnabled()

    /** root / Shizuku 至少有一条真的通了 */
    private fun workModeReady(): Boolean =
        (store.useRootMode && Shell.suBinary() != null) ||
            (store.useShizukuMode && Shell.shizukuGranted())

    /**
     * 权限页点「下一步」但还有没授的：先说清楚缺的是哪一项，
     * 左边「仍然继续」照样放行，右边「继续授权」直接把缺的那个系统页打开。
     */
    private fun confirmPermissionsNext() {
        val overlayOk = Settings.canDrawOverlays(this)
        val a11yOk = isA11yEnabled()
        val message = when {
            !overlayOk && !a11yOk -> I18n.t(
                "悬浮窗和无障碍都还没授权。没有悬浮窗权限，屏幕上画不出按键，服务也无法启动；无障碍只影响「竖屏时暂停服务」和「打字时自动暂停」。",
            )
            !overlayOk -> I18n.t("悬浮窗还没授权。没有它，屏幕上不会显示任何按键，服务也无法启动。")
            else -> I18n.t("无障碍还没授权。它只影响「竖屏时暂停服务」和「打字时自动暂停」，不开也能正常映射。")
        }
        val dlg = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("权限还没配好"))
            .setMessage(message)
            .setNegativeButton(I18n.t("仍然继续")) { _, _ -> goToStep(step + 1) }
            .setPositiveButton(I18n.t("继续授权")) { _, _ -> openMissingPermission() }
            .create()
        DialogKeeper.track(this, dlg, "onboarding.permNext") { act ->
            (act as? OnboardingActivity)?.confirmPermissionsNext()
        }
        dlg.fitCard(this)
        dlg.show()
        dlg.apply { applyPillButtonStyle() }
    }

    /** 「继续授权」：先补悬浮窗（必需项），补完回来再补无障碍 */
    private fun openMissingPermission() {
        if (!Settings.canDrawOverlays(this)) {
            runCatching {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName"),
                    ),
                )
            }
        } else {
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
    }

    /** 工作模式页点「下一步」但 root / Shizuku 都没通：同样先拦一下，按钮位置与其他弹窗一致 */
    private fun confirmWorkModeNext() {
        val dlg = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("工作模式还没选"))
            .setMessage(
                I18n.t("root 和 Shizuku 两条通道都还没通，按键注入不进系统，进主页后服务也无法启动。"),
            )
            .setNegativeButton(I18n.t("仍然继续")) { _, _ -> goToStep(step + 1) }
            .setPositiveButton(I18n.t("继续配置"), null)
            .create()
        DialogKeeper.track(this, dlg, "onboarding.modeNext") { act ->
            (act as? OnboardingActivity)?.confirmWorkModeNext()
        }
        dlg.fitCard(this)
        dlg.show()
        dlg.apply { applyPillButtonStyle() }
    }

    private fun finishOnboarding() {
        // 重看导览：不记完成标记、不再拉起主页，直接退回设置页
        if (replay) {
            finish()
            return
        }
        store.onboardingDone = true
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
