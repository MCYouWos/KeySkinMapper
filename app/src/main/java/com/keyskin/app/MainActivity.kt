package com.keyskin.app

import com.keyskin.app.data.Palette
import android.Manifest
import androidx.activity.ComponentActivity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.keyskin.app.overlay.Haptics
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.graphics.drawable.GradientDrawable
import android.widget.TextView
import android.widget.PopupWindow
import android.widget.Toast
import java.io.File
import kotlin.math.hypot
import com.keyskin.app.data.I18n
import com.keyskin.app.data.ImageUtil
import com.keyskin.app.data.EditDraft
import com.keyskin.app.data.KeyItem
import com.keyskin.app.data.PendingEdit
import com.keyskin.app.data.KeyNames
import com.keyskin.app.data.KeyStore
import com.keyskin.app.data.ThemeMode
import com.keyskin.app.ui.DialogKeeper
import com.keyskin.app.ui.NumberInput
import com.keyskin.app.ui.fitCard
import com.keyskin.app.ui.applyPillButtonStyle
import com.keyskin.app.ui.WIDE_CARD_RATIO
import com.keyskin.app.ui.WIDE_CARD_LIST_RATIO
import com.keyskin.app.ui.cardListHeight
import com.keyskin.app.ui.alignListToTitle
import com.keyskin.app.ui.pillRippleBackground
import com.keyskin.app.ui.attachPressScale
import com.keyskin.app.ui.DragStyle
import com.keyskin.app.ui.ThemeSettingsActivity
import com.keyskin.app.ui.PredictiveBack
import com.keyskin.app.overlay.OverlayService
import com.keyskin.app.data.BackupManager
import com.keyskin.app.overlay.RootInjector
import com.keyskin.app.overlay.Shell
import rikka.shizuku.Shizuku
import com.keyskin.app.overlay.TypingState
import com.keyskin.app.overlay.TypingWatcherService
import com.keyskin.app.ui.KeyEditActivity

class MainActivity : ComponentActivity() {

