package com.keyskin.app.ui

import com.keyskin.app.data.Palette
import com.keyskin.app.data.I18n
import com.keyskin.app.Toasts
import android.app.AlertDialog
import com.keyskin.app.ui.DialogKeeper
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.keyskin.app.R
import com.keyskin.app.data.KeyCatalog
import com.keyskin.app.data.KeyItem
import com.keyskin.app.data.KeyNames
import com.keyskin.app.data.KeyStore
import com.keyskin.app.data.EditDraft
import com.keyskin.app.data.MappingAction
import com.keyskin.app.overlay.OverlayService
import com.keyskin.app.overlay.RootInjector

/**
 * 单条映射操作的面板：输出的键码、开始延迟、重复、按住。
 */
class MappingActionEditActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.keyskin.app.data.ThemeMode.wrap(com.keyskin.app.data.LocaleManager.wrap(newBase)))
    }

    companion object {
        const val EXTRA_UID = "extra_action_uid"
        const val EXTRA_ACTION_ID = "extra_action_id"
        const val EXTRA_INDEX = "extra_action_index"
        /** 从「添加映射操作」进来的：底部左边那颗显示「取消」而不是「删除这条」 */
        const val EXTRA_IS_NEW = "extra_action_is_new"
    }

    private var initialHoldSelection = 0
    /** 从「添加映射操作」进来的这一条：没点保存就退出，要把它从列表里撤掉，别留一条空操作 */
    private var isNewAction = false
    /** 点过「保存」：退出时不再清理 */
    private var savedAction = false
    private lateinit var store: KeyStore
    private lateinit var item: KeyItem
    private lateinit var action: MappingAction

    private lateinit var etKeyCode: EditText
    private lateinit var tvKey: TextView
    private lateinit var etStartDelay: EditText
    private lateinit var etRepeatCount: EditText
    private lateinit var etRepeatInterval: EditText
    /** 下拉当前选中的位置（原来是 Spinner.selectedItemPosition，现在自己记） */
    private var repeatMode = 0
    private var holdMode = 0
    private lateinit var tvOutStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mapping_action_edit)
        installBackBar()
        try {
            bind()
        } catch (t: Throwable) {
            showError(t)
        }

        runCatching { DialogKeeper.restore(this) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        DialogKeeper.onSaveInstanceState(this)
    }

    /**
     * 下拉行：整行点了弹自绘菜单，左边贴齐这一行。
     * [rowId] 是整行，[valueId] 是显示当前选项的那颗文字。
     */
    private fun bindDropdown(
        rowId: Int,
        valueId: Int,
        labels: List<String>,
        initial: Int,
        onPick: (Int) -> Unit,
    ) {
        val row = findViewById<View>(rowId)
        val value = findViewById<TextView>(valueId)
        var current = initial.coerceIn(0, labels.size - 1)

        fun render() {
            value.text = labels[current]
        }
        render()

        row.setOnClickListener {
            DropDownMenu.show(row, labels, current) { picked ->
                if (picked == current) return@show
                current = picked
                render()
                onPick(picked)
            }
        }
    }

    private fun bind() {
        store = KeyStore(this)
        val uid = intent.getStringExtra(EXTRA_UID)
        val actionId = intent.getStringExtra(EXTRA_ACTION_ID)
        // 编辑会话优先：这一条按键现在住在内存草稿里
        val loaded = uid?.let { id -> EditDraft.find(id) ?: store.loadItems().firstOrNull { it.uid == id } }
        val indexExtra = intent.getIntExtra(EXTRA_INDEX, -1)
        val target = loaded?.actions?.firstOrNull { it.id == actionId }
            ?: loaded?.actions?.getOrNull(indexExtra)
        if (loaded == null || target == null) {
            Toasts.show(this, I18n.t("这条映射操作已经不存在了"))
            finish()
            return
        }
        item = loaded
        action = target

        val index = item.actions.indexOfFirst { it.id == action.id }
        findViewById<TextView>(R.id.tvPageTitle).text =
            I18n.t("映射操作 {0} / {1} · {2}", index + 1, item.actions.size, item.name.ifBlank { I18n.t("未命名按键") })

        findViewById<EditText>(R.id.etActionName).setText(action.name)
        etKeyCode = findViewById(R.id.etKeyCode)
        tvKey = findViewById(R.id.tvKey)
        etStartDelay = findViewById(R.id.etStartDelay)

        etRepeatCount = findViewById(R.id.etRepeatCount)
        etRepeatInterval = findViewById(R.id.etRepeatInterval)

        tvOutStatus = findViewById(R.id.tvOutStatus)

        if (action.keyCode > 0) etKeyCode.setText(action.keyCode.toString())
        refreshKeyLabel()
        etStartDelay.setText(action.startDelayMs.toString())
        etRepeatCount.setText(action.repeatCount.toString())
        etRepeatInterval.setText(action.repeatIntervalMs.toString())

        val pro = KeyStore(this).proUnlocked
        findViewById<View>(R.id.llRepeatBlock).visibility = if (pro) View.VISIBLE else View.GONE

        val repeatLabels = listOf(I18n.t("不重复"), I18n.t("重复固定次数"), I18n.t("按住期间一直重复"))
        // 下拉不再用系统 Spinner：跟编辑按键页同一套自绘弹窗（左边严格贴齐这一行）
        repeatMode = action.repeatMode.coerceIn(0, 2)
        bindDropdown(R.id.spRepeat, R.id.tvRepeatValue, repeatLabels, repeatMode) { picked ->
            repeatMode = picked
            applyRepeatFieldsVisibility()
        }
        applyRepeatFieldsVisibility()

        // 未解锁高级版时只有单发、长按、开关三种；连发备用选项属于高级功能
        val holdLabels = if (pro) {
            listOf(
                I18n.t("不按住（点一下即松开）"),
                I18n.t("按住直到松开（真长按，跑跳搭）"),
                I18n.t("按住直到再点一次（开关）"),
                I18n.t("按住期间连发（备用）"),
            )
        } else {
            listOf(
                I18n.t("不按住（点一下即松开）"),
                I18n.t("按住直到松开（真长按，跑跳搭）"),
                I18n.t("按住直到再点一次（开关）"),
            )
        }
        holdMode = when (action.holdMode) {
            KeyItem.HOLD_TOGGLE -> 2
            KeyItem.HOLD_SAFE -> if (pro) 3 else 1
            KeyItem.HOLD_NONE -> 0
            else -> 1
        }.coerceIn(0, holdLabels.size - 1)
        bindDropdown(R.id.spHold, R.id.tvHoldValue, holdLabels, holdMode) { picked ->
            holdMode = picked
        }
        initialHoldSelection = holdMode

        etKeyCode.setOnFocusChangeListener { _, _ -> refreshKeyLabel() }

        // 「选择键码列表」这颗胶囊照编辑按键页那个「选择按键」的做法：
        // 整块可点（以前只有文字那一小条能点），按下反馈交给系统 ripple，
        // 不再挂缩放动画 —— 缩放要在 UP 之后才回弹，弹窗一建出来那一帧就被打断，
        // 按钮就停在缩小态看着像卡住；ripple 由系统自己结束，不会卡。
        val keyListBox = findViewById<View>(R.id.llKeyListBox)
        keyListBox.isClickable = true
        keyListBox.isFocusable = true
        // 描边跟其它描边按钮一样走 outline：浅色是墨、深色是近白。
        // 之前用 primary_border，深色下整个框发蓝，跟旁边「测试」按钮的白框不搭
        keyListBox.background = pillRippleBackground(
            resources.displayMetrics.density,
            android.graphics.Color.TRANSPARENT,
            getColor(R.color.outline),
            Palette.ripple(this@MappingActionEditActivity),
        )
        keyListBox.setOnClickListener {
            if (keyCodeDialog?.isShowing == true) return@setOnClickListener
            if (isFinishing || isDestroyed) return@setOnClickListener
            // 跟标准按钮一样：点击立刻建弹窗，不排延迟、不动缩放
            showKeyCodeList()
        }
        findViewById<Button>(R.id.btnTestKey).setOnClickListener { testKey() }
        findViewById<android.view.View>(R.id.btnSaveAction).setOnClickListener { save() }
        // 新建的这条底部左边是「取消」（带边框），编辑已有的才是「删除这条」（红块）
        val isNew = intent.getBooleanExtra(EXTRA_IS_NEW, false)
        isNewAction = isNew
        val btnLeft = findViewById<View>(R.id.btnRemoveAction)
        val btnLeftLabel = findViewById<TextView>(R.id.tvBtnRemoveActionLabel)
        val btnLeftIcon = findViewById<android.widget.ImageView>(R.id.ivBtnRemoveActionIcon)
        if (isNew) {
            btnLeft.setBackgroundResource(R.drawable.bg_btn_outline)
            btnLeftLabel.text = I18n.t("取消")
            btnLeftLabel.setTextColor(getColor(R.color.ink))
            btnLeftIcon.setImageResource(R.drawable.ic_close_x)
            btnLeftIcon.imageTintList =
                android.content.res.ColorStateList.valueOf(getColor(R.color.ink))
            btnLeft.setOnClickListener {
                // 取消＝连这条新加的空操作一起撤掉
                item.actions.removeAll { it.id == action.id }
                persist()
                finish()
            }
        } else {
            btnLeft.setOnClickListener { removeAction() }
        }
    }

    /** 出错不再静默闪退：把真实异常摆到屏幕上，方便一眼定位 */
    private fun showError(t: Throwable) {
        val text = t.stackTraceToString()
        runCatching { java.io.File(filesDir, "crash_last.txt").writeText(text) }
        val cardDlg13 = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("映射操作页打开失败"))
            .setMessage(text.take(3000))
            .setNeutralButton(I18n.t("复制")) { _, _ ->
                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText(I18n.t("云键崩溃"), text))
                Toasts.show(this, I18n.t("已复制到剪贴板"))
            }
            .setPositiveButton(I18n.t("关闭")) { _, _ -> finish() }
            .create()
        DialogKeeper.track(this, cardDlg13, "mae.error") { act ->
            (act as? MappingActionEditActivity)?.showError(t)
        }
        cardDlg13.fitCard(this)
        cardDlg13.show()
        cardDlg13?.apply { applyPillButtonStyle() }
    }

    private fun refreshKeyLabel() {
        val code = etKeyCode.text.toString().toIntOrNull() ?: 0
        tvKey.text = if (code > 0) {
            I18n.t("当前：{0}（{1}）", code, KeyNames.of(code))
        } else {
            I18n.t("当前：不输出键码")
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /**
     * 重复模式选「不重复」时，重复次数和重复间隔都无意义，直接收起来；
     * 选「按住期间一直重复」时次数也没有意义，只留间隔。
     */
    private fun applyRepeatFieldsVisibility() {
        // repeatMode：0 不重复、1 重复固定次数、2 按住期间一直重复
        val showCount = repeatMode == 1
        val showInterval = repeatMode != 0
        findViewById<View>(R.id.etRepeatCount).visibility =
            if (showCount) View.VISIBLE else View.GONE
        findViewById<View>(R.id.etRepeatInterval).visibility =
            if (showInterval) View.VISIBLE else View.GONE
    }

    /**
     * 常用键码列表：点一下直接填进去。
     *
     * 这里不再去改窗口尺寸——之前对长列表弹窗改宽高会让窗口先在左上角出现、
     * 再被挪回屏幕中央，看起来像瞬移。改成只把「列表」本身的高度定死（屏幕 44%），
     * 超出就在框内滚动，窗口宽度沿用系统的默认宽度（比 72% 宽）。
     */
    private fun showKeyCodeList() {
        val keys = KeyCatalog.COMMON_KEYS.map { it.first to I18n.t(it.second) }
        val list = LinearLayout(this).apply {
        // 左右 24dp：跟标题文字同一条竖线，分割线也不再顶到卡片边
        setPadding(dp(24), 0, dp(24), 0)
    }
        list.orientation = LinearLayout.VERTICAL
        // 上边 11dp：跟系统列表弹窗的标题间距对齐（自绘容器自己不带这一段）
        list.setPadding(0, dp(11), 0, 0)
        val textColor = resources.getColor(R.color.text_primary, theme)
        val primaryColor = Palette.primary(this)
        // 分割线由行背景（bg_card_item 的底线）负责，不再需要单独取色

        // 单选 + 确认：点一下只是挑中，按「确认」才真的填进去。
        // 以前点一下就直接关窗口，长列表里很容易误触。
        val current = etKeyCode.text.toString().toIntOrNull()
        var pending = keys.firstOrNull { it.first == current }?.first ?: keys.first().first
        val radios = mutableListOf<android.widget.RadioButton>()
        val labels = mutableListOf<Pair<Int, TextView>>()

        fun paintRows() {
            labels.forEach { (code, tv) ->
                val on = code == pending
                tv.setTextColor(if (on) primaryColor else textColor)
                tv.setTypeface(if (on) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT)
            }
            radios.forEachIndexed { i, rb -> rb.isChecked = keys.getOrNull(i)?.first == pending }
        }

        fun select(code: Int) {
            pending = code
            paintRows()
        }

        keys.forEachIndexed { index, item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                // 跟「选择要绑定的按键」的行一个模子：同一个最小高、同一档上下行距
                minimumHeight = dp(50)
                setPadding(0, dp(9), 0, dp(9))
                // 行背景自带整行水波纹 + 底部 1dp 底线；最后一行只留波纹，末尾不会多一条悬空的线
                setBackgroundResource(
                    if (index == keys.lastIndex) R.drawable.bg_row_ripple
                    else R.drawable.bg_card_item,
                )
            }
            val label = TextView(this).apply {
                text = "${item.second}（${item.first}）"
                textSize = 15f
                setTextColor(textColor)
            }
            val radio = android.widget.RadioButton(this).apply {
                // 单选的圆圈只是指示，点哪儿都算点整行
                isClickable = false
                isFocusable = false
            }
            radios.add(radio)
            labels.add(item.first to label)
            // 圆圈放最左边（跟系统的单选列表同一套位置），文字区吃掉剩下的宽度
            row.addView(
                radio,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp(4) },
            )
            row.addView(
                label,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            row.setOnClickListener { select(item.first) }
            list.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            // 分割线已经画在行背景里（bg_card_item 的底线），这里不再单独加 View
        }
        paintRows()

        // 跟素材库弹窗一个尺寸：列表区固定占屏高 70%（内容少也撑住，内容多就在框内滚）
        val listHeight = com.keyskin.app.ui.cardListHeight(this)

        val scroll = DragScrollView(this)
        scroll.isFillViewport = false
        scroll.addView(list, android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        scroll.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, listHeight
        )
        // 跟素材库弹窗同一套：标题下、按钮上各一条 hairline，标题与线之间让 10dp
        val lineColor = getColor(R.color.hairline)
        val lineH = dp(1)
        val headLine = View(this).apply {
            setBackgroundColor(lineColor)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, lineH)
                .apply { topMargin = dp(10) }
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

        keyCodeDialog = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("选择一个键码"))
            .setView(box)
            .setNegativeButton(I18n.t("取消"), null)
            .setPositiveButton(R.string.confirm) { _, _ ->
                etKeyCode.setText(pending.toString())
                refreshKeyLabel()
            }
            .create()
        keyCodeDialog?.let { dlg ->
            DialogKeeper.track(this, dlg, "mae.keycode") { act ->
                (act as? MappingActionEditActivity)?.showKeyCodeList()
            }
        }
        // 跟素材库弹窗同一句调用：宽度也是同一个常量，两边一起变
        keyCodeDialog?.fitCard(this, WIDE_CARD_RATIO)
        keyCodeDialog?.show()
        keyCodeDialog?.applyPillButtonStyle()
        // 标题自己的内边距偏大，写死的 24dp 会整体偏左：显示后按标题实测位置补
        keyCodeDialog?.alignListToTitle(I18n.t("选择一个键码"), list)
    }

    /** 键码发送失败（多半是没开工作模式）；抽成方法，旋转重建后由 DialogKeeper 原样重弹 */
    private fun showNoWorkMode() {
        val dlg = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("未选择工作模式"))
            .setMessage(
                I18n.t("输出键码失败，请先在设置页开启 root 或 Shizuku 工作模式") +
                    "\n\n" + I18n.t("点击「修复」即跳转到设置页，建议先保存当前更改"),
            )
            .setNegativeButton(I18n.t("返回"), null)
            .setPositiveButton(I18n.t("修复")) { _, _ ->
                // 工作模式的两张胶囊在设置页：带上标记让主页直接翻到那一页。
                // 不结束本页，开完工作模式按返回还能回来接着填。
                startActivity(
                    android.content.Intent(
                        this,
                        com.keyskin.app.MainActivity::class.java,
                    ).putExtra("open_settings", true),
                )
            }
            .create()
        DialogKeeper.track(this, dlg, "mae.noWorkMode") { act ->
            (act as? MappingActionEditActivity)?.showNoWorkMode()
        }
        dlg.fitCard(this)
        dlg.show()
        dlg.applyPillButtonStyle()
    }

    private var keyCodeDialog: AlertDialog? = null

    private fun testKey() {
        val code = etKeyCode.text.toString().toIntOrNull() ?: 0
        if (code <= 0) {
            Toasts.show(this, I18n.t("先填一个键码（大于 0）"))
            return
        }
        Toasts.show(this, I18n.t("正在发送…"))
        Thread {
            val ok = RootInjector.ensureStarted(this)
            runOnUiThread {
                if (ok) {
                    RootInjector.tap(this, code)
                    Toasts.show(
                        this,
                        I18n.t("已发送 {0}（{1}）", code, KeyNames.of(code)),
                    )
                } else {
                    // 这条失败九成是没开工作模式（root 关着 / Shizuku 没连上）。
                    // 诊断原文照样记在 RootInjector 里，想看细节去主页的「诊断日志」，
                    // 不再把一串重复的 ERR 堆到弹窗里吓人。
                    showNoWorkMode()
                }
            }
        }.start()
    }

    private fun save() {
        val code = etKeyCode.text.toString().toIntOrNull()?.coerceAtLeast(0) ?: 0
        if (code <= 0) {
            Toasts.show(this, I18n.t("这个操作还没有键码，先填一个再保存"))
            return
        }
        action.name = findViewById<EditText>(R.id.etActionName).text.toString().trim()
        action.keyCode = code
        action.startDelayMs = etStartDelay.text.toString().toIntOrNull()?.coerceAtLeast(0) ?: 0
        val pro = KeyStore(this).proUnlocked
        // 高级版才写重复参数；标准版保留原值，解锁后原样恢复
        if (pro) {
            action.repeatMode = repeatMode
            action.repeatCount = etRepeatCount.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 3
            action.repeatIntervalMs = etRepeatInterval.text.toString().toIntOrNull()?.coerceAtLeast(10) ?: 100
        }
        val holdPos = holdMode
        if (pro || holdPos != initialHoldSelection) {
            action.holdMode = when (holdPos) {
                1 -> KeyItem.HOLD_UNTIL_RELEASE
                2 -> KeyItem.HOLD_TOGGLE
                3 -> KeyItem.HOLD_SAFE
                else -> KeyItem.HOLD_NONE
            }
        }

        if ((action.holdMode == KeyItem.HOLD_UNTIL_RELEASE || action.holdMode == KeyItem.HOLD_TOGGLE) &&
            RootInjector.channel.isEmpty()
        ) {
            Toasts.show(
                this,
                I18n.t("提示：当前还没走系统注入通道，长按可能退化成连发，先去主页点一次“检测 root”"),
                true,
            )
        }

        persist()
        savedAction = true
        Toasts.show(this, I18n.t("已保存"))
        finish()
    }

    /**
     * 新建的那一条是「先加进列表、再进面板」的：没点保存就退出去（返回箭头 / 系统返回 /
     * 取消），必须把它撤掉，否则列表里会凭空多一条键码为 0 的空操作。
     */
    override fun onPause() {
        super.onPause()
        if (isFinishing && isNewAction && !savedAction && ::item.isInitialized && ::action.isInitialized) {
            item.actions.removeAll { it.id == action.id }
            persist()
        }
    }

    private fun removeAction() {
        item.actions.removeAll { it.id == action.id }
        persist()
        finish()
    }

    private fun persist() {
        EditDraft.upsert(store, item)
        OverlayService.reload()
    }
}
