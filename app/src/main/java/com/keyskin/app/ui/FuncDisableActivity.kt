package com.keyskin.app.ui

import com.keyskin.app.data.I18n
import com.keyskin.app.Toasts
import android.app.AlertDialog
import com.keyskin.app.ui.DialogKeeper
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.keyskin.app.R
import com.keyskin.app.data.KeyItem
import com.keyskin.app.data.ImageUtil
import com.keyskin.app.data.KeyStore
import com.keyskin.app.data.EditDraft
import com.keyskin.app.data.MappingAction
import com.keyskin.app.overlay.OverlayService
import java.util.UUID

/**
 * 「功能操作：停用按键」配置页。
 * 选一批主页上的按键，按下这个键时把它们直接停用。
 */
class FuncDisableActivity : ComponentActivity() {

    /** 「选择…的按键」弹窗：已经开着的时候连点不重复构建 */
    private var pickerDialog: AlertDialog? = null

    /** 排着的「删完再重建已选列表」任务：等 ❌ 的按下 / 回弹播完再刷新，
     *  否则一删就整段重建，动画会被重建吃掉，看着像没有反馈 */
    private var pendingRemoveRefresh: Runnable? = null

    /** 选按键弹窗的图标解码队：几十张图排后台解，主线程只摆放，按下那一帧不会冻住 */
    private val iconLoader = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val iconHandler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onDestroy() {
        iconHandler.removeCallbacksAndMessages(null)
        iconLoader.shutdownNow()
        super.onDestroy()
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.keyskin.app.data.ThemeMode.wrap(com.keyskin.app.data.LocaleManager.wrap(newBase)))
    }

    companion object {
        const val EXTRA_UID = "extra_func_uid"
        const val EXTRA_ACTION_ID = "extra_func_action_id"
        const val EXTRA_FUNC_TYPE = "extra_func_type"
    }

    private lateinit var store: KeyStore
    private lateinit var item: KeyItem
    private var action: MappingAction = MappingAction()
    private var isNew = true
    private val selected = mutableSetOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_func_disable)
        installBackBar()

        store = KeyStore(this)
        val uid = intent.getStringExtra(EXTRA_UID)
        // 新建按键还没落盘时从内存草稿读
        // 编辑会话优先：这一条按键现在住在内存草稿里
        val loaded = uid?.let { id -> EditDraft.find(id) ?: store.loadItems().firstOrNull { it.uid == id } }
        if (loaded == null) {
            Toasts.show(this, I18n.t("这个按键已经不存在了"))
            finish()
            return
        }
        item = loaded

        val actionId = intent.getStringExtra(EXTRA_ACTION_ID).orEmpty()
        val existing = item.actions.firstOrNull { it.id == actionId }
        if (existing != null) {
            action = existing
            isNew = false
            selected.addAll(existing.funcTargets)
        } else {
            val funcType = intent.getIntExtra(EXTRA_FUNC_TYPE, MappingAction.FUNC_DISABLE_BUTTONS)
            action = MappingAction(
                id = UUID.randomUUID().toString(),
                keyCode = 0,
                kind = MappingAction.KIND_FUNC,
                funcType = funcType,
            )
            isNew = true
        }

        // 兼容老旧配置：kind=FUNC 但 funcType=0 的，按「停用按键」处理
        if (action.kind == MappingAction.KIND_FUNC && action.funcType == 0) {
            action.funcType = MappingAction.FUNC_DISABLE_BUTTONS
        }
        applyFuncTexts()
        findViewById<android.widget.EditText>(R.id.etFuncName).setText(action.name)

        val cbRestore = findViewById<ToggleSwitch>(R.id.cbFuncRestore)
        cbRestore.isChecked = action.funcRestoreOnSecondPress
        cbRestore.setOnCheckedChangeListener { _, checked ->
            action.funcRestoreOnSecondPress = checked
        }

        val btnPick = findViewById<Button>(R.id.btnFuncPick)
        btnPick.setOnClickListener {
            if (pickerDialog?.isShowing == true) return@setOnClickListener
            // 弹窗要逐行建视图、解码图标，都是主线程上的重活。先把按钮按回原尺寸，
            // 构建排到下一帧：否则按下态会卡着不回弹、弹窗也迟迟出不来。
            btnPick.animate().cancel()
            btnPick.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            // 等回弹播完再建弹窗，构建再慢也不会把按钮冻在缩小态
            btnPick.postDelayed({ if (!isFinishing && !isDestroyed) showPicker() }, 200)
        }
        // 新建＝「取消」（描边）；编辑已有的＝「删除」（红块），跟映射操作页同一套规则
        val btnCancel = findViewById<View>(R.id.btnFuncCancel)
        val btnCancelLabel = findViewById<TextView>(R.id.tvBtnFuncCancelLabel)
        val btnCancelIcon = findViewById<android.widget.ImageView>(R.id.ivBtnFuncCancelIcon)
        if (isNew) {
            btnCancelLabel.text = I18n.t("取消")
            btnCancelIcon.setImageResource(R.drawable.ic_close_x)
            btnCancel.setBackgroundResource(R.drawable.bg_btn_outline)
            btnCancelLabel.setTextColor(getColor(R.color.ink))
            btnCancel.setOnClickListener { finish() }
        } else {
            btnCancelLabel.text = I18n.t("删除")
            btnCancelIcon.setImageResource(R.drawable.ic_trash_outline_white)
            btnCancel.setBackgroundResource(R.drawable.bg_pill_seal)
            btnCancelLabel.setTextColor(getColor(R.color.on_seal))
            btnCancel.setOnClickListener {
                item.actions.removeAll { it.id == action.id }
                EditDraft.upsert(store, item)
                OverlayService.reload()
                finish()
            }
        }
        findViewById<View>(R.id.btnFuncOk).setOnClickListener { save() }
        refreshSelected()

        runCatching { DialogKeeper.restore(this) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        DialogKeeper.onSaveInstanceState(this)
    }

    /** 按功能类型切换页面上的标题、说明和复选框文案 */
    private fun applyFuncTexts() {
        val title: String
        val desc: String
        val toggle: String
        val toggleNote: String
        when (action.funcType) {
            MappingAction.FUNC_ENABLE_BUTTONS -> {
                title = I18n.t("功能操作：启用按键")
                desc = I18n.t("按下这个按键时，立刻把下面选中的按键重新启用（等于打开它们的「启用」）。")
                toggle = I18n.t("再次按下时停止启用")
                toggleNote = I18n.t("第二次按下把这次启用的按键重新停用")
            }
            MappingAction.FUNC_HIDE_BUTTONS -> {
                title = I18n.t("功能操作：隐身")
                desc = I18n.t("按下这个按键时，立刻把下面选中的按键设成隐身（看不见但仍能点）。")
                toggle = I18n.t("再次按下时恢复显示")
                toggleNote = I18n.t("第二次按下把这次隐身的按键取消隐身")
            }
            MappingAction.FUNC_SHOW_BUTTONS -> {
                title = I18n.t("功能操作：取消隐身")
                desc = I18n.t("按下这个按键时，立刻把下面选中的按键恢复显示（取消它们的隐身）。")
                toggle = I18n.t("再次按下时重新隐身")
                toggleNote = I18n.t("第二次按下把这次显示的按键重新隐身")
            }
            else -> {
                title = I18n.t("功能操作：停用按键")
                desc = I18n.t("按下这个按键时，立刻把下面选中的按键停用（等于取消它们的「启用」）。")
                toggle = I18n.t("再次按下时恢复")
                toggleNote = I18n.t("第二次按下把这次停用的按键重新启用")
            }
        }
        findViewById<TextView>(R.id.tvPageTitle).text = title
        findViewById<TextView>(R.id.tvFuncDesc).text = desc
        findViewById<TextView>(R.id.tvFuncRestoreText).text = toggle
        findViewById<TextView>(R.id.tvFuncRestoreNote).text = toggleNote
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun refreshSelected() {
        pendingRemoveRefresh?.let { task ->
            findViewById<View>(R.id.llFuncSelectedList)?.removeCallbacks(task)
            pendingRemoveRefresh = null
        }
        val tv = findViewById<TextView>(R.id.tvFuncSelected)
        tv.text = if (selected.isEmpty()) I18n.t("已选：还没选") else I18n.t("已选：{0} 个", selected.size)

        // 下方白区把已选的按键按分组分段列出来，方便核对 / 单个移除
        val list = findViewById<LinearLayout>(R.id.llFuncSelectedList)
        list.removeAllViews()
        val items = store.loadItems()
        val groupNames = store.groupNames()
        val ordered = selected.toList().sortedBy { uid ->
            items.indexOfFirst { it.uid == uid }.let { if (it < 0) Int.MAX_VALUE else it }
        }

        fun addKeyRow(uid: String) {
            val key = items.firstOrNull { it.uid == uid }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, 12, 0, 12)
                // 每行都带底边线（含最后一行），跟主页列表同一套
                setBackgroundResource(R.drawable.bg_card_item)
            }
            val icon = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(10) }
                scaleType = ImageView.ScaleType.FIT_CENTER
                key?.let { k ->
                    ImageUtil.previewDrawable(this@FuncDisableActivity, k.normalPath, 96, !store.pixelStyle)
                        ?.let { setImageDrawable(it) }
                }
            }
            val name = TextView(this).apply {
                text = key?.name?.takeIf { it.isNotBlank() } ?: I18n.t("（已删除的按键）")
                textSize = 14f
                setTextColor(resources.getColor(R.color.text_primary, theme))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val remove = ImageView(this).apply {
                setImageResource(R.drawable.ic_close_small)
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = I18n.t("移除")
                // 左留 12dp 保住点击区，右归零让图标跟下方卡片边缘对齐
                setPadding(dp(12), dp(8), 0, dp(8))
                isClickable = true
                setOnClickListener {
                    selected.remove(uid)
                    // 先让缩小 / 回弹播完（约 0.26 秒）再重建列表，
                    // 否则点下去那一行立刻消失，动画一帧都看不见
                    pendingRemoveRefresh?.let { removeCallbacks(it) }
                    val task = Runnable {
                        pendingRemoveRefresh = null
                        refreshSelected()
                    }
                    pendingRemoveRefresh = task
                    postDelayed(task, 260)
                }
                // 按下 60ms 就缩到位：小图标缩得太慢会看着像没反应
                attachPressScale(0.94f, 60)
            }
            row.addView(icon)
            row.addView(name)
            row.addView(remove)
            list.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        // 每段先一行组名 + 数量，空组不出小标题
        ordered.groupBy { uid -> items.firstOrNull { it.uid == uid }?.groupIndex ?: 0 }
            .entries.sortedBy { it.key }
            .forEach { (groupIndex, uids) ->
                val header = TextView(this).apply {
                    text = KeyStore.displayGroupName(groupNames.getOrElse(groupIndex) { "" }) +
                        "  ·  " + I18n.t("{0} 个按键", uids.size)
                    textSize = 12.5f
                    setTextColor(resources.getColor(R.color.ink_secondary, theme))
                    setPadding(0, dp(8), 0, dp(2))
                }
                list.addView(
                    header,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ),
                )
                uids.forEach { addKeyRow(it) }
            }
    }

    private fun nameList(uids: Collection<String>): List<String> {
        val items = store.loadItems()
        return uids.mapNotNull { id ->
            items.firstOrNull { it.uid == id }?.name?.takeIf { it.isNotBlank() }
        }
    }

    /** 弹窗标题跟着功能类型走：四种功能选的是不同的按键，写死「停用」会误导 */
    private fun pickerTitle(): String = when (action.funcType) {
        MappingAction.FUNC_ENABLE_BUTTONS -> I18n.t("选择要启用的按键（可多选）")
        MappingAction.FUNC_HIDE_BUTTONS -> I18n.t("选择要隐身的按键（可多选）")
        MappingAction.FUNC_SHOW_BUTTONS -> I18n.t("选择要取消隐身的按键（可多选）")
        else -> I18n.t("选择要停用的按键（可多选）")
    }

    private fun showPicker() {
        val all = store.loadItems()
        if (all.isEmpty()) {
            Toasts.show(this, I18n.t("还没有别的按键"))
            return
        }
        val groupNames = store.groupNames()
        // 默认落在这个按键自己的分组；分组越界（导入 / 删组之后）兜回第一组
        var group = item.groupIndex.takeIf { it in groupNames.indices } ?: groupNames.indices.firstOrNull() ?: -1
        // 待定勾选：切分组只换列表，勾上的状态跨组保留，点「确认」才写回 selected
        val pending = selected.toMutableSet()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // 左右由外层 wrap 统一给 24dp，这里只管上下
            setPadding(0, dp(4), 0, dp(4))
        }

        // 每次重建行递增一代：切分组后还没跑到的旧解码任务直接作废，别把后台队列堆满
        val buildGeneration = java.util.concurrent.atomic.AtomicInteger(0)

        fun buildRows(targetGroup: Int) {
            val generation = buildGeneration.incrementAndGet()
            container.removeAllViews()
            val items = if (targetGroup < 0) all else all.filter { it.groupIndex == targetGroup }
            if (items.isEmpty()) {
                container.addView(TextView(this).apply {
                    text = I18n.t("这个组还没有按键")
                    textSize = 14f
                    setTextColor(resources.getColor(R.color.ink_hint, theme))
                    setPadding(0, dp(16), 0, dp(16))
                })
                return
            }
            items.forEachIndexed { index, key ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    minimumHeight = dp(50)
                    setPadding(0, dp(9), 0, dp(9))
                    // 跟主页一样的分割线；最后一行不带线，免得末尾多出一条悬空线
                    setBackgroundResource(
                        if (index == items.lastIndex) R.drawable.bg_row_ripple
                        else R.drawable.bg_card_item,
                    )
                    isFocusable = true
                }
                val cb = CheckBox(this).apply {
                    text = ""
                    isChecked = pending.contains(key.uid)
                    setPadding(0, 0, 0, 0)
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = 0
                    minimumHeight = 0
                }
                // 勾选直接记进待定集合，切组重建行后按 uid 回填
                cb.setOnCheckedChangeListener { _, checked ->
                    if (checked) pending.add(key.uid) else pending.remove(key.uid)
                }
                val icon = ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                        marginStart = dp(4)
                        marginEnd = dp(10)
                    }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                // 跟编辑按键页那个选按键弹窗同一套：图排后台解，主线程只摆放
                val iconPath = key.normalPath
                val iconSmooth = !store.pixelStyle
                iconLoader.execute {
                    if (buildGeneration.get() != generation) return@execute
                    val drawable = runCatching {
                        ImageUtil.previewDrawable(this@FuncDisableActivity, iconPath, 96, iconSmooth)
                    }.getOrNull()
                    iconHandler.post {
                        if (isFinishing || isDestroyed) return@post
                        if (buildGeneration.get() != generation) return@post
                        icon.setImageDrawable(drawable)
                    }
                }
                val label = TextView(this).apply {
                    text = KeyItem.displayName(key) + if (key.enabled) "" else I18n.t("（已停用）")
                    textSize = 15f
                    setTextColor(resources.getColor(R.color.text_primary, theme))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                row.addView(cb)
                row.addView(icon)
                row.addView(label)
                row.isClickable = true
                row.setOnClickListener { cb.isChecked = !cb.isChecked }
                container.addView(
                    row,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
        }

        // 先按全量量一遍：列表区高度定死为「不超过屏高 40%」，切分组时弹窗不忽大忽小
        val metrics = resources.displayMetrics
        buildRows(-1)
        container.measure(
            View.MeasureSpec.makeMeasureSpec(
                (metrics.widthPixels * 0.84f).toInt() - dp(40),
                View.MeasureSpec.AT_MOST,
            ),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val listHeight = minOf(container.measuredHeight, (metrics.heightPixels * 0.40f).toInt())
        buildRows(group)

        val scroll = DragScrollView(this).apply {
            addView(container, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
            ))
        }
        val chipsHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // 上边 11dp：对齐系统列表弹窗的标题间距（原来是 6dp，比那个矮一截）
            setPadding(0, dp(11), 0, dp(2))
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // 左右 24dp：胶囊条、复选框、分割线都从标题那条竖线开始
            setPadding(dp(24), 0, dp(24), 0)
            addView(chipsHolder, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
            addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, listHeight))
        }

        fun renderChips() {
            chipsHolder.removeAllViews()
            chipsHolder.addView(
                groupChipBar(this, groupNames, group) { picked ->
                    if (picked != group) {
                        group = picked
                        buildRows(picked)
                        renderChips()
                    } else {
                        // 再点当前这枚胶囊：先把这一组的键全勾上；再点一次取消全选。
                        // 只动这枚胶囊当前列表里的勾，别的组之前勾上的保留。
                        val uids = (if (picked < 0) all
                        else all.filter { it.groupIndex == picked }).map { it.uid }
                        if (uids.isEmpty()) return@groupChipBar
                        if (uids.all { pending.contains(it) }) pending.removeAll(uids) else pending.addAll(uids)
                        buildRows(picked)
                    }
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        renderChips()

        val cardDlg12 = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(pickerTitle())
            .setView(wrap)
            .setPositiveButton(I18n.t("确认")) { _, _ ->
                selected.clear()
                selected.addAll(pending)
                refreshSelected()
            }
            .setNegativeButton(I18n.t("取消"), null)
            .create()
        pickerDialog = cardDlg12
        DialogKeeper.track(this, cardDlg12, "func.picker") { act ->
            (act as? FuncDisableActivity)?.showPicker()
        }
        cardDlg12.fitCard(this)
        cardDlg12.show()
        cardDlg12.applyPillButtonStyle()
        // 胶囊条、复选框、分割线统一从标题那条竖线开始（写死的 24dp 实测对不准）
        cardDlg12.alignListToTitle(pickerTitle(), wrap)
    }

    private fun save() {
        if (selected.isEmpty()) {
            // 空选提示也跟着功能类型走，别再一律说「停用」
            val hint = when (action.funcType) {
                MappingAction.FUNC_ENABLE_BUTTONS -> I18n.t("还没选要启用的按键")
                MappingAction.FUNC_HIDE_BUTTONS -> I18n.t("还没选要隐身的按键")
                MappingAction.FUNC_SHOW_BUTTONS -> I18n.t("还没选要取消隐身的按键")
                else -> I18n.t("还没选要停用的按键")
            }
            Toasts.show(this, hint)
            return
        }
        action.name = findViewById<android.widget.EditText>(R.id.etFuncName).text.toString().trim()
        action.kind = MappingAction.KIND_FUNC
        action.keyCode = 0
        action.funcTargets = selected.toMutableList()

        // 优先拿内存草稿：盘上那份不含这次编辑里别处的改动，读它会覆盖掉
        val latest = EditDraft.find(item.uid) ?: store.loadItems().firstOrNull { it.uid == item.uid }
        if (latest != null) {
            val index = latest.actions.indexOfFirst { it.id == action.id }
            if (index >= 0) latest.actions[index] = action else latest.actions.add(action)
            EditDraft.upsert(store, latest)
        } else {
            item.actions.add(action)
            EditDraft.upsert(store, item)
        }
        OverlayService.reload()
        Toasts.show(this, if (isNew) I18n.t("已添加功能操作") else I18n.t("已保存功能操作"))
        finish()
    }
}