    private companion object {
        /**
         * 本进程内是否已经对某条启动警告点过「忽略」。
         * 只活在内存里：App 被杀掉重新启动后会自然回到 false，警告会重新弹。
         */
        var a11yWarnIgnored = false
        var modeWarnIgnored = false
        /** recreate（切深浅色）时保存“停在哪一页 + 设置页滚到哪”，回来别弹回主页 */
        const val STATE_PAGE = "ks_state_page"
        const val STATE_SETTINGS_SCROLL = "ks_state_settings_scroll"
        /** 旋转 / recreate 后要把编辑态一起带回来，不然横屏一回编辑就没了 */
        const val STATE_EDIT_MODE = "ks_state_edit_mode"
        const val STATE_EDIT_SELECTED = "ks_state_edit_selected"
        const val STATE_EDIT_SNAPSHOT = "ks_state_edit_snapshot"
        const val STATE_EDIT_GROUPS = "ks_state_edit_groups"
        /** 状态胶囊的字号：固定 13sp，不跟着宽度缩（长标签折成两行，跟导入导出那颗按钮一样） */
        const val PILL_TEXT_SP = 13f
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.keyskin.app.data.ThemeMode.wrap(com.keyskin.app.data.LocaleManager.wrap(newBase)))
    }

    private lateinit var store: KeyStore

    private var startBtnDefaultTint: android.content.res.ColorStateList? = null
    private var startBtnDefaultText: android.content.res.ColorStateList? = null

    private lateinit var listContainer: RecyclerView
    private var keyAdapter: KeyAdapter? = null
    private var keyTouchHelper: ItemTouchHelper? = null
    private lateinit var llKeyHeader: View
    private lateinit var tvEmpty: TextView

    /** 当前选中（并生效）的分组索引：浮层只画这一组这一套按键 */
    private var currentGroup = 0
    private var groupNames = mutableListOf<String>()

    private val SHIZUKU_REQUEST_CODE = 7742

    /** 主题切换后整页重建一次（等开关动画播完再建，否则滑块会被重建直接“闪现”掉） */
    private var recreatePending = false
    private fun recreateAfterSwitchAnim() {
        if (recreatePending) return
        recreatePending = true
        Handler(mainLooper).postDelayed({
            if (!isFinishing && !isDestroyed) recreate()
        }, 220)
    }

    /** 当前界面实际是深色还是浅色（用来对比设置里存的主题模式） */
    private fun wasDarkBefore(): Boolean {
        val mode = resources.configuration.uiMode
        return (mode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    /** 导出配置包：系统“另存为” */
    private val createBackup =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            if (uri == null) return@registerForActivityResult
            Toasts.show(this, I18n.t("正在导出…"))
            Thread {
                val result = BackupManager.export(this, uri, pendingExportGroups)
                runOnUiThread { Toasts.show(this, result.message, true) }
            }.start()
        }

    /** 导出时只带哪几组；null 表示整份导出 */
    private var pendingExportGroups: List<Int>? = null

    /**
     * 导出入口：设置页给「全部分组 / 选择分组」，分组列表底部给「导出当前分组 / 选择分组」。
     * 选好的分组记在 [pendingExportGroups]，随后走系统的保存位置选择。
     */
    private fun showExportDialog(fromList: Boolean) {
        val options = if (fromList) {
            arrayOf(I18n.t("导出当前分组"), I18n.t("选择分组"))
        } else {
            arrayOf(I18n.t("全部分组"), I18n.t("选择分组"))
        }
        // 选项后面挂一个 →，跟「从哪里导入」那个弹窗同一套行布局（这里不需要图标，图标位收起）
        val exportAdapter = object : android.widget.ArrayAdapter<String>(
            this, R.layout.item_dialog_icon, R.id.tvItemLabel, options,
        ) {
            override fun getView(
                position: Int,
                convertView: android.view.View?,
                parent: android.view.ViewGroup,
            ): android.view.View {
                val row = super.getView(position, convertView, parent)
                row.findViewById<android.widget.ImageView>(R.id.ivItemIcon)
                    ?.visibility = View.GONE
                return row
            }
        }
        val dlg = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("导出配置包"))
            .setAdapter(exportAdapter) { _, which ->
                if (which == 0) {
                    startExport(if (fromList) listOf(currentGroup) else null)
                } else {
                    showExportGroupPicker()
                }
            }
            .setNegativeButton(I18n.t("取消"), null)
            .create()
        // 转屏后照原样弹回来
        DialogKeeper.track(this, dlg, "main.export") { act ->
            (act as? MainActivity)?.showExportDialog(fromList)
        }
        dlg.fitCard(this)
        dlg.show()
        dlg.apply { applyPillButtonStyle() }
    }

    private fun startExport(groups: List<Int>?) {
        pendingExportGroups = groups
        Toasts.show(this, I18n.t("开始导出配置包，选个保存位置"))
        createBackup.launch(BackupManager.suggestedFileName())
    }

    /** 选择要导出的分组：复选框多选，默认勾当前分组；没有按键的分组会跳过 */
    private fun showExportGroupPicker() {
        val d = resources.displayMetrics.density
        val counts = runCatching {
            store.loadItems().groupBy { it.groupIndex }.mapValues { it.value.size }
        }.getOrDefault(emptyMap())

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // 上边 11dp：跟系统列表弹窗的标题间距对齐（自绘容器自己不带这一段）
        list.setPadding(0, (11 * d).toInt(), 0, 0)
        val checks = ArrayList<CheckBox>()
        groupNames.forEachIndexed { index, name ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                isClickable = true
                // 关掉 focusable：全局那套「矮而可聚焦」的按钮兜底就扫不到这行，只剩水波纹、不做按下缩小
                isFocusable = false
                // 跟「选择一个键码」的行一个模子：同一个最小高、同一档上下行距
                minimumHeight = (50 * d).toInt()
                setPadding(0, (9 * d).toInt(), 0, (9 * d).toInt())
                // 行背景自带整行水波纹 + 底部 1dp 底线；最后一行只留波纹，末尾不会多一条悬空的线
                setBackgroundResource(
                    if (index == groupNames.lastIndex) R.drawable.bg_row_ripple
                    else R.drawable.bg_card_item,
                )
            }
            val cb = CheckBox(this).apply {
                isChecked = index == currentGroup
                // 复选框只是指示，点哪儿都算点整行
                isClickable = false
                isFocusable = false
                setPadding(0, 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = (4 * d).toInt() }
            }
            row.addView(cb)
            val tv = TextView(this).apply {
                text = KeyStore.displayGroupName(name) + "   " + I18n.t("{0} 个按键", counts[index] ?: 0)
                textSize = 15f
                maxLines = 1
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(resources.getColor(R.color.text_primary, theme))
            }
            row.addView(
                tv,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            row.setOnClickListener { cb.isChecked = !cb.isChecked }
            checks.add(cb)
            list.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        // 列表区高度跟着分组数走：分组少就矮，装不下才用到上限，不会只剩两项还撑一片空白
        val listCap = com.keyskin.app.ui.cardListHeight(this)
        list.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED),
            android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED),
        )
        val listHeight = list.measuredHeight.coerceAtMost(listCap)
        val scroll = com.keyskin.app.ui.DragScrollView(this).apply {
            isFillViewport = false
            addView(list, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
            ))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, listHeight,
            )
        }
        // 跟素材库 / 选择一个键码同一套：标题下、按钮上各一条 hairline，标题与线之间让 10dp
        val lineColor = getColor(R.color.hairline)
        val lineH = (1 * d).toInt().coerceAtLeast(1)
        val headLine = View(this).apply {
            setBackgroundColor(lineColor)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, lineH)
                .apply { topMargin = (10 * d).toInt() }
        }
        val footLine = View(this).apply {
            setBackgroundColor(lineColor)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, lineH)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(headLine)
            addView(scroll)
            addView(footLine)
        }

        val title = I18n.t("选择要导出的分组")
        val dlg = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setNegativeButton(I18n.t("取消"), null)
            .setPositiveButton(I18n.t("确定"), null)
            .create()
        DialogKeeper.track(this, dlg, "main.exportGroups") { act ->
            (act as? MainActivity)?.showExportGroupPicker()
        }
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val picked = checks.indices.filter { checks[it].isChecked }
                if (picked.isEmpty()) {
                    Toasts.show(this, I18n.t("先勾选要导出的分组"))
                    return@setOnClickListener
                }
                val withItems = picked.filter { (counts[it] ?: 0) > 0 }
                if (withItems.isEmpty()) {
                    Toasts.show(this, I18n.t("所选分组里没有按键"))
                    return@setOnClickListener
                }
                val skipped = picked.size - withItems.size
                if (skipped > 0) Toasts.show(this, I18n.t("已跳过 {0} 个没有按键的分组", skipped))
                dlg.dismiss()
                startExport(withItems)
            }
        }
        // 跟素材库 / 选择一个键码同一句调用：宽度也是同一个常量，三边一起变
        dlg.fitCard(this, WIDE_CARD_RATIO)
        dlg.show()
        dlg.apply { applyPillButtonStyle() }
        // 标题自己的内边距偏大，写死的 24dp 会整体偏左：显示后按标题实测位置补
        dlg.alignListToTitle(title, list)
    }

    /** 导入配置包：选文件 → 再选追加 / 覆盖 */
    private val openBackup =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val uri = result.data?.data ?: return@registerForActivityResult
            askImportPlace(uri)
        }
    private lateinit var tvCount: TextView
    private lateinit var pager: com.keyskin.app.ui.SwipePager
    private lateinit var settingsScroll: android.widget.ScrollView
    private lateinit var tabHome: View
    private lateinit var tabSettings: View
    private lateinit var ivTabHome: android.widget.ImageView
    private lateinit var ivTabSettings: android.widget.ImageView
    private lateinit var tvTabHome: TextView
    private lateinit var tvTabSettings: TextView
    private lateinit var tvScaleLabel: TextView
    private lateinit var sbScale: SeekBar
    private lateinit var tvGlobalOpacityLabel: TextView
    private lateinit var sbGlobalOpacity: SeekBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 第一次打开先走导览：介绍 + 权限 + 工作模式，走完再进主页
        val firstStore = KeyStore(this)
        if (!firstStore.onboardingDone) {
            startActivity(Intent(this, com.keyskin.app.ui.OnboardingActivity::class.java))
            finish()
            return
        }

        setContentView(R.layout.activity_main)
        // 顶栏先按当前窗口摆一份，保证下面 findViewById 一定拿得到（随后按实测尺寸校正）
        inflateHomeHeader(
            inflateMode = com.keyskin.app.ui.LayoutMode.mode(this),
            bind = false,
        )
        watchWindowSizeForRail()
        applyRailInsetsForLandscape()

        showLastCrash()
        maybeShowWhatsNew()

        store = KeyStore(this)

        findViewById<View>(R.id.rowThemeSettings).setOnClickListener {
            startActivity(Intent(this, ThemeSettingsActivity::class.java))
        }
        PredictiveBack.install(this) { handleBack() }
        listContainer = findViewById(R.id.listContainer)
        listContainer.layoutManager = LinearLayoutManager(this)
        listContainer.adapter = KeyAdapter().also { keyAdapter = it }
        setupKeyListDrag()
        llKeyHeader = findViewById(R.id.llKeyHeader)
        // 旋转 / 重建回来时把编辑态恢复（否则横屏一下编辑模式就丢了）
        runCatching { restoreEditState(savedInstanceState) }
        tvEmpty = findViewById(R.id.tvEmpty)
        tvCount = findViewById(R.id.tvCount)
        groupNames = store.groupNames()
        currentGroup = store.activeGroup.coerceIn(0, groupNames.size - 1)
        renderGroupChips()
        // 顶栏里「关于」图标进「关于云键」、服务状态按钮的三态切换、关闭退出，
        // 统一在这一处绑定；顶栏换过布局（宽窗口 ↔ 小窗）都由它重新绑一遍
        bindHomeHeader()
        pager = findViewById(R.id.pager)
        settingsScroll = findViewById(R.id.settingsScroll)
        tabHome = findViewById(R.id.tabHome)
        tabSettings = findViewById(R.id.tabSettings)
        ivTabHome = findViewById(R.id.ivTabHome)
        ivTabSettings = findViewById(R.id.ivTabSettings)
        tvTabHome = findViewById(R.id.tvTabHome)
        tvTabSettings = findViewById(R.id.tvTabSettings)

        // 底部两个按钮 + 左右滑动都会走这里，统一刷新选中态
        pager.onPageChanged = { index -> applyTabSelection(index) }
        tabHome.setOnClickListener { pager.setPage(0, true) }
        tabSettings.setOnClickListener { pager.setPage(1, true) }
        // 切深浅色会走 recreate，这里把原来的页号与设置页滚动位置恢复回去
        val restoredPage = savedInstanceState?.getInt(STATE_PAGE, 0) ?: 0
        // 别处点「修复」跳进来时落在设置页：root / Shizuku 两张胶囊在那里
        val jumpToSettings = intent?.getBooleanExtra("open_settings", false) == true
        val page = if (jumpToSettings) 1 else restoredPage
        pager.setPage(page, false)
        applyTabSelection(page)
        if (jumpToSettings) {
            // 用掉就清掉，下次普通启动别又跳过来
            intent?.removeExtra("open_settings")
            settingsScroll.post { settingsScroll.scrollTo(0, 0) }
        } else if (restoredPage == 1) {
            val restoredScroll = savedInstanceState?.getInt(STATE_SETTINGS_SCROLL, 0) ?: 0
            settingsScroll.post { settingsScroll.scrollTo(0, restoredScroll) }
        }
        tvScaleLabel = findViewById(R.id.tvScaleLabel)
        sbScale = findViewById(R.id.sbScale)
        tvGlobalOpacityLabel = findViewById(R.id.tvGlobalOpacityLabel)
        sbGlobalOpacity = findViewById(R.id.sbGlobalOpacity)

        findViewById<View>(R.id.btnOverlayPermission).setOnClickListener {
            if (Settings.canDrawOverlays(this)) {
                Toasts.show(this, I18n.t("悬浮窗权限已授予"))
            } else {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName"),
                    ),
                )
            }
        }

        findViewById<View>(R.id.btnA11yPermission).setOnClickListener {
            if (isA11yEnabled()) {
                Toasts.show(this, I18n.t("无障碍权限已开启"))
                return@setOnClickListener
            }
            // 高权限通道（root / Shizuku）在位时直接写系统设置自动开启，不再跳系统设置页
            Shell.sync(this)
            val mode = Shell.activeMode()
            if (mode.isNotEmpty()) {
                val name = if (mode == "shizuku") "Shizuku" else "root"
                Toasts.show(this, I18n.t("正在通过 {0} 开启无障碍…", name))
                enableA11yAutomatically()
            } else {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        findViewById<View>(R.id.btnRootMode).setOnClickListener { toggleRootMode() }
        findViewById<View>(R.id.btnShizukuMode).setOnClickListener { toggleShizukuMode() }

        // 四颗权限胶囊：宽度变化（首次布局 / 转屏 / 切语言）时重算标签排版。监听只挂一次
        listOf(R.id.btnOverlayPermission, R.id.btnA11yPermission, R.id.btnRootMode, R.id.btnShizukuMode)
            .forEach { id ->
                val pill = findViewById<View>(id) ?: return@forEach
                pill.addOnLayoutChangeListener { v, left, _, right, _, _, _, _, _ ->
                    if (v === pill) fitPillLabel(pill, PILL_TEXT_SP)
                }
            }

        findViewById<View>(R.id.btnExportConfig).setOnClickListener { showExportDialog(false) }
        findViewById<View>(R.id.btnImportConfig).setOnClickListener { startImportFlow() }
        // 日文这类长文案在竖屏排不进一行：按实测宽度缩字号，实在排不下才折两行并留足内边距
        fitSoftPillLabel(findViewById(R.id.btnExportConfig))
        fitSoftPillLabel(findViewById(R.id.btnImportConfig))

        // 分组按键列表滑到底的两颗按钮，走的是同一套导入 / 导出流程
        findViewById<View>(R.id.btnListExportConfig).setOnClickListener { showExportDialog(true) }
        findViewById<View>(R.id.btnListImportConfig).setOnClickListener { startImportFlow() }
        // 列表底部那组「导出 / 导入」同样按实测宽度缩字号
        fitSoftPillLabel(findViewById(R.id.btnListExportConfig))
        fitSoftPillLabel(findViewById(R.id.btnListImportConfig))
        // 主页一个按键都没有时，中间直接给一颗导入按键
        findViewById<View>(R.id.btnEmptyImport).setOnClickListener { startImportFlow() }

        findViewById<View>(R.id.btnManual).setOnClickListener {
            startActivity(Intent(this, com.keyskin.app.ui.ManualActivity::class.java))
        }

        findViewById<View>(R.id.btnReplayOnboarding).setOnClickListener {
            // 带 EXTRA_REPLAY：这是重看，不算首次安装的导览，跳过时不弹确认框
            startActivity(
                Intent(this, com.keyskin.app.ui.OnboardingActivity::class.java)
                    .putExtra(com.keyskin.app.ui.OnboardingActivity.EXTRA_REPLAY, true)
            )
        }

        findViewById<View>(R.id.btnAbout).setOnClickListener {
            startActivity(Intent(this, com.keyskin.app.ui.AboutActivity::class.java))
        }

        findViewById<Button>(R.id.btnDiagLog).setOnClickListener {
            Toasts.show(this, I18n.t("正在打开运行日志"))
            startActivity(android.content.Intent(this, com.keyskin.app.ui.LogActivity::class.java))
        }

        // 底栏「编辑 / 删除 / 保存」：容器尺寸固定，文字自己缩
        listOf(R.id.btnEditKeys, R.id.btnDeleteKeys, R.id.btnAdd).forEach { id ->
            val box = findViewById<View>(id) ?: return@forEach
            box.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (v === box) fitHomeActionLabels()
            }
        }

        // 底部两颗按钮：常态「编辑 + 新建按键」，编辑态「取消 + 保存」
        findViewById<View>(R.id.btnEditKeys).setOnClickListener {
            when {
                editMode -> cancelEditMode()
                // 一个按键都没有时进编辑态没有意义（列表是空的，只能对着空表头点取消）
                store.loadItems().isEmpty() -> Toasts.show(this, I18n.t("还没有任何按键，先新建一个"))
                else -> enterEditMode()
            }
        }
        findViewById<View>(R.id.btnAdd).setOnClickListener {
            if (editMode) {
                exitEditMode()
                Toasts.show(this, I18n.t("已保存"))
                runCatching { OverlayService.reload() }
                renderGroupChips()
                renderList()
            } else {
                // 新建的按键放进当前分组
                startActivity(
                    Intent(this, KeyEditActivity::class.java)
                        .putExtra(KeyEditActivity.EXTRA_GROUP, currentGroup),
                )
            }
        }
        findViewById<View>(R.id.btnMoreKeys).setOnClickListener { showEditMenu() }

        findViewById<View>(R.id.btnDeleteKeys).setOnClickListener { deleteSelectedKeys() }

        sbScale.progress = (((store.globalScale - 0.5f) * 100f).toInt()).coerceIn(0, 150)
        sbScale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val scale = 0.5f + progress / 100f
                tvScaleLabel.text = I18n.t("按键整体缩放：{0}%", (scale * 100).toInt())
                if (fromUser) {
                    // 拖动过程中不落盘（每次写 SharedPreferences 都要过一次 IPC），
                    // 只走轻量通道改字段 + 重绘，松手时再统一保存
                    pendingGlobalScale = scale
                    OverlayService.applyGlobalLive(scale, pendingGlobalOpacity ?: store.globalOpacity)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val scale = pendingGlobalScale ?: (0.5f + (seekBar?.progress ?: 0) / 100f)
                pendingGlobalScale = null
                store.globalScale = scale
                // 松手只做轻量收尾：立刻落地最后一格 + 对齐触摸层，
                // 不再走全量 reload（那会把主线程卡住，松手后没法马上再抓把手）
                OverlayService.applyGlobalFinal(scale, pendingGlobalOpacity ?: store.globalOpacity)
            }
        })
        tvScaleLabel.text = I18n.t("按键整体缩放：{0}%", (store.globalScale * 100).toInt())
        tvScaleLabel.setOnClickListener { promptGlobalScale() }

        sbGlobalOpacity.max = 90
        sbGlobalOpacity.progress = (((store.globalOpacity - 0.1f) * 100f).toInt()).coerceIn(0, 90)
        tvGlobalOpacityLabel.text = I18n.t("按键整体不透明度：{0}%", (store.globalOpacity * 100).toInt())
        tvGlobalOpacityLabel.setOnClickListener { promptGlobalOpacity() }
        sbGlobalOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val opacity = (progress + 10) / 100f
                tvGlobalOpacityLabel.text = I18n.t("整体透明度：{0}%", (opacity * 100).toInt())
                if (fromUser) {
                    pendingGlobalOpacity = opacity
                    OverlayService.applyGlobalLive(pendingGlobalScale ?: store.globalScale, opacity)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val opacity = pendingGlobalOpacity ?: (((seekBar?.progress ?: 0) + 10) / 100f)
                pendingGlobalOpacity = null
                store.globalOpacity = opacity
                OverlayService.applyGlobalFinal(pendingGlobalScale ?: store.globalScale, opacity)
            }
        })

        val cbHideInApp = findViewById<com.keyskin.app.ui.ToggleSwitch>(R.id.cbHideInApp)

        /** 勾了「竖屏时暂停服务」时，「在云键内不显示按键」没有意义：置灰不可勾 */
        fun syncHideInAppState() {
            val locked = store.pauseInPortrait
            cbHideInApp.isEnabled = !locked
            cbHideInApp.alpha = if (locked) 0.45f else 1.0f
            if (locked && store.hideInApp) {
                store.hideInApp = false
                cbHideInApp.isChecked = false
            }
        }

        val cbPausePortrait = findViewById<com.keyskin.app.ui.ToggleSwitch>(R.id.cbPausePortrait)
        cbPausePortrait.isChecked = store.pauseInPortrait
        cbPausePortrait.setOnCheckedChangeListener { _, checked ->
            store.pauseInPortrait = checked
            syncHideInAppState()
            // 开关类改动统一走平滑刷新：先让滑块动画播完，再重建浮层窗口
            OverlayService.reloadSmooth()
        }

        cbHideInApp.isChecked = store.hideInApp
        syncHideInAppState()
        cbHideInApp.setOnCheckedChangeListener { _, checked ->
            store.hideInApp = checked
            // 勾上时如果人就在云键里，立刻把浮层收掉
            OverlayService.appForeground(true)
            OverlayService.reloadSmooth()
        }

        val cbTypingPause = findViewById<com.keyskin.app.ui.ToggleSwitch>(R.id.cbTypingPause)
        cbTypingPause.isChecked = store.pauseOnTyping
        cbTypingPause.setOnCheckedChangeListener { _, checked ->
            store.pauseOnTyping = checked
            OverlayService.reloadSmooth()
            if (checked) ensureTypingWatcher()
        }

        val cbPixelStyle = findViewById<com.keyskin.app.ui.ToggleSwitch>(R.id.cbPixelStyle)
        cbPixelStyle.isChecked = store.pixelStyle
        cbPixelStyle.setOnCheckedChangeListener { _, checked ->
            store.pixelStyle = checked
            OverlayService.reloadSmooth()
            // 列表会把每张图重新解一遍，同步跑同样会把动画吃掉，挪到动画结束之后
            listContainer.postDelayed({ if (!isFinishing && !isDestroyed) renderList() }, 170)
        }

        val cbVibrate = findViewById<com.keyskin.app.ui.ToggleSwitch>(R.id.cbVibrate)
        cbVibrate.isChecked = store.vibrate
        cbVibrate.setOnCheckedChangeListener { _, checked ->
            store.vibrate = checked
            OverlayService.reloadSmooth()
        }

        val sbVibrateMs = findViewById<SeekBar>(R.id.sbVibrateMs)
        val tvVibrateLabel = findViewById<TextView>(R.id.tvVibrateLabel)
        sbVibrateMs.max = 195
        sbVibrateMs.progress = (store.vibrateMs - 5).coerceIn(0, 195)
        tvVibrateLabel.text = I18n.t("振动时长：{0}ms", store.vibrateMs)
        tvVibrateLabel.setOnClickListener { promptVibrateMs() }
        sbVibrateMs.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                store.vibrateMs = progress + 5
                tvVibrateLabel.text = I18n.t("振动时长：{0}ms", store.vibrateMs)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        requestNotificationPermissionIfNeeded()

        Shell.sync(this)

        // 一打开就自动检测 root（后台跑，不卡启动；su 已记住授权时基本无感）
        // 没有 root 时按钮直接显示“root 不可用”，而不是假的“关”
        detectRoot()

        // 旋转前还开着的弹窗（确认删除 / 关闭退出…）在重建后原样重弹一次
        runCatching { DialogKeeper.restore(this) }
    }

    /**
     * 导航栏朝向：够宽走左侧栏，否则贴底横排。
     *
     * 判断依据是**这扇窗口自己的实际像素尺寸**（布置完成后量 content 的宽高），
     * 不是 configuration.orientation、也不是 screenWidthDp —— 那两个在系统小窗 / 分屏里
     * 经常还报整块屏幕的尺寸，于是横屏切进小窗后底栏仍然被挪到左边。
     * 参考 KernelSU Style UI Kit 的 useNavigationRail：840dp 以上，或 600dp 以上且高宽比小于 1.2。
     */
    private fun isRailSize(widthPx: Int, heightPx: Int): Boolean =
        com.keyskin.app.ui.LayoutMode.sideRail(widthPx, heightPx, resources.displayMetrics.density)

    /** 记住上次应用的形态，尺寸没变就不重复重排 */
    private var railApplied: Boolean? = null

    /** 上次应用的完整形态（见 [LayoutMode] 的 NAV_*），矮窗口与普通横屏要分开记 */
    private var navModeApplied: Int? = null

    /** 是否为「又矮又窄」的分屏窗口：侧栏要收窄，顶栏右侧那颗按钮只留图标 */
    private val compactWindow: Boolean
        get() = navModeApplied == com.keyskin.app.ui.LayoutMode.NAV_RAIL_COMPACT

    /** 顶栏是否用紧凑排法（走侧栏的极限分屏、留底栏的方形窗口都算） */
    private val headerCompact: Boolean
        get() = navModeApplied?.let { com.keyskin.app.ui.LayoutMode.headerCompact(it) } == true

    /** 当前顶栏用的是哪一版：[LayoutMode.NV_*] 之一（竖着摆 / 横屏一行 / 矮窗口紧凑） */
    private var homeHeaderMode: Int? = null

    /** 分组行被搬进可滚动区前，原来所在的容器与位置（退出极限形态时放回用） */
    private var groupBarSlot: Pair<android.view.ViewGroup, Int>? = null

    /**
     * 顶栏按形态选布局：
     * - home_header：标题、副标题，主操作行在下面一行（竖屏、系统小窗那种竖长条）；
     * - home_header_wide：主操作行抬到标题右侧同行（真正的横屏全屏）；
     * - home_header_compact：标题块压小、右侧按钮收窄（极限分屏走侧栏时，或接近正方形的窗口
     *   仍留底栏时——顶栏偷点高度，别把列表挤没）。
     *
     * 不用 layout-land 限定符，是因为系统小窗里 orientation 仍然是 landscape，
     * 那份"横屏顶栏"会被选中——于是底栏已经回到底部了，顶栏还是横屏那一套。
     */
    private fun inflateHomeHeader(inflateMode: Int, bind: Boolean = true) {
        val host = findViewById<android.widget.LinearLayout>(R.id.homeHeaderHost) ?: return
        if (homeHeaderMode == inflateMode && host.childCount > 0) return
        homeHeaderMode = inflateMode
        val res = when {
            com.keyskin.app.ui.LayoutMode.headerCompact(inflateMode) -> R.layout.home_header_compact
            inflateMode == com.keyskin.app.ui.LayoutMode.NAV_RAIL -> R.layout.home_header_wide
            else -> R.layout.home_header
        }
        host.removeAllViews()
        layoutInflater.inflate(res, host, true)
        // tvCount 在顶栏里，换过布局之后必须重新取一次
        tvCount = findViewById(R.id.tvCount)
        if (bind) bindHomeHeader()
    }

    /** 顶栏里的控件统一在这里绑定：换布局 / 重建都能用同一套逻辑 */
    private fun bindHomeHeader() {
        // 点标题右侧那颗「关于」图标进「关于云键」（标题文字本身不再响应点击）
        findViewById<View>(R.id.ivHomeAbout)?.setOnClickListener {
            startActivity(Intent(this, com.keyskin.app.ui.AboutActivity::class.java))
        }
        // 图标按文字基线做视觉居中：父容器只对齐外框，中文会看起来偏低一截
        // （极限分屏那版顶栏没有标题与关于图标，这里判空跳过）
        val aboutIcon = findViewById<View>(R.id.ivHomeAbout)
        val titleView = findViewById<TextView>(R.id.tvHomeTitle)
        if (aboutIcon != null && titleView != null) {
            runCatching { com.keyskin.app.ui.alignIconToText(aboutIcon, titleView) }
        }

        // 服务状态按钮：未启动时只按「启动服务」量宽，其余状态按中文最长态量宽；
        // 文字变化时同步重排（不 post），避免先按旧字号画一帧、下一帧才变大变两行
        val serviceBtn = findViewById<Button>(R.id.btnStartService) ?: return
        serviceBtn.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v === serviceBtn) fitServiceLabel()
        }
        serviceBtn.post { fitServiceLabel() }
        serviceBtn.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                fitServiceLabel(s?.toString())
            }
        })

        // 先记下原始配色，服务停掉后要能恢复回去
        startBtnDefaultTint = serviceBtn.backgroundTintList
        startBtnDefaultText = serviceBtn.textColors
        // 一个按钮管三态：未启动=启动；运行中=暂停；暂停中=恢复
        serviceBtn.setOnClickListener {
            when (OverlayService.stateText()) {
                OverlayService.STATE_RUNNING -> {
                    // 先立刻变成“已暂停”的样子（只改按钮自身，很快），
                    // 真正的暂停指令压到按压缩放 / 水波纹播完之后再发：
                    // 服务那边要撤掉浮层窗口和十几个触摸层窗口，那些 WindowManager
                    // 增删要几十毫秒，跟点击动画挤在同一帧就会「点一下卡一下」
                    optimisticServiceVisual("paused")
                    Toasts.show(this, I18n.t("已暂停"))
                    listContainer.postDelayed(
                        { sendServiceAction(OverlayService.ACTION_PAUSE) },
                        PRESS_ANIM_MS,
                    )
                    listContainer.postDelayed({ updateStatus() }, PRESS_ANIM_MS + 260)
                }
                // 恢复也要走同一套检查：暂停期间可能把 Shizuku / 无障碍 / 工作模式关掉了。
                // 这里不预上色：检查没过（权限全缺）时如果先画成「受限运行」，
                // 关窗后要等 900ms 的乐观窗口过期才退回「启动服务」，看起来就是闪一下。
                // 真正允许启动时，reallyStartService / resumeService 会立刻上色，够跟手。
                else -> {
                    startOverlay()
                }
            }
        }

        findViewById<Button>(R.id.btnQuit)?.setOnClickListener { confirmQuit() }
    }

    /** 窗口尺寸变化（全屏 ↔ 小窗 / 分屏 / 折叠）时按实测尺寸重新摆一遍 */
    private fun watchWindowSizeForRail() {
        val content = findViewById<android.view.View>(android.R.id.content) ?: return
        content.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            applyLayoutForWindow(right - left, bottom - top)
        }
    }

    /**
     * 按窗口实测宽高摆一遍。系统小窗 / 分屏里 WindowMetrics 不可靠（部分 ROM 仍报整屏尺寸），
     * 所以一律用 content 的实测值走这条路。
     */
    private fun applyLayoutForWindow(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val content = findViewById<android.view.View>(android.R.id.content) ?: return
        val mode = com.keyskin.app.ui.LayoutMode.mode(w, h, resources.displayMetrics.density)
        val rail = mode != com.keyskin.app.ui.LayoutMode.NAV_BOTTOM
        if (rail == railApplied && mode == navModeApplied) return
        railApplied = rail
        navModeApplied = mode
        val d = resources.displayMetrics.density
        com.keyskin.app.data.AppLog.i(
            "layout",
            "window ${(w / d).toInt()}x${(h / d).toInt()}dp -> " + when (mode) {
                com.keyskin.app.ui.LayoutMode.NAV_RAIL -> "side rail"
                com.keyskin.app.ui.LayoutMode.NAV_RAIL_COMPACT -> "side rail (compact)"
                com.keyskin.app.ui.LayoutMode.NAV_BOTTOM_COMPACT -> "bottom bar (compact header)"
                else -> "bottom bar"
            },
        )
        applyNavPlacement(rail)
        applySettingsHeaderForLandscape(rail)
        applyHomeHeaderCompactLayout(headerCompact)
        applyCompactActionButtons(compactWindow)
        // 顶栏跟着一起换：窄窗口要回到竖着摆的那份，不然小窗里还是横屏的排法
        inflateHomeHeader(inflateMode = mode)
        androidx.core.view.ViewCompat.requestApplyInsets(content)
    }

    /**
     * 横屏全屏被系统拖成小窗时，有些 ROM 既不重建 Activity 也不给配置变化，
     * 尺寸回调还可能只报一次中间态，结果底栏就一直留在左边。
     * onResume / onConfigurationChanged / 窗口焦点变化时再按实测尺寸补摆一次。
     */
    private fun recheckLayoutNow() {
        val content = findViewById<android.view.View>(android.R.id.content) ?: return
        applyLayoutForWindow(content.width, content.height)
    }

    /** 宽屏时压扁设置页标题块；其他情况下恢复成竖着摆的样式 */
    private fun applySettingsHeaderForLandscape(railSize: Boolean) {
        val d = resources.displayMetrics.density
        val header = findViewById<android.widget.LinearLayout>(R.id.llSettingsHeader) ?: return
        if (!railSize) {
            header.setPadding((16 * d).toInt(), (8 * d).toInt(), (16 * d).toInt(), (8 * d).toInt())
            header.gravity = android.view.Gravity.TOP or android.view.Gravity.START
            (header.getChildAt(0) as? TextView)?.textSize = 30f
            (header.getChildAt(1) as? TextView)?.textSize = 12f
            return
        }
        header.setPadding((16 * d).toInt(), (2 * d).toInt(), (16 * d).toInt(), (4 * d).toInt())
        // 横屏标题栏矮，标题和副标题在块内垂直居中
        header.gravity = android.view.Gravity.CENTER_VERTICAL
        (header.getChildAt(0) as? TextView)?.textSize = 22f
        (header.getChildAt(1) as? TextView)?.textSize = 11.5f
    }

    /**
     * 极限分屏（顶栏只剩按钮 + ×）时，把顶栏以下那点固定区域也全部让出来：
     * 分割线整条撤掉；「默认分组 / 新增分组」这一排从固定区搬进可滚动区的最前面，
     * 跟着列表一起滚，不再永久占着一条横向空间。
     * 退出极限状态时按记下的原位置原样放回，来回切不会残留。
     */
    private fun applyHomeHeaderCompactLayout(compact: Boolean) {
        val d = resources.displayMetrics.density
        val groupBar = findViewById<android.view.View>(R.id.llGroupBar) ?: return
        val hairline = findViewById<android.view.View>(R.id.homeHairline)
        hairline?.visibility = if (compact) android.view.View.GONE else android.view.View.VISIBLE

        val scroll = findViewById<android.view.View>(R.id.scrollHome) as? android.view.ViewGroup
        val scrollContent = scroll?.getChildAt(0) as? android.view.ViewGroup
        val parent = groupBar.parent as? android.view.ViewGroup

        if (compact) {
            if (scrollContent != null && parent !== scrollContent) {
                groupBarSlot = parent?.let { p -> p to p.indexOfChild(groupBar) }
                parent?.removeView(groupBar)
                scrollContent.addView(groupBar, 0)
                // 横向内边距跟顶栏按钮的 14dp 对齐：胶囊、列表卡片、顶栏按钮同一条左基准线
                scrollContent.setPadding(
                    (14f * d).toInt(), (2f * d).toInt(), (14f * d).toInt(), (8f * d).toInt(),
                )
            }
            // 搬进可滚动区后，左对齐交给内容容器的 20dp 内边距，
            // 这里不再重复加横向内边距——否则胶囊会比下面列表卡片往右错一截
            groupBar.setPadding(0, (2f * d).toInt(), 0, (2f * d).toInt())
        } else {
            val slot = groupBarSlot
            if (slot != null && scrollContent != null && parent === scrollContent) {
                groupBarSlot = null
                scrollContent.removeView(groupBar)
                val (host, idx) = slot
                host.addView(groupBar, idx.coerceIn(0, host.childCount))
                scrollContent.setPadding(
                    (20f * d).toInt(), (8f * d).toInt(), (20f * d).toInt(), (8f * d).toInt(),
                )
            }
            groupBar.setPadding(
                (20f * d).toInt(), (6f * d).toInt(), (20f * d).toInt(), (6f * d).toInt(),
            )
        }
    }

    /**
     * 只有「又矮又窄」的极限分屏才把主页底部那两排按钮压扁到 30dp（顶栏那颗服务按钮也是 30dp，
     * 一排看起来齐），其他形态（竖屏、横屏全屏、系统小窗、方形窗口）一律回到 dimens 里的原高度。
     */
    private fun applyCompactActionButtons(compact: Boolean) {
        val d = resources.displayMetrics.density
        val normalH = resources.getDimensionPixelSize(R.dimen.home_action_btn_height)
        val targetH = if (compact) (30f * d).toInt() else normalH

        listOf(
            R.id.btnEditKeys,
            R.id.btnDeleteKeys,
            R.id.btnAdd,
            R.id.btnListExportConfig,
            R.id.btnListImportConfig,
        ).forEach { id ->
            val v = findViewById<android.view.View>(id) ?: return@forEach
            val lp = v.layoutParams ?: return@forEach
            if (lp.height != targetH) {
                lp.height = targetH
                v.layoutParams = lp
            }
        }
        findViewById<android.view.View>(R.id.btnMoreKeys)?.let { v ->
            val lp = v.layoutParams
            if (lp != null && (lp.width != targetH || lp.height != targetH)) {
                lp.width = targetH
                lp.height = targetH
                v.layoutParams = lp
            }
        }

        val labelSp = if (compact) 14f else 15.5f
        listOf(R.id.tvBtnEditLabel, R.id.tvBtnAddLabel, R.id.tvBtnDeleteKeysLabel).forEach { id ->
            findViewById<android.widget.TextView>(id)?.setTextSize(
                android.util.TypedValue.COMPLEX_UNIT_SP, labelSp,
            )
        }
        val backupSp = if (compact) 13f else 14f
        listOf(R.id.btnListExportConfig, R.id.btnListImportConfig).forEach { id ->
            val row = findViewById<android.view.View>(id) as? android.view.ViewGroup ?: return@forEach
            for (i in 0 until row.childCount) {
                (row.getChildAt(i) as? android.widget.TextView)?.setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_SP, backupSp,
                )
            }
        }
    }

    private fun applyNavPlacement(rail: Boolean) {
        val root = findViewById<android.widget.LinearLayout>(R.id.mainRoot)
        val nav = findViewById<android.widget.LinearLayout>(R.id.navBar)
        val divider = findViewById<android.view.View>(R.id.navDivider)
        val pagerView = findViewById<android.view.View>(R.id.pager)
        val density = resources.displayMetrics.density

        // 先把布局还原成「翻页区 - 横线 - 底栏」的竖着摆法，再从干净状态决定要不要换成侧栏。
        // 这样横屏全屏 ↔ 系统小窗 / 分屏来回切都不会残留上一次的排布。
        root.orientation = android.widget.LinearLayout.VERTICAL
        nav.orientation = android.widget.LinearLayout.HORIZONTAL
        nav.gravity = android.view.Gravity.NO_GRAVITY
        nav.setPadding(0, 0, 0, 0)
        pagerView.layoutParams = android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0
        ).apply { weight = 1f }

        root.removeView(nav)
        root.removeView(divider)
        root.addView(divider, android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT, (1 * density).toInt()
        ))
        root.addView(nav, android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT, (58 * density).toInt()
        ))

        // 两个入口平分宽度、撑满底栏高度
        listOf(R.id.tabHome, R.id.tabSettings).forEach { id ->
            val tab = findViewById<android.widget.LinearLayout>(id)
            tab.layoutParams = android.widget.LinearLayout.LayoutParams(
                0, android.widget.LinearLayout.LayoutParams.MATCH_PARENT
            ).apply { weight = 1f }
        }

        // 图标热区与文字字号先还原成竖屏那套（侧栏那版会收窄，切回来不能留着残留）
        val iconPadDefault = (14 * density).toInt()
        val iconPadVDefault = (6 * density).toInt()
        listOf(R.id.ivTabHome, R.id.ivTabSettings).forEach { id ->
            findViewById<android.widget.ImageView>(id)
                ?.setPadding(iconPadDefault, iconPadVDefault, iconPadDefault, iconPadVDefault)
        }
        listOf(R.id.tvTabHome, R.id.tvTabSettings).forEach { id ->
            findViewById<android.widget.TextView>(id)
                ?.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }

        if (!rail) return

        // 侧栏宽度：横屏全屏时 104dp；极限分屏（又矮又窄）时收到 72dp，
        // 不然按 104dp 算下来要吃掉窗口宽度的四分之一，列表那边明显变窄
        val narrow = compactWindow
        val railW = ((if (narrow) 72f else 104f) * density).toInt()
        root.orientation = android.widget.LinearLayout.HORIZONTAL
        nav.orientation = android.widget.LinearLayout.VERTICAL
        nav.gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
        nav.setPadding(0, ((if (narrow) 8f else 18f) * density).toInt(), 0, 0)

        // 翻页区改成横向铺满：宽度吃剩余空间，高度撑满
        pagerView.layoutParams = android.widget.LinearLayout.LayoutParams(
            0, android.widget.LinearLayout.LayoutParams.MATCH_PARENT
        ).apply { weight = 1f }

        // 顺序变成「侧栏 - 竖分隔线 - 翻页区」
        root.removeView(nav)
        root.removeView(divider)
        root.addView(nav, 0, android.widget.LinearLayout.LayoutParams(
            railW, android.widget.LinearLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(divider, 1, android.widget.LinearLayout.LayoutParams(
            (1 * density).toInt(), android.widget.LinearLayout.LayoutParams.MATCH_PARENT
        ))

        // 两个入口在侧栏里按内容高度竖排，不再平分高度
        listOf(R.id.tabHome, R.id.tabSettings).forEach { id ->
            val tab = findViewById<android.widget.LinearLayout>(id)
            tab.layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = ((if (narrow) 8f else 14f) * density).toInt() }
        }

        // 侧栏里图标胶囊与文字尺寸：72dp 的极限侧栏里都得收一收，否则贴满整个宽度
        val iconPadH = ((if (narrow) 9f else 14f) * density).toInt()
        val iconPadV = (6 * density).toInt()
        listOf(R.id.ivTabHome, R.id.ivTabSettings).forEach { id ->
            findViewById<android.widget.ImageView>(id)?.setPadding(iconPadH, iconPadV, iconPadH, iconPadV)
        }
        val tabTextSp = if (narrow) 11.0f else 12.5f
        listOf(R.id.tvTabHome, R.id.tvTabSettings).forEach { id ->
            findViewById<android.widget.TextView>(id)?.setTextSize(
                android.util.TypedValue.COMPLEX_UNIT_SP, tabTextSp
            )
        }
    }

    /**
     * 全面屏安全区：走侧栏时，侧栏与刘海连成一片（底色铺到窗口左边和顶部，
     * 图标文字再按安全区往里收），翻页区自己留出状态栏/导航栏的空间；
     * 其他情况（竖屏、系统小窗、分屏）回到「根布局整体让开安全区」的默认做法。
     *
     * 同一个 insets 回调里按当前形态重算，来回切换不会叠加出残留边距。
     */
    private fun applyRailInsetsForLandscape() {
        val density = resources.displayMetrics.density
        val content = findViewById<android.view.View>(android.R.id.content)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(content) { _, insets ->
            val root = findViewById<android.widget.LinearLayout>(R.id.mainRoot)
            val nav = findViewById<android.widget.LinearLayout>(R.id.navBar)
            val pagerView = findViewById<android.view.View>(R.id.pager)
            val bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            )
            // 尺寸还没量出来时按当时实测值再算一次兜底
            val rail = railApplied ?: isRailSize(content.width, content.height)
            if (rail) {
                // 根布局不再留边：整块窗口由侧栏与内容各自铺底色
                root.setPadding(0, 0, 0, 0)
                // 侧栏：左边给挖孔、上边给状态栏、下边给导航栏，底色因此铺满这几条
                val navTop = ((if (compactWindow) 10f else 18f) * density).toInt()
                nav.setPadding(bars.left, navTop + bars.top, 0, bars.bottom)
                // 翻页区：顶部避状态栏、底部避导航栏，右侧也跟着让开右侧挖孔
                pagerView.setPadding(0, bars.top, bars.right, bars.bottom)
            } else {
                // 竖着摆的窗口（含系统小窗）：安全区统一让根布局收进去
                root.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                nav.setPadding(0, 0, 0, 0)
                pagerView.setPadding(0, 0, 0, 0)
            }
            insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(content)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (storeInitialized()) {
            // 尺寸回调会自己重排；这里只兜底刷新一次安全区
            applyRailInsetsForLandscape()
        }
        // 横屏全屏拖成小窗时，个别 ROM 只走到这里、尺寸回调报的还是中间态，
        // 隔一拍再按实测尺寸补摆一次，避免底栏一直赖在左边
        findViewById<android.view.View>(android.R.id.content)
            ?.postDelayed({ runCatching { recheckLayoutNow() } }, 220)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 分屏 / 小窗被拖动、被系统重新摆位时不一定会发配置变化，焦点回来时补一次
        if (hasFocus) {
            findViewById<android.view.View>(android.R.id.content)
                ?.postDelayed({ runCatching { recheckLayoutNow() } }, 180)
        }
    }

    private fun storeInitialized(): Boolean = this::store.isInitialized

    override fun onResume() {
        super.onResume()
        // 在「主题设置」页改过深浅色：回到这里时重建一次，避免页面还是旧配色
        if (!recreatePending && ThemeMode.isDark(this) != wasDarkBefore()) {
            recreateAfterSwitchAnim()
            return
        }
        // 按当前真实状态刷一次服务按钮，避免停在上一帧的外观
        runCatching { refreshServiceButton() }
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermissionListener) }
        askUnsavedEdit()
        // 从系统设置页补完权限回来，立刻重探一次，不等下一秒的巡检
        recheckPermissionsInBackground()
        updateStatus()
        renderList()
        // 旋转屏回来、或从别的页面回来时，把编辑态界面重新对齐一次（长按失效多是这里脱节）
        runCatching { syncEditModeUi() }
        statusTicker.postDelayed(statusTick, 1000)
        // 从横屏全屏被系统收成小窗 / 拉成方形时，重新按实测尺寸摆一次底栏与顶栏
        findViewById<android.view.View>(android.R.id.content)
            ?.postDelayed({ runCatching { recheckLayoutNow() } }, 220)
    }

    /** 拖动滑条时的临时值：松手或离开页面才落盘 */
    private var pendingGlobalScale: Float? = null
    private var pendingGlobalOpacity: Float? = null

    override fun onPause() {
        // 拖动中被切走时兜底把临时值落盘（正常松手已在 onStopTrackingTouch 里写过了）
        pendingGlobalScale?.let { store.globalScale = it; pendingGlobalScale = null }
        pendingGlobalOpacity?.let { store.globalOpacity = it; pendingGlobalOpacity = null }
        super.onPause()
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener) }
        statusTicker.removeCallbacks(statusTick)
        // 离开主页（去编辑按键 / 切页面）就让撤销失效，避免把之后的改动一起抹掉
        runCatching { hideUndoBar() }
    }

    private val statusTicker = Handler(Looper.getMainLooper())

    /** 上一次渲染时，每行「启用」状态的指纹；浮层里被功能操作改了就算不一样，需要重画列表 */
    private var lastEnabledFingerprint: String = ""
    /** 权限探测是否正在后台跑（同一时刻只跑一个，避免堆积） */
    private var permProbeInFlight = false

    /**
     * 在后台重新探一次权限，回到主线程刷新缓存 + 主按钮。
     * 之前缓存只在「启动 / 恢复」时写一次，运行中把权限关掉（或补全）按钮不会跟着变色，
     * 就是这里缺了巡检。
     */
    private fun recheckPermissionsInBackground() {
        if (permProbeInFlight) return
        permProbeInFlight = true
        Thread {
            val snap = runCatching { precheckSnapshot() }.getOrNull()
            runOnUiThread {
                permProbeInFlight = false
                if (snap == null || isFinishing || isDestroyed) return@runOnUiThread
                val changed = snap.a11yOk != cachedA11yOk ||
                    snap.modeOk != cachedModeOk ||
                    snap.overlayOk != cachedOverlayOk
                cachedOverlayOk = snap.overlayOk
                cachedA11yOk = snap.a11yOk
                cachedModeOk = snap.modeOk
                // 补齐了才把「忽略过警告」作废，下次真关掉还会照常提醒
                if (snap.a11yOk) a11yWarnIgnored = false
                if (snap.modeOk) modeWarnIgnored = false
                if (changed) refreshServiceButton()
            }
        }.start()
    }

    private val statusTick = object : Runnable {
        override fun run() {
            updateModeButtons()
            // 权限可能是在 App 之外被改的（关 / 补 Shizuku、无障碍）：先重探一次再刷主按钮状态
            recheckPermissionsInBackground()
            refreshServiceButton()
            // 浮层里的功能操作（比如“停用按键”）会改启用状态，这里发现变化就同步重画列表
            val now = enabledFingerprint(store.loadItems())
            if (now != lastEnabledFingerprint) renderList()
            statusTicker.postDelayed(this, 1000)
        }
    }

    /** 第一次返回只提醒，两秒内再按一次才真退出，免得手滑直接退掉 */
    private var lastBackAt = 0L

    override fun onSaveInstanceState(outState: android.os.Bundle) {
        super.onSaveInstanceState(outState)
        // 记录当前页与设置页滚动位置（recreate 后要原地回来）
        DialogKeeper.onSaveInstanceState(this)
        outState.putInt(STATE_PAGE, pager.currentPage)
        outState.putInt(STATE_SETTINGS_SCROLL, settingsScroll.scrollY)
        // 编辑态（含已选中的按键与进入编辑前的勾选快照）一起存，旋转后原样恢复
        outState.putBoolean(STATE_EDIT_MODE, editMode)
        if (editMode) {
            outState.putStringArrayList(
                STATE_EDIT_SELECTED,
                ArrayList(keyAdapter?.selectedUids().orEmpty()),
            )
            outState.putStringArrayList(
                STATE_EDIT_SNAPSHOT,
                ArrayList(
                    editSnapshot.map { (uid, v) ->
                        uid + "," + (if (v.first) 1 else 0) + "," +
                            (if (v.second) 1 else 0) + "," + (if (v.third) 1 else 0)
                    },
                ),
            )
            // 编辑态里挪过组的按键也记下来（uid -> 原本的组），旋转后点「取消」照样能放回原位
            outState.putStringArrayList(
                STATE_EDIT_GROUPS,
                ArrayList(editGroupSnapshot.map { "${it.key},${it.value}" }),
            )
        }
    }

    /** 把存下来的编辑态恢复到界面上（旋转 / recreate 后调用） */
    private fun restoreEditState(state: Bundle?) {
        if (state == null || !state.getBoolean(STATE_EDIT_MODE, false)) return
        editMode = true
        editSnapshot = state.getStringArrayList(STATE_EDIT_SNAPSHOT).orEmpty()
            .mapNotNull { line ->
                val parts = line.split(",")
                if (parts.size != 4) return@mapNotNull null
                parts[0] to Triple(parts[1] == "1", parts[2] == "1", parts[3] == "1")
            }
            .toMap()
        editGroupSnapshot = state.getStringArrayList(STATE_EDIT_GROUPS).orEmpty()
            .mapNotNull { line ->
                val idx = line.lastIndexOf(',')
                if (idx <= 0) return@mapNotNull null
                val g = line.substring(idx + 1).toIntOrNull() ?: return@mapNotNull null
                line.substring(0, idx) to g
            }
            .toMap(mutableMapOf())
        keyAdapter?.let { ad ->
            ad.showChecks = true
            ad.restoreSelection(state.getStringArrayList(STATE_EDIT_SELECTED).orEmpty())
            ad.notifyDataSetChanged()
        }
        llKeyHeader.visibility = View.VISIBLE
        runCatching { renderEditButtons() }
    }

    /** 返回手势（含系统预测性返回）都会走到这里：翻页 / 双击退出 */
    private fun handleBack() {
        // 编辑状态下返回键等于「取消」：退出编辑、不保存，也不提示退出 App
        if (editMode) {
            cancelEditMode()
            Toasts.show(this, I18n.t("已取消编辑"))
            return
        }
        if (pager.currentPage != 0) {
            pager.setPage(0, true)
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastBackAt > 2000) {
            lastBackAt = now
            Toasts.show(this, I18n.t("再按一次返回退出"))
            return
        }
        finish()
    }

    override fun onBackPressed() {
        handleBack()
    }

    private var leaveDialogShowing = false

    /**
     * 编辑页改了没保存就返回时，这里已经回到主页了，再问一句：
     * 放弃，还是带着草稿回到编辑页继续改。
     */
    /** 缩放数值：点标题用键盘输入；抽成方法，旋转重建后由 DialogKeeper 原样重弹（带回已输入的数字） */
    private fun promptGlobalScale(typed: Int? = null) {
        NumberInput.show(
            this, I18n.t("按键整体缩放（%）"), 50, 200,
            typed ?: (store.globalScale * 100).toInt(),
            keeperKey = "main.scale",
            rebuild = { act, v -> (act as? MainActivity)?.promptGlobalScale(v) },
        ) { value ->
            sbScale.progress = (value - 50).coerceIn(0, 150)
            store.globalScale = value / 100f
            tvScaleLabel.text = I18n.t("按键整体缩放：{0}%", value)
            OverlayService.applyGlobalFinal(value / 100f, store.globalOpacity)
        }
    }

    /** 整体不透明度数值：同上 */
    private fun promptGlobalOpacity(typed: Int? = null) {
        NumberInput.show(
            this, I18n.t("按键整体不透明度（%）"), 10, 100,
            typed ?: (store.globalOpacity * 100).toInt(),
            keeperKey = "main.opacity",
            rebuild = { act, v -> (act as? MainActivity)?.promptGlobalOpacity(v) },
        ) { value ->
            sbGlobalOpacity.progress = (value - 10).coerceIn(0, 90)
            store.globalOpacity = value / 100f
            tvGlobalOpacityLabel.text = I18n.t("按键整体不透明度：{0}%", value)
            OverlayService.applyGlobalFinal(store.globalScale, value / 100f)
        }
    }

    /** 振动时长数值：同上 */
    private fun promptVibrateMs(typed: Int? = null) {
        val sb = findViewById<SeekBar>(R.id.sbVibrateMs)
        val label = findViewById<TextView>(R.id.tvVibrateLabel)
        NumberInput.show(
            this, I18n.t("振动时长（毫秒）"), 5, 200,
            typed ?: store.vibrateMs, "ms",
            keeperKey = "main.vibrate",
            rebuild = { act, v -> (act as? MainActivity)?.promptVibrateMs(v) },
        ) { value ->
            sb.progress = (value - 5).coerceIn(0, 195)
            store.vibrateMs = value
            label.text = I18n.t("振动时长：{0}ms", value)
        }
    }

    /** 「关闭并退出」确认；抽成方法，旋转重建后由 DialogKeeper 原样重弹 */
    private fun confirmQuit() {
        val dialog = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("关闭并退出"))
            .setMessage(I18n.t("会停止悬浮服务、注入进程、关闭无障碍服务，并退出云键的所有界面。下次使用需要重新开启无障碍权限。"))
            // 危险动作用 negative（左侧，自动走红框红字），
            // 「取消」放 positive（右侧，自动走主题主色填充），和其他弹窗的按钮样式统一
            .setNegativeButton(I18n.t("退出")) { _, _ ->
                Toasts.show(this, I18n.t("已退出，下次启动需要重新开启无障碍权限"), true)
                shutdownOnQuit()
                OverlayService.quit(this)
                finishAffinity()
            }
            .setPositiveButton(I18n.t("取消"), null)
            .create()
        DialogKeeper.track(this, dialog, "main.quit") { act -> (act as? MainActivity)?.confirmQuit() }
        dialog.fitCard(this)
        dialog.show()
        dialog.apply { applyPillButtonStyle() }
    }

    /** 删除选中按键的确认弹窗 */
    private fun deleteSelectedKeys() {
        val uids = keyAdapter?.selectedUids()?.toList().orEmpty()
        if (uids.isEmpty()) {
            Toasts.show(this, I18n.t("先在列表里点选要删除的按键"))
            return
        }
        val dialog = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("删除这 {0} 个按键？", uids.size))
            .setMessage(I18n.t("删除后不可恢复，绑定关系要重新设置。"))
            .setPositiveButton(I18n.t("取消"), null)
            .setNegativeButton(I18n.t("删除")) { _, _ ->
                uids.forEach { uid -> store.delete(uid) }
                keyAdapter?.clearSelection()
                exitEditMode()
                renderList()
                runCatching { OverlayService.reload() }
                Toasts.show(this, I18n.t("已删除 {0} 个按键", uids.size))
            }
            .create()
        DialogKeeper.track(this, dialog, "main.deleteKeys") { act -> (act as? MainActivity)?.deleteSelectedKeys() }
        // 「删除」不可逆：放左边并标红，和按键设置页的删除确认保持一致
        dialog.fitCard(this)
        dialog.show()
        dialog.apply { applyPillButtonStyle() }
    }

    /**
     * 从编辑按键页退回来、改动还没保存：三选一。
     * 系统三按钮从左到右是 中性 → 否定 → 肯定，正好对应
     * 「放弃（红字红框，最左）/ 继续编辑（墨色线框，中间）/ 保存（主色填充，最右）」。
     */
    /**
     * 主页那两颗「导出 / 导入设定包」按钮的文字：日文最长，竖屏下一行排不进就折行、
     * 折行后又贴到胶囊边框上，很难看。这里按按钮实测宽度定字号：
     * 先试单行，从当前字号逐 0.5sp 往下缩到 10.5sp；还是放不下就允许折成两行，
     * 两行版本从 13sp 往下缩到「一行能放下」为止，左右各留 10dp 内边距。
     */
    private fun fitSoftPillLabel(button: View) {
        val group = button as? ViewGroup ?: return
        val label = (0 until group.childCount)
            .map { group.getChildAt(it) }
            .filterIsInstance<TextView>()
            .firstOrNull() ?: return
        val metrics = resources.displayMetrics
        // 同一「宽度 + 文案」只算一次：setTextSize 会再次触发布局，不拦住会反复重算
        var appliedKey: String? = null

        fun fit(width: Int) {
            if (width <= 0) return
            val key = width.toString() + "|" + label.text
            if (key == appliedKey) return
            appliedKey = key
            // 可用宽度 = 按钮宽 - 左右内边距 - 图标（16dp）- 图标与文字之间（6dp）- 字距余量
            val avail = width - button.paddingLeft - button.paddingRight -
                (16 * metrics.density) - (6 * metrics.density) - (4 * metrics.density)
            if (avail <= 0f) return
            val text = label.text.toString()
            label.gravity = android.view.Gravity.CENTER
            // 每次都从 XML 的基线字号重算，避免在上一轮缩过的字号上越缩越小
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
            label.isSingleLine = true
            label.maxLines = 1
            val tp = android.text.TextPaint(label.paint)
            var sp = 14f
            while (sp > 10.5f && tp.measureText(text) > avail) {
                sp -= 0.5f
                label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp)
                tp.textSize = label.textSize
            }
            if (tp.measureText(text) > avail) {
                // 单行怎么缩都放不下：折成两行，再按「每行放得下」把字号放大到上限 13sp
                label.isSingleLine = false
                label.maxLines = 2
                var sp2 = 13f
                label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp2)
                tp.textSize = label.textSize
                while (sp2 > 10f && tp.measureText(text) > avail * 2f) {
                    sp2 -= 0.5f
                    label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp2)
                    tp.textSize = label.textSize
                }
            }
        }

        // 首次布局完成才算；之后切语言、转屏、重建导致宽度或文案变化都会自动重算
        button.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
            if (v === button) fit(r - l)
        }
        if (button.width > 0) fit(button.width)
    }

    private fun askUnsavedEdit() {
        val draft = PendingEdit.peek() ?: return
        if (leaveDialogShowing) return
        leaveDialogShowing = true
        val dialog = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("放弃编辑吗？"))
            .setMessage(I18n.t("您还没有保存这次的修改。"))
            .setPositiveButton(I18n.t("保存")) { _, _ ->
                commitPendingEdit(draft)
            }
            .setNegativeButton(I18n.t("继续编辑")) { _, _ ->
                leaveDialogShowing = false
                startActivity(
                    Intent(this, KeyEditActivity::class.java)
                        .putExtra(KeyEditActivity.EXTRA_UID, draft.uid),
                )
            }
            .setNeutralButton(I18n.t("放弃")) { _, _ ->
                EditDraft.discard(filesDir, draft.uid)
                PendingEdit.clear()
                leaveDialogShowing = false
            }
            .create()
        // 只能点「放弃 / 继续编辑」关掉：点外部不消失，返回键也拦掉
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnKeyListener { _, keyCode, event ->
            keyCode == android.view.KeyEvent.KEYCODE_BACK && event.action == android.view.KeyEvent.ACTION_DOWN
        }
        dialog.setOnDismissListener { leaveDialogShowing = false }
        DialogKeeper.track(this, dialog, "main.askUnsavedEdit") { act -> (act as? MainActivity)?.askUnsavedEdit() }
        // 三颗按钮（放弃 / 继续编辑 / 保存）并排要靠右紧凑，卡片按 84% 才排得下一行
        dialog.fitCard(this, 0.84f)
        dialog.show()
        dialog?.apply { applyPillButtonStyle() }
    }

    /**
     * 主页这个「保存」：草稿图搬进正式目录，整条按键（含映射操作、振动设置）写进配置，
     * 然后刷新列表与浮层。等同于回到编辑页点保存，只是省了跑一趟。
     */
    private fun commitPendingEdit(draft: KeyItem) {
        EditDraft.commitImages(filesDir, draft)
        store.upsert(draft)
        PendingEdit.clear()
        EditDraft.clear()
        leaveDialogShowing = false
        currentGroup = draft.groupIndex.coerceIn(0, (groupNames.size - 1).coerceAtLeast(0))
        store.activeGroup = currentGroup
        renderGroupChips()
        renderList()
        runCatching { OverlayService.reload() }
        Toasts.show(this, I18n.t("已保存"))
    }

    /** 打开设置页（原来侧边栏的角色）：翻到第 2 页，并保证从顶部开始看 */
    private fun openDrawer() {
        pager.setPage(1, true)
        settingsScroll.scrollTo(0, 0)
        // 布局没走完时 scrollTo 会被忽略，等一帧后再来一次
        settingsScroll.post { settingsScroll.scrollTo(0, 0) }
    }

    private fun closeDrawer() {
        pager.setPage(0, true)
    }

    /** 底部两个按钮 / 页号变化时同步选中态 */
    private fun applyTabSelection(index: Int) {
        // 底栏颜色跟主题实时算出来的墨色走（资源里的 #12314F 是写死的，换主题就不会变）
        val on = com.keyskin.app.data.Palette.ink(this)
        val off = com.keyskin.app.data.Palette.inkHint(this)
        val homeOn = index == 0
        // 选中用实心图标，未选中用空心线稿
        ivTabHome.setImageResource(if (homeOn) R.drawable.ic_tab_home_filled else R.drawable.ic_tab_home)
        ivTabSettings.setImageResource(
            if (homeOn) R.drawable.ic_tab_settings else R.drawable.ic_tab_settings_filled
        )
        // 用 imageTintList 而不是 colorFilter：刷色逻辑只认 tintList，用 filter 的话
        // 换主题后这两颗图标会停在上一套颜色
        ivTabHome.imageTintList = android.content.res.ColorStateList.valueOf(if (homeOn) on else off)
        tvTabHome.setTextColor(if (homeOn) on else off)
        ivTabSettings.imageTintList = android.content.res.ColorStateList.valueOf(if (homeOn) off else on)
        tvTabSettings.setTextColor(if (homeOn) off else on)
        // 选中的那颗图标后面垫一块淡色胶囊，另一颗保持无底
        ivTabHome.background = if (homeOn) com.keyskin.app.ui.AccentDrawables.tabPill(this) else null
        ivTabSettings.background = if (!homeOn) com.keyskin.app.ui.AccentDrawables.tabPill(this) else null
        // 切到主页 / 设置页后立刻按当前配色补刷一遍：
        // 那一页的内容可能是在上一轮刷色之后才填充的，别等下一次全局布局
        window?.decorView?.post {
            runCatching { com.keyskin.app.ui.AccentTint.apply(this, window.decorView) }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            }
        }
    }

    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode != SHIZUKU_REQUEST_CODE) return@OnRequestPermissionResultListener
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                enableShizukuMode()
            } else {
                Toasts.show(this, I18n.t("没有拿到 Shizuku 权限"), true)
            }
        }

    private fun startOverlay() {
        // 已经在跑就只提示，不做任何隐藏/暂停动作
        if (OverlayService.stateText() == OverlayService.STATE_RUNNING) {
            Toasts.show(this, I18n.t("服务已在运行，无需重复启动"))
            return
        }
        // 连点保护：一次切换没落地之前不接第二次，避免并发拉起/恢复服务
        if (switchingRunState) return
        switchingRunState = true

        // 服务正暂停着的时候，点“启动服务”等于恢复。
        // 恢复也要走同一套检查：暂停期间可能把无障碍/工作模式关掉了
        val resuming = isServicePaused()

        // 权限检查要读 Settings、还要 through Shizuku 走一次 binder，
        // 放在主线程会让按钮动画僵住（暂停→运行这条最明显），这里丢到后台算，算完再回主线程处理
        Thread {
            val snap = precheckSnapshot()
            runOnUiThread {
                switchingRunState = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                checkBeforeRun(snap) { if (resuming) resumeService() else reallyStartService() }
            }
        }.start()
    }

    /** 启动前检查用的一组结果：在后台线程里算好，主线程只负责弹窗/继续 */
    private data class RunPrecheck(
        val overlayOk: Boolean,
        val a11yOk: Boolean,
        val modeOk: Boolean,
        val modeSwitchOn: Boolean,
    )

    /** 这一步只读状态，不碰 UI，可以放心在后台线程跑 */
    private fun precheckSnapshot(): RunPrecheck = RunPrecheck(
        overlayOk = Settings.canDrawOverlays(this),
        a11yOk = isA11yEnabled(),
        modeOk = isModeUsable(),
        modeSwitchOn = hasAnyMode(),
    )

    /** 开始运行前（首次启动和从暂停恢复）共用的一份检查 */
    private fun checkBeforeRun(snap: RunPrecheck, onPass: () -> Unit) {
        val overlayOk = snap.overlayOk
        val a11yOk = snap.a11yOk
        val modeOk = snap.modeOk
        val modeSwitchOn = snap.modeSwitchOn
        // 顺手把权限探测结果缓存下来，按钮上色就不用再做同步检测
        cachedOverlayOk = overlayOk
        cachedA11yOk = a11yOk
        cachedModeOk = modeOk
        // 补齐了就忘掉“忽略过”，下次再关掉还会照常提醒
        if (a11yOk) a11yWarnIgnored = false
        if (modeOk) modeWarnIgnored = false
        when {
            // 1) 三项全缺：直接失败，不启动
            !overlayOk && !a11yOk && !modeOk ->
                showStartBlocked(I18n.t("启动失败"), I18n.t("没有权限"))
            // 2) 缺悬浮窗：画不出键，失败不启动（无障碍有没有都一样拦）
            !overlayOk ->
                showStartBlocked(I18n.t("启动失败，没有权限"), I18n.t("未授予悬浮窗权限，将无法在屏幕上显示任何按键"))
            // 3) 无障碍和工作模式同时缺：合成一个窗，两条后果一次说清（只提醒一次）
            !a11yOk && !modeOk && (!a11yWarnIgnored || !modeWarnIgnored) ->
                showStartWarning(
                    if (modeSwitchOn) I18n.t("警告，未检测到无障碍权限，且工作模式不可用")
                    else I18n.t("警告，未检测到无障碍权限，且未选择工作模式"),
                    I18n.t("竖屏时自动暂停与打字时自动暂停功能将不会生效；") +
                        (if (modeSwitchOn) unusableModeText() else I18n.t("将无法使用任何映射功能")),
                ) {
                    a11yWarnIgnored = true
                    modeWarnIgnored = true
                    onPass.invoke()
                }
            // 4) 只缺无障碍：警告，可忽略继续（进入受限运行）；本进程内忽略过一次就不再重复弹
            !a11yOk && !a11yWarnIgnored ->
                showStartWarning(I18n.t("警告，未检测到无障碍权限"), I18n.t("竖屏时自动暂停与打字时自动暂停功能将不会生效")) {
                    a11yWarnIgnored = true
                    onPass.invoke()
                }
            // 5) 没选工作模式：同样只提醒一次
            !modeOk && !modeSwitchOn && !modeWarnIgnored ->
                showStartWarning(I18n.t("警告，未选择工作模式"), I18n.t("将无法使用任何映射功能")) {
                    modeWarnIgnored = true
                    onPass.invoke()
                }
            // 6) 开关开着但实际用不了（典型：Shizuku 退出后没连回来）
            !modeOk && modeSwitchOn && !modeWarnIgnored ->
                showStartWarning(I18n.t("警告，工作模式不可用"), unusableModeText()) {
                    modeWarnIgnored = true
                    onPass.invoke()
                }
            else -> onPass.invoke()
        }
    }

    /** 从暂停状态恢复 */
    private fun resumeService() {
        // 用缓存好的权限结果上色，不再现场做一次（Shizuku 那次 binder 很可能是卡顿的来源）
        optimisticServiceVisual(if (cachedA11yOk && cachedModeOk) "running" else "limited")
        Toasts.show(this, I18n.t("已恢复"))
        // 恢复要重新往 WindowManager 里挂浮层和各键的触摸层，同样压到动画之后再做
        listContainer.postDelayed(
            { sendServiceAction(OverlayService.ACTION_RESUME) },
            PRESS_ANIM_MS,
        )
        listContainer.postDelayed({ updateStatus() }, PRESS_ANIM_MS + 260)
        scheduleStatusRefresh()
    }

    /** 照当前权限算出「起来之后」该是哪一种外观：齐全=运行中，缺无障碍/模式=受限运行 */
    private fun runningVisualForCurrentPerms(): String =
        if (!cachedA11yOk || !cachedModeOk) "limited" else "running"

    /** 用户有没有在侧边栏打开某个工作模式（不代表它现在真能用） */
    private fun hasAnyMode(): Boolean = store.useRootMode || store.useShizukuMode

    /**
     * 工作模式是否真的可用：开关开着还不够——
     * Shizuku 得真的连着（进程退了、服务被杀，开关还留在开，但实际不工作）；
     * root 模式得设备真有 root（检测到不可用就不算）。
     */
    private fun isModeUsable(): Boolean {
        if (store.useRootMode && rootAvailable != false) return true
        if (store.useShizukuMode && Shell.shizukuGranted()) return true
        return false
    }

    /** 开着但用不了的工作模式，说清楚是哪一条，给警告窗用 */
    private fun unusableModeText(): String {
        if (store.useShizukuMode && !Shell.shizukuGranted()) {
            return I18n.t("Shizuku 未连接或已停止运行，将无法使用任何映射功能")
        }
        if (store.useRootMode && rootAvailable == false) {
            return I18n.t("当前设备 root 不可用，将无法使用任何映射功能")
        }
        return I18n.t("将无法使用任何映射功能")
    }

    /**
     * 启动提示弹窗：和其它弹窗走同一套实现（系统 AlertDialog 的标题 / 正文 / 按钮栏 +
     * fitCard + applyPillButtonStyle），只保留卡片上那圈强调色描边。
     * 按钮顺序：左「忽略」右「修复」（negative 在左、positive 在右）。
     */
    private fun buildStartDialog(
        title: String,
        message: String,
        accent: Int,
        primaryLabel: String,
        primaryAction: () -> Unit,
        showFix: Boolean = false,
    ): AlertDialog {
        val density = resources.displayMetrics.density
        val paper = resources.getColor(R.color.paper, theme)
        val ink = resources.getColor(R.color.ink, theme)
        // 传进来的是简体 canonical 文案；万一哪天传成已翻译的「無視 / Ignore」也要认得
        val isWarning = primaryLabel == "忽略" || primaryLabel == I18n.t("忽略")

        val dialog = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .apply {
                when {
                    // 警告窗：左「忽略」右「修复」
                    isWarning -> {
                        setPositiveButton(I18n.t("修复"), null)
                        setNegativeButton(I18n.t(primaryLabel), null)
                    }
                    // 启动失败：左「确定」（危险样式）右「修复」（有颜色）
                    showFix -> {
                        setPositiveButton(I18n.t("修复"), null)
                        setNegativeButton(I18n.t(primaryLabel), null)
                    }
                    else -> setPositiveButton(I18n.t(primaryLabel), null)
                }
            }
            .create()

        dialog.fitCard(this)
        // 卡片：纸色底 + 强调色描边（警告窗的黄边原样保留）
        dialog.window?.let { window ->
            window.setBackgroundDrawable(GradientDrawable().apply {
                setColor(paper)
                cornerRadius = 20f * density
                setStroke((1.6f * density).toInt(), accent)
            })
            window.setGravity(android.view.Gravity.CENTER)
        }

        dialog.setOnShowListener {
            dialog.applyPillButtonStyle()
            val btnFix = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            if (isWarning) {
                val btnIgnore = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                // 「忽略」用黄色描边 + 黄字，和卡片那圈黄边同色（warning 的 accent）
                btnIgnore.background = pillRippleBackground(
                    density,
                    android.graphics.Color.TRANSPARENT,
                    accent,
                    (accent and 0x00FFFFFF) or 0x33000000,
                    1.6f,
                )
                btnIgnore.backgroundTintList = null
                btnIgnore.setTextColor(accent)
                // 黄字压在浅色卡片上对比不够：「忽略」两个字加一圈黑描边（系统 Button
                // 没法描边，这里换成一个自带描边绘制的 TextView，尺寸和外观照搬胶囊按钮）
                val panel = btnIgnore.parent as? ViewGroup
                val strokeBtn = com.keyskin.app.ui.StrokeTextView(this).apply {
                    text = btnIgnore.text
                    setTextColor(accent)
                    // 用与文字同色的描边做「加粗」：0.35dp 只让笔画略微变厚，
                    // 不会像黑色描边那样把黄字压暗、也不会糊成一坨
                    strokeColor = accent
                    strokeWidth = 0.25f * density
                    // 尺寸、字号、粗体、内边距全部照抄左边这颗系统按钮（它已经过
                    // applyPillButtonStyle），否则「忽略」会比右边「修复」小一圈、字也小一档
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, btnIgnore.textSize)
                    setTypeface(btnIgnore.typeface)
                    gravity = btnIgnore.gravity
                    setPadding(
                        btnIgnore.paddingLeft, btnIgnore.paddingTop,
                        btnIgnore.paddingRight, btnIgnore.paddingBottom,
                    )
                    minWidth = btnIgnore.minWidth
                    minimumWidth = btnIgnore.minimumWidth
                    minHeight = btnIgnore.minHeight
                    minimumHeight = btnIgnore.minimumHeight
                    background = pillRippleBackground(
                        density,
                        android.graphics.Color.TRANSPARENT,
                        accent,
                        (accent and 0x00FFFFFF) or 0x33000000,
                        1.6f,
                    )
                    isClickable = true
                    // 和按钮一致的按下缩小 Q 弹反馈（背景自带水波纹）
                    attachPressScale(0.93f)
                    setOnClickListener {
                        dialog.dismiss()
                        primaryAction.invoke()
                    }
                }
                if (panel != null) {
                    val idx = panel.indexOfChild(btnIgnore)
                    val lp = btnIgnore.layoutParams
                    panel.removeViewAt(idx)
                    panel.addView(strokeBtn, idx, lp)
                }
                btnFix.setOnClickListener {
                    dialog.dismiss()
                    openDrawer()
                }
            } else if (showFix) {
                // 左「确定」：跟「删除这个按键」里那颗删除按钮完全对齐——
                // 框 1.6dp，字用同色 0.25dp 外扩当轻微加粗（App 内危险按钮的统一档）
                val btnOk = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                btnOk.background = pillRippleBackground(
                    density,
                    android.graphics.Color.TRANSPARENT,
                    accent,
                    0x33FFFFFF,
                    1.6f,
                )
                btnOk.backgroundTintList = null
                btnOk.setTextColor(accent)
                btnOk.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.NORMAL)
                btnOk.paint.isFakeBoldText = false
                btnOk.setShadowLayer(0.25f * density, 0f, 0f, accent)
                btnOk.setOnClickListener {
                    dialog.dismiss()
                    primaryAction.invoke()
                }
                // 右「修复」：有颜色的主按钮，直接跳侧边栏把权限补上
                btnFix.setOnClickListener {
                    dialog.dismiss()
                    openDrawer()
                }
            } else {
                // 启动失败只有一颗「确定」：不要主色填充，只留强调色描边 + 正文色字
                btnFix.background = pillRippleBackground(
                    density,
                    android.graphics.Color.TRANSPARENT,
                    accent,
                    0x33FFFFFF,
                )
                btnFix.backgroundTintList = null
                btnFix.setTextColor(ink)
                btnFix.setOnClickListener {
                    dialog.dismiss()
                    primaryAction.invoke()
                }
            }
        }
        return dialog
    }

    /**
     * 拦下启动的弹窗：「确定」只关窗、绝不启动，「修复」跳侧边栏就地补权限。
     * 这里不能把启动流程（onPass）接到「确定」上——之前那样接，按了确定照样去拉起服务，
     * 权限全缺时服务起不来，按钮会先被画成「受限运行」再退回「启动服务」，看起来就是闪一下。
     */
    private fun showStartBlocked(title: String, message: String) {
        clearOptimisticVisual()
        // 启动失败：右「修复」（有颜色，跳侧边栏补权限）、左「确定」（红框红字的危险样式）
        val dialog = buildStartDialog(
            title,
            message,
            RED,
            "确定",
            primaryAction = { clearOptimisticVisual() },
            showFix = true,
        )
        // 这个窗是「拦住启动」的提示，转屏丢了用户就看不到失败原因，必须能重建
        DialogKeeper.track(this, dialog, "main.startBlocked") { act ->
            (act as? MainActivity)?.showStartBlocked(title, message)
        }
        dialog.show()
    }

    /** 不拦启动的警告窗：「忽略」继续启动（状态记为受限），「修复」跳侧边栏 */
    private fun showStartWarning(title: String, message: String, onPass: () -> Unit) {
        clearOptimisticVisual()
        val dialog = buildStartDialog(title, message, AMBER, "忽略", onPass)
        DialogKeeper.track(this, dialog, "main.startWarning") { act ->
            (act as? MainActivity)?.showStartWarning(title, message, onPass)
        }
        dialog.show()
    }

    /** 真正把服务拉起来 */
    private fun reallyStartService() {
        val portrait = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        // 指令发出去之前就先把按钮画成目标状态：服务真正起来要几十毫秒，等它回话按钮会慢半拍
        optimisticServiceVisual(if (portrait && store.pauseInPortrait) "paused" else runningVisualForCurrentPerms())
        when {
            store.pauseInPortrait && portrait ->
                Toasts.show(this, I18n.t("已开启竖屏时暂停服务，横屏会自动恢复"), true)
            store.hideInApp ->
                Toasts.show(this, I18n.t("已启动服务，回到桌面才显示按键"), true)
            else -> Toasts.show(this, I18n.t("已启动服务"))
        }
        val intent = Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_SHOW)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        // 服务是异步起来的，stateText() 要等它真跑起来才变；这里连刷几帧，
        // 免得点完「启动服务」后按钮还停在旧状态，得再点一次暂停才刷新
        scheduleStatusRefresh()
    }

    /** 服务启动/恢复后连续刷新几次状态，直到真的变成「运行中」为止 */
    private fun scheduleStatusRefresh(times: Int = 12, stepMs: Long = 150) {
        val handler = android.os.Handler(mainLooper)
        var remaining = times
        val task = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                updateStatus()
                remaining -= 1
                if (remaining > 0 && OverlayService.stateText() != OverlayService.STATE_RUNNING) {
                    handler.postDelayed(this, stepMs)
                }
            }
        }
        handler.post(task)
    }

    /** 服务当前是不是暂停着（用来决定那个按钮显示“暂停”还是“恢复”） */
    private fun isServicePaused(): Boolean = OverlayService.stateText() == OverlayService.STATE_PAUSED

    /** 按压缩放动画的时长：重量级的动作（撤 / 挂 WindowManager 窗口）等它播完再发 */
    private val PRESS_ANIM_MS = 140L

    private fun updateStatus() {
        refreshServiceButton()
        updateModeButtons()
    }

    /** 上一次主按钮的视觉状态（用来判断“真的换状态了”才播动画） */
    private var lastServiceVisual: String? = null

    private var startBtnPill: android.graphics.drawable.GradientDrawable? = null
    private var pillFill = 0
    private var pillBorder = 0

    /** 点击后先按预期状态上色，不等服务回状态（避免动画慢半拍） */
    private var pendingVisual: String? = null
    private var pendingUntil = 0L

    /**
     * 点了按钮就立刻按“将要变成的状态”上色并播动画，随后由状态巡检校正。
     * 服务真正切换要几十毫秒，先画出来才跟手。
     */
    private fun optimisticServiceVisual(visual: String) {
        pendingVisual = visual
        pendingUntil = android.os.SystemClock.uptimeMillis() + 900
        applyServiceVisual(visual)
    }

    /** 服务状态直接长在主按钮上：未启动=原样式，运行中=绿底，暂停中=黄底 */
    private fun refreshServiceButton() {
        val now = android.os.SystemClock.uptimeMillis()
        val pending = pendingVisual
        if (pending != null && now < pendingUntil) {
            applyServiceVisual(pending)
            return
        }
        pendingVisual = null
        applyServiceVisual(currentServiceVisual())
    }

    /** 权限可用性的上一次结果：给「按下立刻上色」用，避免点击后还要现场做一次慢检测 */
    private var cachedOverlayOk = true
    private var cachedA11yOk = true
    private var cachedModeOk = true

    /** 状态切换正在进行（权限检查跑在后台），这段时间不接第二次点击 */
    private var switchingRunState = false

    /** 按服务状态 + 缓存里的权限现状算出该显示哪一种外观（不在主线程做同步检测） */
    private fun currentServiceVisual(): String = when (OverlayService.stateText()) {
        OverlayService.STATE_RUNNING -> if (!cachedA11yOk || !cachedModeOk) "limited" else "running"
        OverlayService.STATE_PAUSED -> "paused"
        else -> "idle"
    }

    /** 检查没通过（弹窗拦住 / 用户取消）：把提前画上的状态撤掉，回到真实状态 */
    private fun clearOptimisticVisual() {
        pendingVisual = null
        pendingUntil = 0L
        refreshServiceButton()
    }

    private fun applyServiceVisual(visual: String) {
        val btn = findViewById<Button>(R.id.btnStartService) ?: return
        val defaultText = startBtnDefaultText
        var fill = 0
        var border = 0
        // 运行中 / 受限运行用白字白图标；已暂停的黄底上用墨色字，黄底白字会发飘
        val onFill = 0xFFFFFFFF.toInt()
        val onPaused = 0xFF1B1A17.toInt()
        // 实心态（绿 / 黄 / 橄榄）上的字与图标颜色是写死的，跟设置页那几颗状态胶囊一样：
        // 打免刷标记，全局刷色遍历到这颗按钮时不再把低饱和的深字按亮度就近归到当前墨色档，
        // 否则暂停态的墨色字会先黑、约一秒后被刷成偏灰的墨色。未启动态走主题墨色，不打标记。
        val tintLocked = visual != "idle"
        // 极限紧凑顶栏（分屏）横向太紧：只写状态本身，去掉「点击暂停 / 点击恢复」那半句
        val shortLabel = headerCompact
        when (visual) {
            "limited" -> {
                fill = 0xFF999933.toInt(); border = 0xFF6F6F26.toInt()
                btn.text = com.keyskin.app.data.I18n.t(
                    if (shortLabel) "受限运行中" else "受限运行 · 点击暂停"
                )
                paintFilledPill(btn, fill, border)
                btn.setTextColor(onFill)
                setStartIcon(R.drawable.ic_run_circle_check, onFill)
            }
            "running" -> {
                fill = 0xFF2E7D32.toInt(); border = 0xFF1E5423.toInt()
                btn.text = com.keyskin.app.data.I18n.t(
                    if (shortLabel) "运行中" else "运行中 · 点击暂停"
                )
                paintFilledPill(btn, fill, border)
                btn.setTextColor(0xFFFFFFFF.toInt())
                setStartIcon(R.drawable.ic_run_check, 0xFFFFFFFF.toInt())
            }
            "paused" -> {
                fill = AMBER; border = 0xFFB07F2C.toInt()
                btn.text = com.keyskin.app.data.I18n.t(
                    if (shortLabel) "暂停中" else "已暂停 · 点击恢复"
                )
                paintFilledPill(btn, fill, border)
                btn.setTextColor(onPaused)
                setStartIcon(R.drawable.ic_run_pause, onPaused)
            }
            else -> {
                btn.text = com.keyskin.app.data.I18n.t("启动服务")
                setStartIcon(R.drawable.ic_run_play, defaultText?.defaultColor ?: 0xFF12314F.toInt())
                btn.backgroundTintList = null
                btn.background = com.keyskin.app.ui.AccentDrawables.primaryPill(this)
                startBtnPill = null
                pillFill = 0
                pillBorder = 0
                btn.setTextColor(defaultText)
            }
        }
        btn.setTag(com.keyskin.app.R.id.tag_no_tint, if (tintLocked) true else null)
        lastServiceVisual = visual
    }

    /**
     * 实心胶囊按钮的换色：底色 + 一圈比底色深一档的描边。
     * 不用 backgroundTintList，因为它会把描边一起染成底色，边框就看不见了。
     */
    /** 胶囊容器里的尾图标（root 不可用那颗的 ×）：传 null 就隐藏 */
    private fun setTrailingIcon(pill: View, resId: Int?, tint: Int) {
        val icon = pillIcon(pill) ?: return
        if (resId == null) {
            icon.visibility = View.GONE
            return
        }
        icon.setImageResource(resId)
        icon.setColorFilter(tint)
        icon.visibility = View.VISIBLE
    }

    /** 主按钮左侧的小图标：文字前一颗，按状态换图形与着色 */
    private fun setStartIcon(resId: Int?, tint: Int) {
        val btn = findViewById<Button>(R.id.btnStartService) ?: return
        if (resId == null) {
            btn.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0)
            btn.compoundDrawablePadding = 0
            return
        }
        val d = resources.getDrawable(resId, theme).mutate()
        d.setTint(tint)
        val pad = (6 * resources.displayMetrics.density).toInt()
        btn.setCompoundDrawablesRelativeWithIntrinsicBounds(d, null, null, null)
        btn.compoundDrawablePadding = pad
    }

    private fun paintFilledPill(btn: Button, fill: Int, border: Int) {
        val d = resources.displayMetrics.density
        btn.backgroundTintList = null
        val drawable = startBtnPill ?: android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = 100f * d
            btn.background = this
            startBtnPill = this
            pillFill = fill
            pillBorder = border
        }
        drawable.setColor(fill)
        drawable.setStroke((1.4f * d).toInt(), border)
        pillFill = fill
        pillBorder = border
    }

    /**
     * 点「关闭并退出」时的收尾：
     * 1) 两个工作模式开关都写回关闭（下次打开就是关的）
     * 2) 把本 App 的无障碍服务从系统已启用列表里摘掉，摘完读回来校验，
     *    还没摘干净就直接强关（enabled_accessibility_services 清空 + accessibility_enabled 0）
     * 命令通道不看工作模式开关，只要设备上有 su 或已授权的 Shizuku 就用。
     */
    private fun shutdownOnQuit() {
        runCatching {
            store.useRootMode = false
            store.useShizukuMode = false
            Shell.sync(this)
        }
        disableOwnA11y()
    }

    private fun disableOwnA11y() {
        val removeCmd = "cur=\$(settings get secure enabled_accessibility_services); " +
            "rest=\$(echo \"\$cur\" | tr ':' '\\n' | grep -v 'keyskin'); " +
            "new=\$(echo \"\$rest\" | tr '\\n' ':' | sed 's/:\$//'); " +
            "settings put secure enabled_accessibility_services \"\$new\"; " +
            "if [ -z \"\$new\" ]; then settings put secure accessibility_enabled 0; fi; " +
            "settings get secure enabled_accessibility_services"
        val after = runCatching { Shell.runPrivilegedOutput(removeCmd) }.getOrNull()
        if (after != null && after.contains("keyskin")) {
            // 没摘干净（有些系统会把服务重新写回列表），直接强关
            runCatching {
                Shell.runPrivileged(
                    "settings put secure enabled_accessibility_services ''; settings put secure accessibility_enabled 0",
                )
            }
        }
    }

    /**
     * 无障碍服务在系统里的组件名。
     *
     * 不能用「$packageName/.overlay.TypingWatcherService」这种短形式：短形式里的类名是相对
     * applicationId 拼的，调试版 applicationId 带 .debug 后缀 → 会被拼成
     * com.keyskin.app.debug.overlay.TypingWatcherService，而类真实全名是
     * com.keyskin.app.overlay.TypingWatcherService，系统解析不到就直接不启用（表现就是
     * “Shizuku / root 一键开启没反应”）。用 ComponentName 拿到的是包名 + 真实类名，两种版本都对。
     */
    private fun a11yComponent(): String =
        ComponentName(this, TypingWatcherService::class.java).flattenToString()

    /** 无障碍服务到底开了没有：既看服务是否连上，也看系统里的已启用列表 */
    private fun isA11yEnabled(): Boolean {
        if (TypingState.serviceConnected) return true
        val enabled = runCatching {
            Settings.Secure.getString(contentResolver, "enabled_accessibility_services")
        }.getOrNull() ?: return false
        val comp = a11yComponent()
        // 老版本（release 包）写进去的是短形式，这里一并认，免得升级后显示成「没开」
        val legacy = "$packageName/.overlay.TypingWatcherService"
        return enabled.split(':').any {
            val c = it.trim()
            c == comp || c == legacy
        }
    }

    /** 导入方式：追加（并入现有） / 覆盖（清掉现有再导入，会先自动备份） */
    private fun pickImportFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/octet-stream"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { openBackup.launch(intent) }
            .onFailure { Toasts.show(this, I18n.t("没有找到可用的文件管理器")) }
    }

    /** 内置配置：卡片里一行一个，点了再问追加/覆盖 */
    private fun showBuiltInPresets() {
        val presets = BackupManager.loadPresets(this)
        if (presets.isEmpty()) {
            val cardDlg3 = com.keyskin.app.ui.AccentDialog.Builder(this)
                .setTitle(I18n.t("内置配置"))
                .setMessage(I18n.t("当前版本还没有内置配置。"))
                .setPositiveButton(I18n.t("知道了"), null)
                .create()
            DialogKeeper.track(this, cardDlg3, "main.presetsEmpty") { act -> (act as? MainActivity)?.showBuiltInPresets() }
            cardDlg3.fitCard(this)
            cardDlg3.show()
            cardDlg3?.apply { applyPillButtonStyle() }
            return
        }
        val names = presets.map { it.name }.toTypedArray()
        // 和语言弹窗一套做法：单选框先选、按「确定」才真的开始导入
        var pending = 0
        val cardDlg4 = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("内置配置"))
            .setSingleChoiceItems(names, 0) { _, which -> pending = which }
            .setNegativeButton(I18n.t("取消"), null)
            .setPositiveButton(R.string.confirm) { _, _ ->
                val preset = presets[pending]
                askImportPlace(I18n.t("内置配置「{0}」：", preset.name)) { place -> doImportPreset(preset, place) }
            }
            .create()
        DialogKeeper.track(this, cardDlg4, "main.presets") { act -> (act as? MainActivity)?.showBuiltInPresets() }
        cardDlg4.fitCard(this)
        cardDlg4.show()
        cardDlg4?.apply { applyPillButtonStyle() }
    }

    private fun doImportPreset(preset: BackupManager.Preset, place: BackupManager.ImportPlace) {
        hideUndoBar()
        Toasts.show(this, I18n.t("正在导入…"))
        val target = currentGroup
        Thread {
            val result = BackupManager.importFromAsset(this, preset.assetPath, place, target)
            runOnUiThread { applyImportResult(result) }
        }.start()
    }

    private fun askImportPlace(uri: android.net.Uri) {
        askImportPlace("") { place -> doImport(uri, place) }
    }

    /** 导入落点：并进当前分组，还是照包里的分组新建（不再有追加 / 覆盖） */
    private fun askImportPlace(prefix: String, onPlace: (BackupManager.ImportPlace) -> Unit) {
        // 和语言、内置配置那两个弹窗一套做法：单选圈先选，按「确定」才真的开始导入
        var pending = 0
        val places = arrayOf(I18n.t("导入到当前分组"), I18n.t("新建分组"))
        val cardDlg16 = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(if (prefix.isEmpty()) I18n.t("怎么导入？") else I18n.t("{0}怎么导入？", prefix))
            .setSingleChoiceItems(places, 0) { _, which -> pending = which }
            .setNegativeButton(I18n.t("取消"), null)
            .setPositiveButton(R.string.confirm) { _, _ ->
                onPlace(
                    if (pending == 0) BackupManager.ImportPlace.CURRENT_GROUP
                    else BackupManager.ImportPlace.NEW_GROUP,
                )
            }
            .create()
        DialogKeeper.track(this, cardDlg16, "main.importPlace") { act ->
            (act as? MainActivity)?.askImportPlace(prefix) { }
        }
        cardDlg16.fitCard(this)
        cardDlg16.show()
        cardDlg16?.apply { applyPillButtonStyle() }
    }

    private fun doImport(uri: android.net.Uri, place: BackupManager.ImportPlace) {
        hideUndoBar()
        Toasts.show(this, I18n.t("正在导入…"))
        // 落到当前选中的那一组，而不是包里默认的第一组
        val target = currentGroup
        Thread {
            val result = BackupManager.import(this, uri, place, target)
            runOnUiThread { applyImportResult(result) }
        }.start()
    }

    /** 导入结果统一收尾：刷新分组 / 列表 / 浮层，成功就挂一条可撤销的提示条 */
    private fun applyImportResult(result: BackupManager.Result) {
        if (!result.ok || result.undo == null) {
            Toasts.show(this, result.message, true)
            return
        }
        OverlayService.reload()
        updateStatus()
        groupNames = store.groupNames()
        currentGroup = store.activeGroup.coerceIn(0, (groupNames.size - 1).coerceAtLeast(0))
        renderGroupChips()
        renderList()
        showImportUndoBar(result.undo)
    }

    // ---------------- 导入撤销条 ----------------

    private var undoBar: android.view.View? = null
    private var pendingUndo: BackupManager.Undo? = null
    private val undoHandler = Handler(Looper.getMainLooper())
    private val undoHideRunnable = Runnable { hideUndoBar() }

    /** 导入成功后底部浮一条提示，5 秒内可以点「撤销」整份回滚 */
    private fun showImportUndoBar(undo: BackupManager.Undo) {
        hideUndoBar()
        val rootView = findViewById<android.view.ViewGroup>(android.R.id.content) ?: return
        val density = resources.displayMetrics.density
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding((16 * density).toInt(), (12 * density).toInt(), (8 * density).toInt(), (12 * density).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 14f * density
                setColor(0xF020242B.toInt())
            }
            elevation = 8f * density
            alpha = 0f
        }
        bar.addView(TextView(this).apply {
            text = I18n.t("已导入 {0} 个按键", undo.addedUids.size)
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        bar.addView(TextView(this).apply {
            text = I18n.t("撤销")
            setTextColor(0xFFFF5252.toInt())
            textSize = 14f
            isClickable = true
            setPadding((14 * density).toInt(), (6 * density).toInt(), (14 * density).toInt(), (6 * density).toInt())
            setOnClickListener { pendingUndo?.let { doUndoImport(it) } }
        })
        val lp = android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            gravity = android.view.Gravity.BOTTOM
            leftMargin = (16 * density).toInt()
            rightMargin = (16 * density).toInt()
            bottomMargin = (24 * density).toInt()
        }
        rootView.addView(bar, lp)
        pendingUndo = undo
        undoBar = bar
        bar.animate().alpha(1f).setDuration(180).start()
        undoHandler.postDelayed(undoHideRunnable, 5000)
    }

    private fun hideUndoBar() {
        undoHandler.removeCallbacks(undoHideRunnable)
        pendingUndo = null
        val bar = undoBar ?: return
        undoBar = null
        bar.animate().alpha(0f).setDuration(160).withEndAction {
            (bar.parent as? android.view.ViewGroup)?.removeView(bar)
        }.start()
    }

    /** 撤销这次导入：新加的按键与图片删掉，分组名、生效组回到导入前 */
    private fun doUndoImport(undo: BackupManager.Undo) {
        hideUndoBar()
        val removed = undo.addedUids.toSet()
        store.saveItems(store.loadItems().filter { it.uid !in removed }.toMutableList())
        undo.addedImages.forEach { path -> runCatching { java.io.File(path).delete() } }
        groupNames = undo.groupNames.toMutableList()
        store.saveGroupNames(groupNames)
        if (undo.groupEnabled.isNotEmpty()) {
            store.saveEnabledGroups(undo.groupEnabled.toBooleanArray())
        }
        currentGroup = undo.activeGroup.coerceIn(0, (groupNames.size - 1).coerceAtLeast(0))
        store.activeGroup = currentGroup
        renderGroupChips()
        renderList()
        runCatching { OverlayService.reload() }
        Toasts.show(this, I18n.t("已撤销导入"))
    }

    /**
     * 用当前高权限通道（root / Shizuku）直接改系统设置把无障碍服务打开。
     * 先把云键服务追加进 enabled_accessibility_services（已存在就不重复追加），再打开总开关。
     * 两秒后复查，还是没开就落回系统设置页，保证一定能手动开启。
     */
    private fun enableA11yAutomatically() {
        val component = a11yComponent()
        Thread {
            Shell.sync(this)
            val script = "cur=\$(settings get secure enabled_accessibility_services); " +
                "case \"\$cur\" in *$component*) ;; " +
                "*) settings put secure enabled_accessibility_services \"\${cur}\${cur:+:}$component\" ;; esac; " +
                "settings put secure accessibility_enabled 1"
            runCatching { Shell.run(script) }
            Thread.sleep(2000)
            runOnUiThread {
                updateStatus()
                if (isA11yEnabled()) {
                    Toasts.show(this, I18n.t("无障碍已自动开启"))
                } else {
                    Toasts.show(this, I18n.t("自动开启没成功，去系统设置里手动打开"), true)
                    runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                }
            }
        }.apply { name = "keyskin-a11y-on" }.start()
    }

    /** 确保“打字暂停”的无障碍服务已经开起来（先尝试用 root 自动开，失败再引导手动开） */
    private fun ensureTypingWatcher() {
        if (TypingState.serviceConnected) return
        val component = a11yComponent()
        Thread {
            Shell.sync(this)
            if (Shell.activeMode().isNotEmpty()) {
                val script = "cur=\$(settings get secure enabled_accessibility_services); " +
                    "case \"\$cur\" in *$component*) ;; " +
                    "*) settings put secure enabled_accessibility_services \"\${cur}\${cur:+:}$component\" ;; esac; " +
                    "settings put secure accessibility_enabled 1"
                runCatching { Shell.run(script) }
            }
            // 给系统一点时间把服务拉起来
            Thread.sleep(2000)
            runOnUiThread {
                updateStatus()
            }
        }.apply { name = "keyskin-a11y" }.start()
    }

    /** 正在检测 root，避免自动检测和手动点重复跑 */
    private var rootChecking = false

    // 颜色一律读色板：夜间模式有自己一套值，硬编码就永远不跟着变
    private val RED get() = getColor(R.color.danger)
    private val GREEN get() = getColor(R.color.success)
    private val AMBER get() = getColor(R.color.warn)

    /** root 是否可用；null = 还没检测完 */
    private var rootAvailable: Boolean? = null

    /**
     * 侧边栏那四颗权限/模式按钮：文字带真实状态，颜色用同一套语义：
     * 已授予=绿、没授予=红（悬浮窗）/黄（无障碍）、root 不可用=红、root 开=绿、Shizuku 已连接且开着=绿。
     * 主页原本那几行状态文字已经全部删掉，状态只在这里看。
     */
    private fun updateModeButtons() {
        val overlayPill = findViewById<View>(R.id.btnOverlayPermission)
        if (overlayPill != null) {
            val granted = Settings.canDrawOverlays(this)
            if (granted) {
                applyPillState(overlayPill, I18n.t("悬浮窗：已授予"), GREEN)
            } else {
                // 跟「root 不可用」完全同源：seal 底 + seal_border 描边 + on_seal 字 + × 图标，
                // 浅色/深色都跟着主题色走，不再用另一套红色
                val seal = getColor(R.color.seal)
                val onSeal = getColor(R.color.on_seal)
                applyPillState(
                    overlayPill,
                    I18n.t("悬浮窗：未授予"),
                    seal,
                    onSeal,
                    getColor(R.color.seal_border),
                    R.drawable.ic_close_x,
                    onSeal,
                )
            }
        }
        val a11yPill = findViewById<View>(R.id.btnA11yPermission)
        if (a11yPill != null) {
            val enabled = isA11yEnabled()
            // 无障碍是可选的辅助通道，没开只提醒（黄），不算错误
            applyPillState(
                a11yPill,
                if (enabled) I18n.t("无障碍：已开启") else I18n.t("无障碍：未开启"),
                if (enabled) GREEN else AMBER,
                if (enabled) null else 0xFF1B1A17.toInt(),
            )
        }
        val rootPill = findViewById<View>(R.id.btnRootMode)
        if (rootPill != null) {
            when {
                rootAvailable == false -> {
                    // 跟主页、底栏那两颗删除按钮完全同源：seal 底 + seal_border 描边 + on_seal 字
                    val seal = getColor(R.color.seal)
                    val onSeal = getColor(R.color.on_seal)
                    applyPillState(rootPill, I18n.t("root 不可用"), seal, onSeal, getColor(R.color.seal_border), R.drawable.ic_close_x, onSeal)
                }
                store.useRootMode -> applyPillState(rootPill, I18n.t("root 模式：开"), GREEN, trailingIcon = 0)
                else -> applyPillState(rootPill, I18n.t("root 模式：关"), null, trailingIcon = 0)
            }
        }
        val shizukuPill = findViewById<View>(R.id.btnShizukuMode)
        if (shizukuPill != null) {
            val connected = Shell.shizukuGranted()
            val installed = Shell.shizukuInstalled(this)
            val text = when {
                !installed -> I18n.t("Shizuku 未安装")
                store.useShizukuMode -> I18n.t("Shizuku 模式：开")
                else -> I18n.t("Shizuku 模式：关")
            }
            val onGreen = installed && store.useShizukuMode && connected
            applyPillState(shizukuPill, text, if (onGreen) GREEN else null)
        }
        // 四颗胶囊改成跟「导出 / 导入配置包」同一套容器：高度写死 @dimen/settings_row_btn_height
        // （竖屏 38dp、横屏 36dp），宽度按 weight 均分，文字装不下就缩字号、再不行折两行，
        // 容器尺寸永远不变——不会因为折行把整块卡片顶高，也不会出现第二行被切掉
        val pills = listOfNotNull(overlayPill, a11yPill, rootPill, shizukuPill)
        pills.forEach { fitPillLabel(it, PILL_TEXT_SP) }
    }

    /** 胶囊容器里那一颗真正显示文字的 TextView */
    private fun pillLabel(pill: View): TextView? {
        val group = pill as? ViewGroup ?: return null
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child is TextView) return child
        }
        return null
    }

    /** 胶囊容器里的图标（只有「root 不可用」那颗有 ×） */
    private fun pillIcon(pill: View): ImageView? {
        val group = pill as? ViewGroup ?: return null
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child is ImageView) return child
        }
        return null
    }

    /**
     * 胶囊标签排版：和「导出 / 导入配置包」同一套算法。
     * 容器高度固定，文字从基线 13sp 开始试单行，放不下就 0.5sp 一档往下缩到 10.5sp；
     * 还放不下就折两行，再从 13sp 缩到 10sp，保证两行各自都放得下。
     * 字号只往下走、容器尺寸不动，所以一行/两行并排时四颗胶囊永远一样大。
     */
    private fun fitPillLabel(pill: View, baseSp: Float) {
        val label = pillLabel(pill) ?: return
        val icon = pillIcon(pill)
        val metrics = resources.displayMetrics
        fun fit(width: Int) {
            if (width <= 0) return
            val iconSpace = if (icon != null && icon.visibility == View.VISIBLE) {
                (16f * metrics.density) + (6f * metrics.density)
            } else {
                0f
            }
            val avail = width - pill.paddingLeft - pill.paddingRight - iconSpace - (4f * metrics.density)
            if (avail <= 0f) return
            val text = label.text?.toString().orEmpty()
            // 「宽度 + 文案 + 基线字号 + 图标占位」四样都没变就不再重算，避免反复触发布局
            val key = "$width|$text|$baseSp|$iconSpace"
            if (label.tag == key) return
            label.tag = key
            label.gravity = android.view.Gravity.CENTER
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, baseSp)
            label.isSingleLine = true
            label.maxLines = 1
            val tp = android.text.TextPaint(label.paint)
            var sp = baseSp
            while (sp > 10.5f && tp.measureText(text) > avail) {
                sp -= 0.5f
                label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp)
                tp.textSize = label.textSize
            }
            if (tp.measureText(text) > avail) {
                label.isSingleLine = false
                label.maxLines = 2
                var sp2 = minOf(13f, baseSp)
                label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp2)
                tp.textSize = label.textSize
                while (sp2 > 10f && tp.measureText(text) > avail * 2f) {
                    sp2 -= 0.5f
                    label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp2)
                    tp.textSize = label.textSize
                }
            }
        }
        if (pill.width > 0) fit(pill.width)
    }

    /** 取同色系更深的一档：按比例压暗 RGB，用来给实心胶囊做描边 */
    private fun darker(argb: Int, factor: Float = 0.72f): Int {
        val a = android.graphics.Color.alpha(argb)
        val r = (android.graphics.Color.red(argb) * factor).toInt().coerceIn(0, 255)
        val g = (android.graphics.Color.green(argb) * factor).toInt().coerceIn(0, 255)
        val b = (android.graphics.Color.blue(argb) * factor).toInt().coerceIn(0, 255)
        return android.graphics.Color.argb(if (a == 0) 255 else a, r, g, b)
    }

    /** 把胶囊容器填成 statusColor 的底色（传 null 就恢复原来的描边样式） */
    private fun paintPill(
        pill: View,
        statusColor: Int?,
        textColor: Int? = null,
        strokeColor: Int? = null,
    ) {
        val label = pillLabel(pill) ?: return
        // 四颗胶囊统一用同一种 drawable 画（实心/描边只换参数），边框宽度、圆角、外沿完全一致
        val d = resources.displayMetrics.density
        val stroke = (1.4f * d).toInt().coerceAtLeast(1)
        val inner = android.graphics.drawable.GradientDrawable()
        inner.cornerRadius = 100f * d
        if (statusColor == null) {
            inner.setColor(android.graphics.Color.TRANSPARENT)
            // 描边和字用同一个墨：这里原来写死 @color/ink 的资源值，
            // 深色模式下就是一根纯白线，跟主题墨色（带色相、亮度也不同）对不上
            val inkColor = com.keyskin.app.data.Palette.ink(this)
            inner.setStroke(stroke, inkColor)
            label.setTextColor(inkColor)
            // 没底色的胶囊要跟主题墨色走，把免刷标记清掉
            label.setTag(com.keyskin.app.R.id.tag_no_tint, null)
        } else {
            // 有底色也保留一圈边框：默认取同色系更深的一档；要跟删除按钮「一套颜色」的由调用方指定
            inner.setColor(statusColor)
            inner.setStroke(stroke, strokeColor ?: darker(statusColor))
            label.setTextColor(textColor ?: 0xFFFFFFFF.toInt())
            // 有底色的胶囊：字色是固定的（橙底深字 #1B1A17 / 绿红底白字），
            // 打上免刷标记，切深浅色时主题墨色不会再把它刷成浅色
            label.setTag(com.keyskin.app.R.id.tag_no_tint, true)
        }
        // 描边以轮廓为中心画，一半会落到控件外被裁掉，整体往里缩半条描边
        val inset = (stroke / 2)
        pill.background = android.graphics.drawable.InsetDrawable(inner, inset, inset, inset, inset)
        // 换背景会把 padding 清成 0，补回左右 10dp；上下留 0，靠 gravity=center 在固定高度里垂直居中
        val padX = (10f * d).toInt()
        if (pill.paddingLeft != padX || pill.paddingRight != padX) {
            pill.setPadding(padX, 0, padX, 0)
        }
    }

    /**
     * 一次性把一颗胶囊的文字、底色、描边、尾图标刷成目标状态。
     * 主页每秒都会刷新一次状态，这里按「目标状态签名」去重：状态没变就一个属性都不碰，
     * 否则每秒重设 text/background 会让整块权限卡片反复重排，看起来像在跳动。
     */
    private fun applyPillState(
        pill: View,
        text: String,
        statusColor: Int?,
        textColor: Int? = null,
        strokeColor: Int? = null,
        trailingIcon: Int = 0,
        iconTint: Int = 0,
    ) {
        val label = pillLabel(pill) ?: return
        if (label.text?.toString() != text) label.text = text
        val sig = "$text|$statusColor|$textColor|$strokeColor|$trailingIcon|$iconTint"
        if (pill.tag == sig) return
        pill.tag = sig
        paintPill(pill, statusColor, textColor, strokeColor)
        setTrailingIcon(pill, if (trailingIcon == 0) null else trailingIcon, iconTint)
        fitPillLabel(pill, PILL_TEXT_SP)
    }

    /**
     * 切换 root 工作模式：
     * - 开着：关掉；
     * - 关着或显示“root 不可用”：重新检测并申请 su，检测到才开，检测不到仍显示“root 不可用”。
     */
    private fun toggleRootMode() {
        if (store.useRootMode) {
            store.useRootMode = false
            applyModeChange()
            Toasts.show(this, I18n.t("已关闭 root 工作模式"))
            return
        }
        if (rootChecking) {
            Toasts.show(this, I18n.t("正在检测 root，稍等一下"))
            return
        }
        Toasts.show(this, I18n.t("正在检测 root 并申请权限…"))
        detectRoot { hasRoot, result ->
            if (hasRoot) {
                store.useRootMode = true
                applyModeChange()
                Toasts.show(this, I18n.t("已开启 root 工作模式"))
            } else {
                Toasts.show(this, I18n.t("root 不可用（未找到 SU）"))
            }
        }
    }

    /** 切换 Shizuku 工作模式：没装/没运行/没授权都会先引导 */
    private fun toggleShizukuMode() {
        if (store.useShizukuMode) {
            store.useShizukuMode = false
            applyModeChange()
            Toasts.show(this, I18n.t("已关闭 Shizuku 工作模式"))
            return
        }
        when {
            !Shell.shizukuInstalled(this) -> {
                val cardDlg7 = com.keyskin.app.ui.AccentDialog.Builder(this)
                    .setTitle(I18n.t("Shizuku 未安装"))
                    .setMessage(I18n.t("你还没有安装 Shizuku，将无法使用任何映射功能。"))
                    .setPositiveButton(I18n.t("确定"), null)
                    .setNegativeButton(I18n.t("帮助")) { _, _ ->
                        startActivity(
                            Intent(this, com.keyskin.app.ui.ShizukuHelpActivity::class.java),
                        )
                    }
                    .create()
                DialogKeeper.track(this, cardDlg7, "main.shizukuInstall") { act ->
                    (act as? MainActivity)?.toggleShizukuMode()
                }
                cardDlg7.fitCard(this)
                cardDlg7.show()
                cardDlg7?.apply { applyPillButtonStyle() }
            }
            !Shell.shizukuRunning() -> {
                val cardDlg17 = com.keyskin.app.ui.AccentDialog.Builder(this)
                    .setTitle(I18n.t("Shizuku 没有运行"))
                    .setMessage(I18n.t("请先打开 Shizuku 应用，按它的引导启动服务（root 手机可以直接在里面用 root 启动），启动后再回来。"))
                    .setPositiveButton(I18n.t("去打开")) { _, _ ->
                        val intent = Shell.shizukuLaunchIntent(this)
                        if (intent != null) {
                            runCatching { startActivity(intent) }
                        } else {
                            Toasts.show(this, I18n.t("没找到 Shizuku 应用"))
                        }
                    }
                    .setNegativeButton(I18n.t("取消"), null)
                    .create()
                DialogKeeper.track(this, cardDlg17, "main.shizukuRun") { act ->
                    (act as? MainActivity)?.toggleShizukuMode()
                }
                cardDlg17.fitCard(this)
                cardDlg17.show()
                cardDlg17?.apply { applyPillButtonStyle() }
            }
            !Shell.shizukuGranted() -> {
                runCatching { Shizuku.requestPermission(SHIZUKU_REQUEST_CODE) }
                    .onFailure { Toasts.show(this, I18n.t("申请 Shizuku 权限失败：{0}", it.message), true) }
            }
            else -> enableShizukuMode()
        }
    }

    private fun enableShizukuMode() {
        store.useShizukuMode = true
        applyModeChange()
        Toasts.show(this, I18n.t("已开启 Shizuku 工作模式"))
        updateStatus()
    }

    /** 通道切换后必须重启注入进程，否则还是旧身份 */
    private fun applyModeChange() {
        Shell.sync(this)
        updateModeButtons()
        Thread { runCatching { RootInjector.restart(this) } }.start()
    }

    /** 检测 root：能不能找到 su、授权后能不能拿到 uid=0；结果会更新按钮文字 */
    private fun detectRoot(onDone: ((Boolean, String) -> Unit)? = null) {
        if (rootChecking) {
            onDone?.let { val ok = rootAvailable == true; it(ok, if (ok) I18n.t("已 root") else I18n.t("检测中")) }
            return
        }
        rootChecking = true
        Thread {
            val check = RootInjector.checkRoot(this)
            // 成败由 check.ok 给，不再拿文案猜
            val hasRoot = check.ok
            // 顺便把注入进程拉起来（内部用到通道，但界面不再显示这些技术细节）
            runCatching { RootInjector.ensureStarted(this) }.getOrDefault(false)
            runOnUiThread {
                rootAvailable = hasRoot
                // 没有 root 就不允许开关停在“开”，避免状态骗人
                if (!hasRoot && store.useRootMode) {
                    store.useRootMode = false
                    Shell.sync(this)
                }
                rootChecking = false
                updateModeButtons()
                onDone?.invoke(hasRoot, check.message)
            }
        }.apply { name = "keyskin-rootcheck" }.start()
    }

    /** 暂停 / 恢复都要求服务已经在跑，没跑就先拉起来 */
    private fun sendServiceAction(action: String) {
        val intent = Intent(this, OverlayService::class.java).setAction(action)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    /** 上次进程崩过就把原因摆出来（调试用，点“知道了”清掉） */
    /** 每次更新后第一次打开：先弹一个 What's New? 告知新版本号，可一键去看更新日志 */
    private fun maybeShowWhatsNew() {
        val prefs = getSharedPreferences("keyskin", MODE_PRIVATE)
        val code = runCatching {
            packageManager.getPackageInfo(packageName, 0).let {
                @Suppress("DEPRECATION")
                it.versionCode
            }
        }.getOrNull() ?: return
        val lastSeen = prefs.getInt("whats_new_code", 0)
        // 初次安装（还没记录过任何版本）：导览刚看完，没有“更新”可讲，
        // 直接记成已读，等下一次真的升级时再弹
        if (lastSeen == 0) {
            prefs.edit().putInt("whats_new_code", code).apply()
            return
        }
        // 记录过的版本和当前不一致就弹；同一个版本只看一次。
        // 弹窗本体统一走 WhatsNew（和关于页调试入口同一份实现），markSeen = true
        // 表示“用户真看过才记已读”：横竖屏重建时弹窗被系统销毁，不算看过。
        if (lastSeen == code) return
        com.keyskin.app.ui.WhatsNew.show(this, markSeen = true)
    }

    private fun showLastCrash() {
        runCatching {
            val file = File(filesDir, "crash_last.txt")
            if (!file.exists()) return
            val text = file.readText()
            if (text.isBlank()) return
            val cardDlg9 = com.keyskin.app.ui.AccentDialog.Builder(this)
                .setTitle(I18n.t("上次崩溃记录"))
                .setMessage(text.take(3000))
                .setNeutralButton(I18n.t("复制")) { _, _ ->
                    copyText(I18n.t("上次崩溃记录"), text)
                    Toasts.show(this, I18n.t("已复制到剪贴板"))
                }
                .setPositiveButton(I18n.t("知道了")) { _, _ -> file.delete() }
                .create()
            DialogKeeper.track(this, cardDlg9, "main.lastCrash") { act -> (act as? MainActivity)?.showLastCrash() }
            cardDlg9.fitCard(this)
            cardDlg9.show()
            cardDlg9?.apply { applyPillButtonStyle() }
        }
    }

    private fun copyText(label: String, text: String) {
        val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
            as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
    }

    private fun enabledFingerprint(items: List<KeyItem>): String =
        items.joinToString("|") { it.uid + ":" + (if (it.enabled) 1 else 0) }

    // ---------------- 编辑模式：只在点「编辑」时露出复选框 ----------------

    private var editMode = false

    /** 进入编辑前的勾选快照，点「取消」时原样恢复 */
    private var editSnapshot: Map<String, Triple<Boolean, Boolean, Boolean>> = emptyMap()

    /** 编辑态里「移动到分组」动过的键：uid -> 原本所在分组。点「取消」时按这个表把按键放回去 */
    private var editGroupSnapshot = mutableMapOf<String, Int>()

    private fun enterEditMode(preselectUid: String? = null) {
        // 不再「已经在编辑就早退」：旋转屏 / 重建后 editMode 有可能残留成 true，
        // 早退会让长按被当成拖动排序，界面上却看不到复选框，看起来就是“长按进不了编辑”
        if (!editMode) {
            editSnapshot = store.loadItems().associate {
                it.uid to Triple(it.enabled, it.hidden, it.locked)
            }
            editGroupSnapshot.clear()
        }
        editMode = true
        keyAdapter?.showChecks = true
        if (!preselectUid.isNullOrBlank()) keyAdapter?.selectOnly(preselectUid)
        keyAdapter?.notifyDataSetChanged()
        llKeyHeader.visibility = View.VISIBLE
        runCatching { renderEditButtons() }
    }

    /** 把编辑态界面与 editMode 对齐；旋转 / 返回主页时调用，避免状态与界面脱节 */
    private fun syncEditModeUi() {
        if (!editMode) return
        keyAdapter?.showChecks = true
        keyAdapter?.notifyDataSetChanged()
        llKeyHeader.visibility = View.VISIBLE
        runCatching { renderEditButtons() }
    }

    private fun cancelEditMode() {
        val snap = editSnapshot
        val groupSnap = editGroupSnapshot
        val items = store.loadItems()
        store.saveItems(
            items.map { item ->
                // 分组也一起还原：编辑态里挪走的按键点「取消」就回到原来的组
                val g = groupSnap[item.uid]
                val s = snap[item.uid]
                when {
                    s != null && g != null -> item.copy(
                        enabled = s.first, hidden = s.second, locked = s.third, groupIndex = g,
                    )
                    s != null -> item.copy(enabled = s.first, hidden = s.second, locked = s.third)
                    g != null -> item.copy(groupIndex = g)
                    else -> item
                }
            },
        )
        editGroupSnapshot.clear()
        exitEditMode()
        renderGroupChips()
        renderList()
        runCatching { OverlayService.reload() }
    }

    private fun exitEditMode() {
        editMode = false
        editSnapshot = emptyMap()
        editGroupSnapshot.clear()
        keyAdapter?.clearSelection()
        keyAdapter?.showChecks = false
        keyAdapter?.notifyDataSetChanged()
        llKeyHeader.visibility = View.GONE
        renderEditButtons()
    }

    /** 编辑态的「⋮」菜单：全选（带复选框，点完不关菜单）+ 对已选按键批量开关属性 */
    private fun showEditMenu() {
        val d = resources.displayMetrics.density
        // 英文文案比中文长，菜单要放宽、字号略缩，避免被裁切成「CancelEnable sel」
        // 日语跟英文一样偏长，排版按「长文案」这一套走
        val en = com.keyskin.app.data.LocaleManager.current(this).let {
            it == com.keyskin.app.data.LocaleManager.EN || it == com.keyskin.app.data.LocaleManager.JA
        }
        val anchor = findViewById<View>(R.id.btnMoreKeys)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.bg_popup_menu)
            setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt())
        }

        /**
         * 一行菜单。[arrow] = true 时行尾多一个朝右的箭头，表示点进去还有一层
         * （这时右边距收紧到 12dp、文字占满剩余宽度，长文案省略不换行）。
         */
        fun row(text: String, arrow: Boolean = false): LinearLayout {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(
                    (14 * d).toInt(), (11 * d).toInt(),
                    ((if (arrow) 12 else 20) * d).toInt(), (11 * d).toInt(),
                )
                isClickable = true
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Palette.ripple(this@MainActivity)),
                    null,
                    android.graphics.drawable.ColorDrawable(0xFFFFFFFF.toInt()),
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            val cb = CheckBox(this)
            cb.isClickable = false
            cb.isFocusable = false
            val lp = LinearLayout.LayoutParams((20 * d).toInt(), (20 * d).toInt())
            lp.marginEnd = (10 * d).toInt()
            row.addView(cb, lp)
            val tv = TextView(this).apply {
                this.text = text
                textSize = if (en) 12.5f else 15f
                maxLines = 1
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(resources.getColor(R.color.ink, theme))
            }
            // 文字占满剩余宽度，箭头才会稳稳待在行尾
            row.addView(
                tv,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            if (arrow) {
                val ic = android.widget.ImageView(this).apply {
                    setImageResource(R.drawable.ic_arrow_forward)
                    imageTintList =
                        android.content.res.ColorStateList.valueOf(getColor(R.color.ink_hint))
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                }
                val lpIcon = LinearLayout.LayoutParams((14 * d).toInt(), (14 * d).toInt())
                lpIcon.marginStart = (6 * d).toInt()
                row.addView(ic, lpIcon)
            }
            return row
        }

        val all = { keyAdapter?.currentUids().orEmpty() }
        val sel = { keyAdapter?.selectedUids().orEmpty() }

        // 三个属性行先占位，等全部建完再统一按当前选中态刷新
        val flagRows = ArrayList<Pair<LinearLayout, () -> Unit>>()
        fun refreshFlagRows() { flagRows.forEach { it.second() } }

        // 全选
        val selectRow = row(I18n.t("全选"))
        val selectCb = selectRow.getChildAt(0) as CheckBox
        val selectLabel = selectRow.getChildAt(1) as TextView

        fun refreshSelectRow() {
            val list = all()
            val on = list.isNotEmpty() && sel().containsAll(list)
            selectCb.isChecked = on
            selectLabel.text = if (on) I18n.t("取消全选") else I18n.t("全选")
        }
        refreshSelectRow()
        selectRow.setOnClickListener {
            val list = all()
            val on = list.isNotEmpty() && sel().containsAll(list)
            if (on) keyAdapter?.clearSelection() else keyAdapter?.selectAll(list)
            refreshSelectRow()
            refreshFlagRows()
        }
        container.addView(selectRow)

        // 启用 / 隐身 / 锁定：与全选同一套开关逻辑，作用在当前已选中的按键上
        fun buildFlagRow(label: String, onText: String, read: (com.keyskin.app.data.KeyItem) -> Boolean,
                         write: (com.keyskin.app.data.KeyItem, Boolean) -> com.keyskin.app.data.KeyItem) {
            val r = row(label)
            val cb = r.getChildAt(0) as CheckBox
            val tv = r.getChildAt(1) as TextView

            fun refresh() {
                val selected = sel()
                val items = runCatching { store.loadItems() }.getOrDefault(emptyList())
                val on = selected.isNotEmpty() && items.filter { it.uid in selected }.all { read(it) }
                cb.isChecked = on
                tv.text = if (on) I18n.t("取消{0}", label) else label
            }
            flagRows.add(r to ({ refresh() }))
            refresh()
            r.setOnClickListener {
                val selected = sel()
                if (selected.isEmpty()) {
                    Toasts.show(this, I18n.t("先在列表里点选要处理的按键"))
                    return@setOnClickListener
                }
                val items = store.loadItems()
                val on = items.filter { it.uid in selected }.all { read(it) }
                store.saveItems(items.map { if (it.uid in selected) write(it, !on) else it })
                renderList()
                runCatching { OverlayService.reload() }
                refresh()
                refreshSelectRow()
            }
            container.addView(r)
        }

        buildFlagRow(I18n.t("启用选中"), I18n.t("启用选中"), { it.enabled }, { i, v -> i.copy(enabled = v) })
        buildFlagRow(I18n.t("隐身选中"), I18n.t("隐身选中"), { it.hidden }, { i, v -> i.copy(hidden = v) })
        buildFlagRow(I18n.t("锁定选中"), I18n.t("锁定选中"), { it.locked }, { i, v -> i.copy(locked = v) })

        // 移动到分组：把勾选的按键整批挪进另一个组
        val popupRef = arrayOfNulls<PopupWindow>(1)
        val moveRow = row(I18n.t("移动到分组"), arrow = true)
        (moveRow.getChildAt(0) as CheckBox).visibility = View.GONE
        moveRow.setOnClickListener {
            popupRef[0]?.dismiss()
            showMoveToGroupDialog(keyAdapter?.selectedUids().orEmpty())
        }
        container.addView(moveRow)

        // 复制到分组：同样是一层弹窗，行尾也带箭头
        val copyRow = row(I18n.t("复制到分组"), arrow = true)
        (copyRow.getChildAt(0) as CheckBox).visibility = View.GONE
        copyRow.setOnClickListener {
            popupRef[0]?.dismiss()
            showCopyToGroupDialog(keyAdapter?.selectedUids().orEmpty())
        }
        container.addView(copyRow)

        val widthPx = ((if (en) 212 else 176) * d).toInt()
        container.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val h = container.measuredHeight

        val popup = PopupWindow(container, widthPx, h, true).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0x00000000))
            elevation = 8f * d
            animationStyle = R.style.PopupMenuAnim
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        }
        popupRef[0] = popup
        // 贴着三点按钮、往上展开，底部留 10dp，别压到「保存 / 取消 / 删除」那一排
        val loc = IntArray(2)
        anchor.getLocationInWindow(loc)
        val gap = (10 * d).toInt()
        val y = (loc[1] - h - gap).coerceAtLeast((12 * d).toInt())
        val x = (loc[0] + anchor.width - widthPx + (8 * d).toInt())
            .coerceAtMost(resources.displayMetrics.widthPixels - widthPx - (8 * d).toInt())
        popup.showAtLocation(anchor, android.view.Gravity.NO_GRAVITY, x, y)
        // 弹层是独立窗口，Activity 那遍刷不到它：单独刷一遍，卡片底/文字跟当前配色
        container.post { runCatching { com.keyskin.app.ui.AccentTint.applyToWindow(this@MainActivity, container) } }
    }

    /** 把改动应用到编辑态里已选中的按键（点「保存」时才真正生效的理念保持一致，这里就地写盘后再渲染） */
    private fun applyToSelected(op: (com.keyskin.app.data.KeyItem) -> com.keyskin.app.data.KeyItem) {
        val uids = keyAdapter?.selectedUids().orEmpty()
        if (uids.isEmpty()) {
            Toasts.show(this, I18n.t("先在列表里点选要处理的按键"))
            return
        }
        store.saveItems(store.loadItems().map { if (it.uid in uids) op(it) else it })
        renderList()
        runCatching { OverlayService.reload() }
    }

    /** 量出中文某一文案在 15sp 下需要的按钮宽度（含图标与左右内边距） */
    private fun serviceButtonWidthFor(baseText: String): Int {
        val btn = findViewById<Button>(R.id.btnStartService) ?: return 0
        val tp = android.text.TextPaint(btn.paint)
        tp.typeface = btn.typeface
        tp.textSize = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP, 15f, resources.displayMetrics,
        )
        // 内边距/图标用固定值（style 里 paddingStart/End=18dp、图标 16dp、图标与文字间距 6dp），
        // 不用运行时 compoundPadding：切状态时若背景被换掉，padding 算出来的值会跳，按钮就会左右挪一下
        val d = resources.displayMetrics.density
        return kotlin.math.ceil(tp.measureText(baseText) + (18f + 16f + 6f + 18f) * d).toInt()
    }

    /** 量出文案在给定可用宽度下该用多大字号、要不要折两行 */
    private fun measureServiceFit(
        btn: Button,
        text: String,
        avail: Float,
        baseSp: Float,
        minSingle: Float,
        minTwo: Float,
    ): Pair<Float, Boolean> {
        val tp = android.text.TextPaint(btn.paint)
        tp.typeface = btn.typeface
        tp.textSize = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP, baseSp, resources.displayMetrics,
        )
        var sp = baseSp
        while (sp > minSingle && tp.measureText(text) > avail) {
            sp -= 0.5f
            tp.textSize = android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics,
            )
        }
        if (tp.measureText(text) <= avail) return sp to false
        var sp2 = minOf(13f, baseSp)
        tp.textSize = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP, sp2, resources.displayMetrics,
        )
        while (sp2 > minTwo && tp.measureText(text) > avail * 2f) {
            sp2 -= 0.5f
            tp.textSize = android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, sp2, resources.displayMetrics,
            )
        }
        return sp2 to true
    }

    private fun applyServiceText(btn: Button, width: Int, text: String, sp: Float, twoLines: Boolean) {
        val key = "svc|$width|$text|$sp|$twoLines"
        if (btn.tag == key) return
        btn.tag = key
        btn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp)
        btn.isSingleLine = !twoLines
        btn.maxLines = if (twoLines) 2 else 1
        btn.gravity = android.view.Gravity.CENTER
    }

    /**
     * 服务状态按钮的宽度与字号：
     * 未启动（启动服务）只按「启动服务」量宽，不跟运行中/暂停中的长按钮一样宽；
     * 运行中 / 暂停中 / 受限运行按中文最长态「受限运行 · 点击暂停」量宽，
     * 并先按本语言「最长的那一态」算出该用多大字号、几行，再把这个结果同样套到当前文案上。
     * 这样日语里「一時停止中 · タップで再開」和「制限動作中 · タップで一時停止」字号与折行完全一致，
     * 也不会出现先画小字一行、过一帧才变大变两行的延迟。
     */
    private fun fitServiceLabel(text: String? = null) {
        val btn = findViewById<Button>(R.id.btnStartService) ?: return
        val current = text?.ifEmpty { null } ?: btn.text?.toString().orEmpty()
        if (current.isEmpty()) return
        // 极限紧凑顶栏（分屏那种）：按钮宽度一律跟着文案走，不再吃满整行；
        // 状态文案已经是「运行中 / 暂停中 / 受限运行中」这种短的，单行就够
        if (headerCompact) {
            btn.layoutParams?.let { lp ->
                if (lp is android.widget.LinearLayout.LayoutParams &&
                    (lp.width != android.view.ViewGroup.LayoutParams.WRAP_CONTENT ||
                        lp.weight != 0f)
                ) {
                    lp.width = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                    lp.weight = 0f
                    btn.layoutParams = lp
                }
            }
            applyServiceText(btn, -1, current, 14f, false)
            return
        }
        // 横屏横向放得下：宽度不写死，按钮直接按文案自适应，字号回满 15sp 单行；
        // 写死宽度只在竖屏需要（那里得让几种状态的按钮宽窄一致，不然切状态会跳）
        // 够宽（真的横着摆）横向放得下：宽度不写死，按钮直接按文案自适应，字号回满 15sp 单行；
        // 写死宽度只在窄窗口需要（那里得让几种状态的按钮宽窄一致，不然切状态会跳）
        if (com.keyskin.app.ui.LayoutMode.sideRail(this)) {
            btn.layoutParams?.let { lp ->
                if (lp.width != android.view.ViewGroup.LayoutParams.WRAP_CONTENT) {
                    lp.width = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                    btn.layoutParams = lp
                }
            }
            applyServiceText(btn, -1, current, 15f, false)
            return
        }
        val idle = current == com.keyskin.app.data.I18n.t("启动服务")
        // 未启动：宽度就按本语言「启动服务」自己的文案量，不锁成中文那一版的宽度；
        // 长状态：按中文最长态量宽，保证长文案整体放得下
        val base = if (idle) current else "受限运行 · 点击暂停"
        val w = serviceButtonWidthFor(base)
        if (w <= 0) return
        btn.layoutParams?.let { lp ->
            if (lp.width != w) {
                lp.width = w
                btn.layoutParams = lp
            }
        }
        // 可用宽同样用固定内边距算，保证同一档状态的宽度、字号永远一致
        val avail = (w - (18f + 16f + 6f + 18f) * resources.displayMetrics.density -
                2f * resources.displayMetrics.density)
        if (avail <= 0f) return
        if (!idle) {
            // 长状态统一跟本语言最长的那一态保持一致
            val longest = com.keyskin.app.data.I18n.t("受限运行 · 点击暂停")
            val (spLong, twoLong) = measureServiceFit(btn, longest, avail, 15f, 10.5f, 9.5f)
            if (twoLong) {
                applyServiceText(btn, w, current, spLong, true)
                return
            }
        }
        val (sp, two) = measureServiceFit(btn, current, avail, 15f, 10.5f, 9.5f)
        applyServiceText(btn, w, current, sp, two)
    }

    /** 底栏三颗「取消 / 删除 / 保存」：容器尺寸跟中文一致，只让文字缩 */
    private fun fitHomeActionLabels() {
        fun fit(boxId: Int, labelId: Int) {
            val box = findViewById<View>(boxId) ?: return
            val label = findViewById<TextView>(labelId) ?: return
            if (box.width <= 0 || label.left <= 0) return
            fitTextInBox(
                label, box.width, label.left, box.paddingRight,
                baseSp = 15.5f, minSingle = 10.5f, minTwo = 10f,
            )
        }
        fit(R.id.btnEditKeys, R.id.tvBtnEditLabel)
        fit(R.id.btnDeleteKeys, R.id.tvBtnDeleteKeysLabel)
        fit(R.id.btnAdd, R.id.tvBtnAddLabel)
    }

    /**
     * 固定容器里的文字排版：基线字号先试单行，0.5sp 一档往下缩到 minSingle；
     * 还放不下就折两行，再从 min(13, 基线) 往下缩到 minTwo，保证两行各自都放得下。
     * 容器尺寸一律不动，所以中英日三语的按钮大小完全一致。
     */
    private fun fitTextInBox(
        label: TextView,
        boxWidth: Int,
        leftInset: Int,
        rightInset: Int,
        baseSp: Float,
        minSingle: Float,
        minTwo: Float,
    ) {
        val density = resources.displayMetrics.density
        val avail = boxWidth - leftInset - rightInset - (2f * density)
        if (avail <= 0f) return
        val text = label.text?.toString().orEmpty()
        if (text.isEmpty()) return
        val key = "$boxWidth|$leftInset|$rightInset|$text|$baseSp"
        if (label.tag == key) return
        label.tag = key
        label.gravity = android.view.Gravity.CENTER
        label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, baseSp)
        label.isSingleLine = true
        label.maxLines = 1
        val tp = android.text.TextPaint(label.paint)
        var sp = baseSp
        while (sp > minSingle && tp.measureText(text) > avail) {
            sp -= 0.5f
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp)
            tp.textSize = label.textSize
        }
        if (tp.measureText(text) > avail) {
            label.isSingleLine = false
            label.maxLines = 2
            var sp2 = minOf(13f, baseSp)
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp2)
            tp.textSize = label.textSize
            while (sp2 > minTwo && tp.measureText(text) > avail * 2f) {
                sp2 -= 0.5f
                label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp2)
                tp.textSize = label.textSize
            }
        }
    }

    private fun renderEditButtons() {
        val editLabel = findViewById<TextView>(R.id.tvBtnEditLabel)
        val editIcon = findViewById<android.widget.ImageView>(R.id.ivBtnEditIcon)
        val plus = findViewById<android.widget.ImageView>(R.id.ivBtnAddPlus)
        val addLabel = findViewById<TextView>(R.id.tvBtnAddLabel)
        val del = findViewById<View>(R.id.btnDeleteKeys)
        val editBtn = findViewById<View>(R.id.btnEditKeys)
        val addBtn = findViewById<View>(R.id.btnAdd)
        findViewById<View>(R.id.btnMoreKeys)?.visibility = if (editMode) View.VISIBLE else View.GONE
        // 底栏标签不再按语言缩字号：容器尺寸跟中文版本一致，文字放不下由 fitTextInBox 自己缩/折行
        editLabel.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15.5f)
        addLabel.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15.5f)
        if (editMode) {
            editLabel.text = I18n.t("取消")
            editIcon.setImageResource(R.drawable.ic_close_x)
            plus.setImageResource(R.drawable.ic_check)
            plus.visibility = View.VISIBLE
            addLabel.text = I18n.t("保存")
            del?.visibility = View.VISIBLE
            editBtn?.let { setWeight(it, 1f) }
            del?.let { setWeight(it, 1f) }
            addBtn?.let { setWeight(it, 1.2f) }
        } else {
            editLabel.text = I18n.t("编辑")
            editIcon.setImageResource(R.drawable.ic_pen)
            plus.setImageResource(R.drawable.ic_plus_white)
            plus.visibility = View.VISIBLE
            addLabel.text = I18n.t("新建按键")
            del?.visibility = View.GONE
            editBtn?.let { setWeight(it, 1f) }
            addBtn?.let { setWeight(it, 1.65f) }
        }
        fitHomeActionLabels()
    }

    private fun setWeight(v: View, w: Float) {
        val lp = v.layoutParams as? LinearLayout.LayoutParams ?: return
        if (lp.weight != w) {
            lp.weight = w
            v.layoutParams = lp
        }
    }

    /** 导入配置包的入口：设置里的按钮和空列表里的按钮共用这一套 */
    private fun startImportFlow() {
        // 两项各带一颗图标：文件夹（选文件）/ 键位条（内置配置）
        val importLabels = arrayOf(I18n.t("选择文件"), I18n.t("内置配置"))
        val importIcons = intArrayOf(R.drawable.ic_src_file, R.drawable.ic_src_assets)
        val importAdapter = object : android.widget.ArrayAdapter<String>(
            this, R.layout.item_dialog_icon, R.id.tvItemLabel, importLabels,
        ) {
            override fun getView(
                position: Int,
                convertView: android.view.View?,
                parent: android.view.ViewGroup,
            ): android.view.View {
                val row = super.getView(position, convertView, parent)
                row.findViewById<android.widget.ImageView>(R.id.ivItemIcon)
                    ?.setImageResource(importIcons[position])
                return row
            }
        }
        val cardDlg1 = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("从哪里导入？"))
            .setAdapter(importAdapter) { _, which ->
                if (which == 0) pickImportFile() else showBuiltInPresets()
            }
            .setNegativeButton(I18n.t("取消"), null)
            .create()
        DialogKeeper.track(this, cardDlg1, "main.importFrom") { act -> (act as? MainActivity)?.startImportFlow() }
        cardDlg1.fitCard(this)
        cardDlg1.show()
        cardDlg1?.apply { applyPillButtonStyle() }
    }

    private fun renderList() {
        val all = store.loadItems()
        // 分组超出范围（比如导入 / 删组之后）兜回第一组，并且把生效组一起改回来，
        // 免得主页显示第 1 组、浮层却按一个不存在的组号画（结果一个键都不显示）
        if (currentGroup >= groupNames.size) {
            currentGroup = 0
            store.activeGroup = 0
        }
        val items = all.filter { it.groupIndex == currentGroup }
        lastEnabledFingerprint = enabledFingerprint(items)
        tvCount.text = I18n.t("{0} 个按键", items.size)
        tvEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        // 这一组空着就把三条路都指出来：新建按键 / 导入配置包 / 从别的组移过来
        tvEmpty.text = if (all.isEmpty()) {
            getString(R.string.str_0065)
        } else {
            I18n.t("这个组还没有按键。点下面的「新建按键」，或者导入一个配置包，也可以从其他分组把按键移过来。")
        }
        // 当前组空着就给「导入配置包」按钮（整份配置都空时同样给）
        findViewById<View>(R.id.btnEmptyImport)?.visibility =
            if (items.isEmpty()) View.VISIBLE else View.GONE
        // 列表底部那两颗按钮：这一组空着就不显示，避免和上面的空态入口重复
        findViewById<View>(R.id.llListBackupActions)?.visibility =
            if (items.isEmpty()) View.GONE else View.VISIBLE
        // 表头（启用 / 隐身 / 锁定）只在编辑模式下出现，平时连文字都不露
        llKeyHeader.visibility = if (items.isEmpty() || !editMode) View.GONE else View.VISIBLE
        keyAdapter?.submit(items)
        expandListHeight()
    }

    /** 顶部分组条：当前组高亮，点别的组切过去（浮层跟着换一套）；长按组名可以改名 / 删除 */
    /** 单颗分组胶囊的样式：高亮 / 线框 + 名字前的「•」。切组时就地换，不用重建整条 */
    private fun styleGroupChip(chip: TextView, index: Int, editing: Boolean, inUse: Boolean) {
        chip.text = (if (editing) "• " else "") + KeyStore.displayGroupName(groupNames.getOrElse(index) { "" })
        if (inUse) {
            chip.setTextColor(Palette.onPrimary(this))
            chip.setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
            chip.background = com.keyskin.app.ui.AccentDrawables.primaryPill(this)
        } else {
            chip.setTextColor(resources.getColor(R.color.ink, theme))
            chip.setTypeface(
                if (editing) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT,
            )
            chip.background = getDrawable(R.drawable.bg_btn_outline)
        }
    }

    private fun renderGroupChips() {
        val box = findViewById<LinearLayout>(R.id.llGroupChips) ?: return
        box.removeAllViews()
        val d = resources.displayMetrics.density
        groupNames.forEachIndexed { index, _ ->
            val inUse = store.isGroupEnabled(index)
            val editing = index == currentGroup
            val chip = TextView(this).apply {
                textSize = 12.5f
                maxLines = 1
                // 扁一点的胶囊：上下内边距收紧，整条分组条少占一点高度
                setPadding((12 * d).toInt(), (5 * d).toInt(), (12 * d).toInt(), (5 * d).toInt())
                isClickable = true
                isFocusable = true
                // 跟「启动服务」等按钮同一档按下缩小 + Q 弹回弹（背景自带水波纹）
                attachPressScale(0.93f)
                setOnClickListener {
                    if (isFinishing || isDestroyed) return@setOnClickListener
                    // 已经是正在编辑的这一组：再点一下就是「使用 / 不使用」它
                    if (currentGroup == index) {
                        toggleGroupEnabled(index)
                        return@setOnClickListener
                    }
                    // 退回上一版：只就地换高亮、整条胶囊不重建 —— 按下缩小和松手回弹都完整，
                    // 列表同时立刻刷新（先把空态收起来，中间帧不露空态）。
                    currentGroup = index
                    store.activeGroup = index
                    tvEmpty.visibility = View.GONE
                    findViewById<View>(R.id.btnEmptyImport)?.visibility = View.GONE
                    findViewById<View>(R.id.llListBackupActions)?.visibility = View.VISIBLE
                    for (i in 0 until box.childCount) {
                        val v = box.getChildAt(i)
                        val idx = v.tag as? Int ?: continue
                        styleGroupChip(v as TextView, idx, idx == index, store.isGroupEnabled(idx))
                    }
                    renderList()
                }
                setOnLongClickListener {
                    showGroupManageDialog(index)
                    true
                }
            }
            chip.tag = index
            styleGroupChip(chip, index, editing, inUse)
            box.addView(
                chip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = (8 * d).toInt() },
            )
        }
        // 最右边的「＋ 新增分组」：字号、上下内边距跟组名胶囊一样，所以高度和左边完全对齐
        val addChip = TextView(this).apply {
            text = "＋ " + I18n.t("新增分组")
            textSize = 12.5f
            maxLines = 1
            gravity = android.view.Gravity.CENTER
            setPadding((12 * d).toInt(), (5 * d).toInt(), (12 * d).toInt(), (5 * d).toInt())
            setTextColor(resources.getColor(R.color.ink, theme))
            background = getDrawable(R.drawable.bg_btn_outline)
            isClickable = true
            isFocusable = true
            attachPressScale(0.93f)
            setOnClickListener { showGroupNameDialog("", -1) }
        }
        box.addView(
            addChip,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
    }

    /** 新建（index < 0）或重命名分组 */
    private fun showGroupNameDialog(initial: String, index: Int) {
        val d = resources.displayMetrics.density
        val pad = (20 * d).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        // 跟应用里其它输入框同一套样式：描边输入框 + 标题嵌在边框上（见 NumberInput）
        val input = com.keyskin.app.ui.OutlinedEditText(this).apply {
            setFieldLabel(I18n.t("组名"))
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            setText(initial)
            setSelection(text.length)
            hint = if (index < 0) {
                // 不填名字也能用：提示里直接显示会自动起的那个名字
                KeyStore.displayGroupName(KeyStore.uniqueGroupName(I18n.t("新建分组"), groupNames))
            } else {
                I18n.t("给这一组起个名字")
            }
        }
        container.addView(input)

        val dlg = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(if (index < 0) I18n.t("新建分组") else I18n.t("重命名"))
            .setView(container)
            .setNegativeButton(I18n.t("取消"), null)
            .setPositiveButton(I18n.t("保存"), null)
            .create()
        DialogKeeper.track(this, dlg, "main.groupName") { act ->
            (act as? MainActivity)?.showGroupNameDialog(initial, index)
        }
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val typed = input.text.toString().trim()
                if (typed.isBlank() && index >= 0) {
                    Toasts.show(this, I18n.t("组名不能为空"))
                    return@setOnClickListener
                }
                // 新建时可以不填名字：自动叫「新建分组」，重名依次「新建分组(2)」「新建分组(3)」
                val name = if (typed.isBlank()) {
                    KeyStore.uniqueGroupName(I18n.t("新建分组"), groupNames)
                } else {
                    typed
                }
                if (index < 0) {
                    groupNames.add(name)
                    currentGroup = groupNames.size - 1
                } else {
                    groupNames[index] = name
                    currentGroup = index
                }
                store.saveGroupNames(groupNames)
                store.activeGroup = currentGroup
                renderGroupChips()
                renderList()
                runCatching { OverlayService.reload() }
                dlg.dismiss()
            }
            input.requestFocus()
            input.postDelayed({
                getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                    ?.let { it as android.view.inputmethod.InputMethodManager }
                    ?.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }, 120)
        }
        dlg.fitCard(this)
        dlg.show()
        dlg.apply { applyPillButtonStyle() }
    }

    /** 长按组名：重命名 / 使用这一组（或不再使用）/ 删除（删除后组里的按键回到默认组） */
    private fun showGroupManageDialog(index: Int) {
        val inUse = store.isGroupEnabled(index)
        val useLabel = if (inUse) I18n.t("不使用这一组") else I18n.t("使用这一组")

        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // 系统列表弹窗（setItems / setAdapter）的内容控件自带约 11dp 顶部内边距，
            // 自绘容器没有，不补这一段标题就会贴着第一行
            setPadding(0, (11 * resources.displayMetrics.density).toInt(), 0, 0)
        }
        var dlg: AlertDialog? = null

        // 直接用「从哪里导入」那个弹窗的行布局：22dp 图标 + 15sp 文字 + 18dp → 箭头，
        // 左右 24dp、上下 14dp，一行不多不少，两个弹窗看起来就是同一套
        fun addRow(iconRes: Int, label: String, danger: Boolean, arrow: Boolean, act: () -> Unit) {
            val row = layoutInflater.inflate(R.layout.item_dialog_icon, wrap, false)
            row.findViewById<ImageView>(R.id.ivItemIcon)?.setImageResource(iconRes)
            row.findViewById<TextView>(R.id.tvItemLabel)?.apply {
                text = label
                if (danger) setTextColor(getColor(R.color.danger))
            }
            row.findViewById<ImageView>(R.id.ivItemArrow)?.visibility =
                if (arrow) View.VISIBLE else View.GONE
            row.setOnClickListener {
                dlg?.dismiss()
                act()
            }
            wrap.addView(row)
        }

        addRow(R.drawable.ic_rename, I18n.t("重命名"), danger = false, arrow = true) {
            showGroupNameDialog(KeyStore.displayGroupName(groupNames[index]), index)
        }
        // 在用的组显示「不使用这一组」（四宫格加斜线）；停着的组显示「使用这一组」（同一颗去掉斜线）
        addRow(
            if (inUse) R.drawable.ic_group_off else R.drawable.ic_group_on,
            useLabel, danger = false, arrow = false,
        ) {
            toggleGroupEnabled(index)
        }
        addRow(R.drawable.ic_trash_outline_danger, I18n.t("删除分组"), danger = true, arrow = false) {
            confirmDeleteGroup(index)
        }

        val titleText = KeyStore.displayGroupName(groupNames.getOrElse(index) { "" })
        val dialog = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(titleText)
            .setView(wrap)
            .setNegativeButton(I18n.t("取消"), null)
            .create()
        dlg = dialog
        DialogKeeper.track(this, dialog, "main.groupManage") { act ->
            (act as? MainActivity)?.showGroupManageDialog(index)
        }
        dialog.fitCard(this)
        dialog.show()
        dialog.applyPillButtonStyle()
    }

    /** 长按菜单里的「使用这一组 / 不使用这一组」：
     * 在用的组会一起显示在浮层上，可多组同时使用；但至少得留一组在用。
     */
    private fun toggleGroupEnabled(index: Int) {
        val inUse = store.isGroupEnabled(index)
        if (inUse && store.enabledGroups().count { it } <= 1) {
            Toasts.show(this, I18n.t("至少要留一组在用"))
            return
        }
        store.setGroupEnabled(index, !inUse)
        renderGroupChips()
        runCatching { OverlayService.reload() }
        val name = KeyStore.displayGroupName(groupNames.getOrElse(index) { "" })
        Toasts.show(
            this,
            if (inUse) I18n.t("已停止使用「{0}」", name) else I18n.t("已开始使用「{0}」", name),
        )
    }

    /** 删除分组的确认弹窗：和删除按键时同一套样式（取消在右、删除在左并标红） */
    private fun confirmDeleteGroup(index: Int) {
        if (groupNames.size <= 1) {
            Toasts.show(this, I18n.t("至少保留一个分组"))
            return
        }
        val dialog = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("删除这个分组？"))
            .setMessage(I18n.t("删除分组后，里面的按键会回到默认组，这一步撤销不了。"))
            .setPositiveButton(I18n.t("取消"), null)
            .setNegativeButton(I18n.t("删除")) { _, _ -> deleteGroup(index) }
            .create()
        DialogKeeper.track(this, dialog, "main.deleteGroup") { act ->
            (act as? MainActivity)?.confirmDeleteGroup(index)
        }
        dialog.fitCard(this)
        dialog.show()
        dialog.apply { applyPillButtonStyle(dangerButtons = setOf(AlertDialog.BUTTON_NEGATIVE)) }
    }

    private fun deleteGroup(index: Int) {
        if (groupNames.size <= 1) {
            Toasts.show(this, I18n.t("至少保留一个分组"))
            return
        }
        val target = index.coerceIn(0, groupNames.size - 1)
        // 组被删掉之后，排在它后面的组整体前移一位：按键的分组号也要跟着减，
        // 否则原来「第 2 组」的按键会莫名其妙落到别的组里
        val items = store.loadItems().map { item ->
            when {
                item.groupIndex == target -> item.copy(groupIndex = 0)
                item.groupIndex > target -> item.copy(groupIndex = item.groupIndex - 1)
                else -> item
            }
        }
        store.saveItems(items)
        // 在用表跟分组同索引：删掉这一位，后面的整体前移
        val flags = store.enabledGroups().toMutableList()
        if (target in flags.indices) flags.removeAt(target)
        groupNames.removeAt(target)
        store.saveGroupNames(groupNames)
        store.saveEnabledGroups(flags.toBooleanArray())
        if (currentGroup == target) currentGroup = 0 else if (currentGroup > target) currentGroup--
        store.activeGroup = currentGroup
        renderGroupChips()
        renderList()
        runCatching { OverlayService.reload() }
    }

    /**
     * 编辑态勾选后：把选中的按键整批挪到另一个分组。
     * 当场就挪（列表里立刻从当前组消失），同时记下它们原本的组，
     * 这样点「取消」能原样放回来；点「保存」则保持新分组。
     */
    private fun showMoveToGroupDialog(uids: Collection<String>) {
        if (uids.isEmpty()) {
            Toasts.show(this, I18n.t("先勾选要移动的按键"))
            return
        }
        val labels = groupNames.mapIndexed { i, raw ->
            val n = KeyStore.displayGroupName(raw)
            if (i == currentGroup) "${n}（${I18n.t("当前")}）" else n
        }.toTypedArray()
        // 单选框先选、按「确认」才真的移动：点一下组名就挪走太容易误触
        var pending = currentGroup.coerceIn(0, (groupNames.size - 1).coerceAtLeast(0))
        val dlg = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("移动到分组"))
            .setSingleChoiceItems(labels, pending) { _, which -> pending = which }
            .setNegativeButton(I18n.t("取消"), null)
            .setPositiveButton(R.string.confirm) { _, _ ->
                // 移到它已经在的组：什么都没变，直接关掉，也别记一条「原地移动」的撤回点
                if (pending != currentGroup) moveSelectedToGroup(uids, pending)
            }
            .create()
        DialogKeeper.track(this, dlg, "main.moveGroup") { act ->
            (act as? MainActivity)?.showMoveToGroupDialog(uids)
        }
        dlg.fitCard(this)
        dlg.show()
        dlg.apply { applyPillButtonStyle() }
    }

    /** 把选中的按键搬到目标分组（点「取消」时按 editGroupSnapshot 放回去） */
    private fun moveSelectedToGroup(uids: Collection<String>, target: Int) {
        val items = store.loadItems()
        store.saveItems(
            items.map { item ->
                if (item.uid !in uids) return@map item
                // 只记第一次的原始分组，连着挪两次也能撤回最初的位置
                editGroupSnapshot.putIfAbsent(item.uid, item.groupIndex)
                item.copy(groupIndex = target)
            },
        )
        keyAdapter?.clearSelection()
        renderList()
        Toasts.show(
            this,
            I18n.t("已移动到「{0}」，取消可撤回", KeyStore.displayGroupName(groupNames.getOrElse(target) { "" })),
        )
        // 留在编辑态：接着还能继续勾别的键再挪组
        syncEditModeUi()
    }

    /** 「复制到分组」的分组选择：跟「移动到分组」同一套弹窗样式 */
    private fun showCopyToGroupDialog(uids: Collection<String>) {
        if (uids.isEmpty()) {
            Toasts.show(this, I18n.t("先勾选要复制的按键"))
            return
        }
        // 复制到原来的组也允许（同组多留一份副本），但组名后要标出哪一行是当前所在的组，
        // 跟「移动到分组」那张弹窗同一个写法，免得看错行复制进错的组
        val labels = groupNames.mapIndexed { i, raw ->
            val n = KeyStore.displayGroupName(raw)
            if (i == currentGroup) "${n}（${I18n.t("当前")}）" else n
        }.toTypedArray()
        // 单选框先选、按「确认」才真的复制：点一下组名就生效太容易误触
        var pending = currentGroup.coerceIn(0, (groupNames.size - 1).coerceAtLeast(0))
        val dlg = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("复制到分组"))
            .setSingleChoiceItems(labels, pending) { _, which -> pending = which }
            .setNegativeButton(I18n.t("取消"), null)
            .setPositiveButton(R.string.confirm) { _, _ -> copyKeysToGroup(uids, pending) }
            .create()
        DialogKeeper.track(this, dlg, "main.copyGroup") { act ->
            (act as? MainActivity)?.showCopyToGroupDialog(uids)
        }
        dlg.fitCard(this)
        dlg.show()
        dlg.apply { applyPillButtonStyle() }
    }

    /**
     * 真正复制：每条都换新 uid、图片各复制一份独立文件（共用一张图的话，
     * 删掉其中一条会把另一条的图也删掉）、映射操作整份带过去（操作 id 也换成新的），
     * 状态绑定照旧指向原来那些键。落盘后跳到目标组看结果。
     */
    private fun copyKeysToGroup(uids: Collection<String>, target: Int) {
        val all = store.loadItems()
        val picked = all.filter { it.uid in uids }
        if (picked.isEmpty()) return
        val imgDir = java.io.File(filesDir, "images").apply { if (!exists()) mkdirs() }
        val copies = picked.map { src ->
            val newUid = java.util.UUID.randomUUID().toString()
            src.copy(
                uid = newUid,
                name = src.name.ifBlank { I18n.t("未命名按键") } + I18n.t("（副本）"),
                groupIndex = target,
                normalPath = copyImageFile(src.normalPath, imgDir, "${newUid}_normal.png"),
                pressedPath = copyImageFile(src.pressedPath, imgDir, "${newUid}_pressed.png"),
                actions = src.actions
                    .map { it.copy(id = java.util.UUID.randomUUID().toString()) }
                    .toMutableList(),
                bindUids = src.bindUids.toMutableList(),
            )
        }
        store.saveItems((all + copies).toMutableList())
        keyAdapter?.clearSelection()
        // 复制完直接跳到目标组，省得再手动切一次
        currentGroup = target.coerceIn(0, (groupNames.size - 1).coerceAtLeast(0))
        store.activeGroup = currentGroup
        renderGroupChips()
        renderList()
        runCatching { OverlayService.reload() }
        Toasts.show(
            this,
            I18n.t(
                "已复制 {0} 个按键到「{1}」",
                copies.size,
                KeyStore.displayGroupName(groupNames.getOrElse(target) { "" }),
            ),
        )
        syncEditModeUi()
    }

    /** 把一张图复制成新文件；源文件不在就返回 null（这一条就没有这张图） */
    private fun copyImageFile(path: String?, dir: java.io.File, name: String): String? {
        if (path.isNullOrBlank()) return null
        val src = java.io.File(path)
        if (!src.isFile) return null
        val target = java.io.File(dir, name)
        return runCatching {
            src.copyTo(target, overwrite = true)
            target.absolutePath
        }.getOrNull()
    }

    /**
     * 列表在 ScrollView 里要按内容完整撑开，否则某些方向和尺寸下只量出前几行，
     * 剩下的按键会被裁掉、外面也滚不到。这里按“不限高”重新量一次再把高度写死。
     */
    private fun expandListHeight() {
        listContainer.post {
            val w = listContainer.width
            if (w <= 0) return@post
            listContainer.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED)
            )
            val h = listContainer.measuredHeight
            if (listContainer.layoutParams.height != h) {
                listContainer.layoutParams.height = h
                listContainer.requestLayout()
            }
        }
    }

    private val previewHandler = Handler(Looper.getMainLooper())

    /**
     * 主页列表里点一下预览图，短暂显示按下状态：
     * 有按下图就换成按下图，没有就把图标缩小一点，给个“按下去”的手感。
     */
    private fun previewPressed(thumb: ImageView, item: KeyItem) {
        val smooth = !KeyItem.resolve(item.pixelStyleMode, store.pixelStyle)
        val normal = ImageUtil.previewDrawable(this, item.normalPath, 160, smooth)
        val pressedPath = item.pressedPath
        val pressed = if (pressedPath.isNullOrBlank()) null
        else ImageUtil.previewDrawable(this, pressedPath, 160, smooth)

        thumb.animate().cancel()
        if (pressed != null) thumb.setImageDrawable(pressed)
        thumb.animate().scaleX(0.92f).scaleY(0.92f).setDuration(70).start()

        previewHandler.removeCallbacksAndMessages(thumb)
        previewHandler.postAtTime({
            if (normal != null) thumb.setImageDrawable(normal)
            thumb.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
        }, thumb, android.os.SystemClock.uptimeMillis() + 350)
    }

    /** 读最新配置 → 改一项 → 落盘 → 让浮层重读 */
    private fun updateItem(uid: String, block: (KeyItem) -> Unit) {
        val items = store.loadItems()
        val target = items.firstOrNull { it.uid == uid } ?: return
        block(target)
        store.saveItems(items)
        OverlayService.reload()
    }

    // ---------------- 列表长按拖动排序 ----------------
    // 与「映射操作」页完全同一套：DragStyle 的长按时长 / 抬起效果 / 触感，
    // 拖动过程交给 ItemTouchHelper，条目是平滑平移换位，不会瞬移。

    private fun setupKeyListDrag() {
        val helper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0,
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder,
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from < 0 || to < 0) return false
                return keyAdapter?.move(from, to) ?: false
            }

            // 长按由行自己判定（450ms，和映射操作页同一个值），不用系统默认长按
            override fun isLongPressDragEnabled(): Boolean = false

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                    viewHolder?.itemView?.let { DragStyle.raise(it) }
                    DragStyle.haptic(this@MainActivity)
                }
            }

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                DragStyle.reset(viewHolder.itemView)
                val ad = keyAdapter ?: return
                ad.notifyItemRangeChanged(0, ad.itemCount)
                persistKeyOrder()
            }
        })
        keyTouchHelper = helper
        helper.attachToRecyclerView(listContainer)
    }

    private fun startKeyDrag(holder: RecyclerView.ViewHolder) {
        keyTouchHelper?.startDrag(holder)
    }

    /** 拖动结束后按列表顺序落盘（只影响显示顺序，不影响执行逻辑） */
    private fun persistKeyOrder() {
        val uids = keyAdapter?.currentUids().orEmpty()
        if (uids.isEmpty()) return
        val items = store.loadItems()
        val byUid = items.associateBy { it.uid }
        val reordered = uids.mapNotNull { byUid[it] }.toMutableList()
        items.filterNot { it.uid in uids }.forEach { reordered.add(it) }
        store.saveItems(reordered)
        OverlayService.reload()
    }


    private inner class KeyAdapter : RecyclerView.Adapter<KeyAdapter.Holder>() {

        private val items = mutableListOf<KeyItem>()

        /** 长按兜底用：按绑定位置取 uid，避免 view.tag 在重建后为空 */
        fun uidAt(position: Int): String? = items.getOrNull(position)?.uid

        /** 只有编辑模式才显示复选框 */
        var showChecks = false

        /** 编辑模式下点选中的按键 uid（多选） */
        private val selected = linkedSetOf<String>()

        fun selectedUids(): Set<String> = selected

        /** 旋转后恢复多选状态 */
        fun restoreSelection(uids: Collection<String>) {
            selected.clear()
            selected.addAll(uids)
        }

        /** 只选中这一颗（长按进编辑时用） */
        fun selectOnly(uid: String) {
            selected.clear()
            selected.add(uid)
        }

        fun clearSelection() {
            selected.clear()
            notifyDataSetChanged()
        }

        /** 全选：把当前列表里的键全部选中 */
        fun selectAll(uids: List<String>) {
            selected.clear()
            selected.addAll(uids)
            notifyDataSetChanged()
        }

        private fun toggleSelected(uid: String, row: View) {
            if (!selected.add(uid)) selected.remove(uid)
            row.setBackgroundResource(
                if (selected.contains(uid)) R.drawable.bg_row_selected else R.drawable.bg_card_item,
            )
            titleHighlight(row, selected.contains(uid))
        }

        private fun titleHighlight(row: View, on: Boolean) {
            row.findViewById<TextView>(R.id.tvKeyName)?.setTextColor(
                if (on) Palette.primary(this@MainActivity)
                else ContextCompat.getColor(this@MainActivity, R.color.ink),
            )
        }

        fun submit(list: List<KeyItem>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        fun currentUids(): List<String> = items.map { it.uid }

        fun move(from: Int, to: Int): Boolean {
            if (from < 0 || to < 0 || from >= items.size || to >= items.size) return false
            val moved = items.removeAt(from)
            items.add(to, moved)
            notifyItemMoved(from, to)
            return true
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val row = layoutInflater.inflate(R.layout.item_key, parent, false)
            // 行一建出来就按当前配色刷：复选框、选中底、图标不再先蓝一下再变回来
            runCatching { com.keyskin.app.ui.AccentTint.applyToWindow(this@MainActivity, row) }
            val holder = Holder(row)
            attachLongPress(holder)
            return holder
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            val row = holder.itemView
            row.tag = item.uid
            val thumb = row.findViewById<ImageView>(R.id.ivThumb)
            val title = row.findViewById<TextView>(R.id.tvKeyName)
            val cbEnabled = row.findViewById<CheckBox>(R.id.cbEnabled)
            val cbHidden = row.findViewById<CheckBox>(R.id.cbHidden)
            val cbLocked = row.findViewById<CheckBox>(R.id.cbLocked)

            val keyLabel = KeyItem.actionsSummary(item.actions)
            // 名字为空时只显示键码摘要，避免出现「1（1）」这种重复
            title.text = if (item.name.isBlank()) keyLabel else "${item.name}（$keyLabel）"
            thumb.setImageDrawable(
                ImageUtil.previewDrawable(
                    this@MainActivity,
                    item.normalPath,
                    160,
                    !KeyItem.resolve(item.pixelStyleMode, store.pixelStyle),
                ),
            )

            // 点预览图：当场看它“按下”的样子（有按下图就换图，没有就缩一下）
            thumb.setOnClickListener { previewPressed(thumb, item) }

            // 停用的行整体灰显（复选框本身保持正常，方便点回来）
            val contentAlpha = if (item.enabled) 1f else 0.4f
            thumb.alpha = contentAlpha
            title.alpha = contentAlpha

            // 先把上一轮绑定时挂着的监听摘掉再设值：
            // 列表复用同一个复选框，带着旧监听去 isChecked = ... 会触发上一个条目的回调，
            // 把别人的「启用」改回去（表现就是勾一下、一秒后又自己弹回原状）
            cbEnabled.setOnCheckedChangeListener(null)
            cbEnabled.isChecked = item.enabled
            cbEnabled.setOnCheckedChangeListener { _, checked ->
                updateItem(item.uid) { it.enabled = checked }
                // 就地更新这一行的灰显，不再整表重绘，避免复用视图时互相踩
                val a = if (checked) 1f else 0.4f
                thumb.alpha = a
                title.alpha = a
                lastEnabledFingerprint = enabledFingerprint(store.loadItems())
            }

            cbHidden.setOnCheckedChangeListener(null)
            cbHidden.isChecked = item.hidden
            cbHidden.setOnCheckedChangeListener { _, checked ->
                updateItem(item.uid) { it.hidden = checked }
            }

            cbLocked.setOnCheckedChangeListener(null)
            cbLocked.isChecked = item.locked
            cbLocked.setOnCheckedChangeListener { _, checked ->
                updateItem(item.uid) { it.locked = checked }
            }

            listOf<View>(cbEnabled, cbHidden, cbLocked).forEach { cb ->
                (cb.parent as? View)?.visibility = if (showChecks) View.VISIBLE else View.GONE
            }

            // 编辑模式：点整行是多选高亮，不进参数页；平时点整行进设置页
            if (showChecks && selected.contains(item.uid)) {
                row.setBackgroundResource(R.drawable.bg_row_selected)
                title.setTextColor(Palette.primary(this@MainActivity))
            } else {
                row.setBackgroundResource(R.drawable.bg_card_item)
                title.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.ink))
            }
            // 编辑态是「点选批量操作」，进二级页的箭头这时候没用，直接收起来，
            // 免得和「隐藏 / 锁定」两列勾选框挤在一起
            row.findViewById<android.widget.ImageView>(R.id.ivRowArrow)?.visibility =
                if (showChecks) View.GONE else View.VISIBLE
            row.setOnClickListener {
                if (showChecks) {
                    toggleSelected(item.uid, row)
                } else {
                    startActivity(
                        Intent(this@MainActivity, KeyEditActivity::class.java)
                            .putExtra(KeyEditActivity.EXTRA_UID, item.uid),
                    )
                }
            }
        }

        /**
         * 长按：交给系统判定（View 自己的长按），不再自己算 450ms 的触摸计时。
         * 自定义 setOnTouchListener 在旋转屏 / 嵌套滚动下容易收不到 ACTION_CANCEL 之外的干扰，
         * 表现就是「横屏一下之后怎么长按都没反应」，所以改用系统长按，最稳。
         */
        private fun attachLongPress(holder: Holder) {
            val view = holder.itemView
            view.isLongClickable = true
            // 系统在长按判定成功时自己会来一下 LONG_PRESS 触感，
            // 再叠上我们这一下短震就是「两下」，所以关掉系统那一下，只留可控的短震
            view.isHapticFeedbackEnabled = false
            view.setOnLongClickListener {
                val uid = (view.tag as? String)
                    ?: keyAdapter?.uidAt(holder.bindingAdapterPosition)
                    ?: return@setOnLongClickListener false
                if (!editMode) {
                    // 平时长按 = 立刻进编辑模式并选中这一颗；编辑状态下长按才是拖拽排序
                    runCatching { Haptics.buzz(this@MainActivity, 25) }
                    enterEditMode(preselectUid = uid)
                } else {
                    startKeyDrag(holder)
                }
                true
            }
        }

        inner class Holder(view: View) : RecyclerView.ViewHolder(view)
    }

    private fun dpOf(value: Float): Int =
        (value * resources.displayMetrics.density).toInt()
}
