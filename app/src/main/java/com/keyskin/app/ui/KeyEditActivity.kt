package com.keyskin.app.ui

import com.keyskin.app.data.Palette
import com.keyskin.app.data.I18n
import com.keyskin.app.Toasts
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import com.keyskin.app.ui.DialogKeeper
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.keyskin.app.R
import com.keyskin.app.data.ImageUtil
import com.keyskin.app.data.KeyItem
import com.keyskin.app.data.MappingAction
import com.keyskin.app.data.PendingEdit
import com.keyskin.app.data.KeyStore
import com.keyskin.app.data.EditDraft
import com.keyskin.app.overlay.OverlayService
import java.io.File

/**
 * 单个按键的设置页：名字、两张图、尺寸、透明度、锁定、像素风、振动，
 * 以及进入「编辑映射操作」的入口。
 */
class KeyEditActivity : ComponentActivity() {

    /** 状态绑定的「选择按键」弹窗：已经开着的时候连点不重复构建 */
    private var bindPickerDialog: AlertDialog? = null

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.keyskin.app.data.ThemeMode.wrap(com.keyskin.app.data.LocaleManager.wrap(newBase)))
    }

    companion object {
        const val EXTRA_UID = "extra_uid"
        /** 新建按键时落在哪个分组 */
        const val EXTRA_GROUP = "extra_group"

        /**
         * 选择按键弹窗里每行图标的后台解码线程。原来是逐张在点击那一帧解码，
         * 键一多主线程就被占住，表现成「按钮按下后卡着不回弹、弹窗迟迟不出来」。
         */
        private val iconLoader: java.util.concurrent.ExecutorService =
            java.util.concurrent.Executors.newSingleThreadExecutor()
        private val iconHandler = android.os.Handler(android.os.Looper.getMainLooper())
    }

    private lateinit var store: KeyStore
    private lateinit var item: KeyItem

    /** 从主页「新建按键」进来（没有 uid）：底部左侧是「取消」而不是「删除」 */
    private var isNewItem = false

    /** 走的是删除流程：已经删掉了，不能再按「未保存草稿」提示 */
    private var deleted = false

    /** 明确点了「取消」：这份草稿直接丢，回主页不弹未保存提示 */
    private var cancelled = false

    private lateinit var etName: EditText
    private lateinit var tvSizeLabel: TextView
    private lateinit var tvOpacityLabel: TextView
    private lateinit var ivNormal: ImageView
    private lateinit var ivPressed: ImageView
    private lateinit var sbSize: SeekBar
    private lateinit var sbOpacity: SeekBar
    private lateinit var cbLock: ToggleSwitch
    private lateinit var cbHidden: ToggleSwitch
    private lateinit var btnEditActions: android.view.View

    /** 当前要从哪一路选图（"normal" / "pressed"） */
    private var pendingSlot = "normal"
    /** 素材库里当前选中的那张：只点格子不写入，点「确定」才落盘；重建弹窗时也靠它回填 */
    private var libSelectedPath: String? = null

    /** 相册：交给系统相册（ACTION_PICK，真实相册界面） */
    private val pickGallery =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                result.data?.data?.let { copyImage(it, pendingSlot) }
            }
        }

    /** 文件：强制走文件管理器（DocumentsUI），不是相册 */
    private val pickFile =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                result.data?.data?.let { copyImage(it, pendingSlot) }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_key_edit)
        installBackBar()
        PredictiveBack.install(this)

        store = KeyStore(this)

        val uid = intent.getStringExtra(EXTRA_UID)
        isNewItem = uid == null
        // 二级页标题跟着入口走：主页点已有按键是「编辑按键」，点「新建按键」是「新建按键」
        findViewById<TextView>(R.id.tvPageTitle)?.text =
            getString(if (isNewItem) R.string.str_title_new_key else R.string.str_title_edit_key)
        item = if (uid != null) {
            // 从主页「继续编辑」回来时带着草稿；旋转重建则沿用内存里的这一份
            (PendingEdit.get(uid)?.also { PendingEdit.clear() })
                ?: EditDraft.find(uid)
                ?: store.loadItems().firstOrNull { it.uid == uid }
                ?: KeyItem(locked = false)
        } else {
            // 新建的键不落盘，改动只在内存草稿里；旋转重建时从草稿接着编辑
            EditDraft.peek()
                ?: KeyItem(locked = false, groupIndex = intent.getIntExtra(EXTRA_GROUP, 0).coerceAtLeast(0))
        }
        // 从这里开始整条按键进入编辑会话：本页和下面所有二级页都只改这份内存对象，
        // 点「保存」才写盘，任何一步没保存就退出都不会偷偷改动配置
        EditDraft.hold(item)

        etName = findViewById(R.id.etName)
        tvSizeLabel = findViewById(R.id.tvSizeLabel)
        tvOpacityLabel = findViewById(R.id.tvOpacityLabel)
        ivNormal = findViewById(R.id.ivNormal)
        ivPressed = findViewById(R.id.ivPressed)
        sbSize = findViewById(R.id.sbSize)
        sbOpacity = findViewById(R.id.sbOpacity)
        cbLock = findViewById(R.id.cbLock)
        cbHidden = findViewById(R.id.cbHidden)
        val cbVisualToggle = findViewById<ToggleSwitch>(R.id.cbVisualToggle)
        cbVisualToggle.isChecked = item.visualToggle
        cbVisualToggle.setOnCheckedChangeListener { _, checked ->
            item.visualToggle = checked
        }
        btnEditActions = findViewById(R.id.btnEditActions)

        etName.setText(item.name)
        setupBindBlock()
        refreshActionButton()
        ivNormal.setImageDrawable(ImageUtil.previewDrawable(this, item.normalPath, 512, !store.pixelStyle))
        ivPressed.setImageDrawable(ImageUtil.previewDrawable(this, item.pressedPath, 512, !store.pixelStyle))
        // 图片预览框和两颗「选择」按钮都只有一圈线：线色统一成未激活输入框那圈的墨色，
        // 别再用写死的 @color/ink（深色下是近白，跟带色相的墨不在一个调上）
        applyOutlineInk()

        sbSize.max = 380
        sbSize.progress = (item.sizeDp - 20).coerceIn(0, 380)
        tvSizeLabel.text = I18n.t("尺寸：{0}dp", item.sizeDp)
        tvSizeLabel.setOnClickListener { promptSizeDp() }
        sbSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                item.sizeDp = progress + 20
                tvSizeLabel.text = I18n.t("尺寸：{0}dp", item.sizeDp)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        cbLock.isChecked = item.locked
        cbLock.setOnCheckedChangeListener { _, checked ->
            item.locked = checked
        }
        cbHidden.isChecked = item.hidden
        cbHidden.setOnCheckedChangeListener { _, checked ->
            item.hidden = checked
        }
        // 是否启用：关掉就整颗键不出现、也不触发映射
        val cbEnabled = findViewById<ToggleSwitch>(R.id.cbEnabled)
        cbEnabled.isChecked = item.enabled
        cbEnabled.setOnCheckedChangeListener { _, checked ->
            item.enabled = checked
        }

        sbOpacity.max = 90
        sbOpacity.progress = (((item.opacity - 0.1f) * 100f).toInt()).coerceIn(0, 90)
        tvOpacityLabel.text = I18n.t("不透明度：{0}%", (item.opacity * 100).toInt())
        tvOpacityLabel.setOnClickListener { promptOpacity() }
        sbOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                item.opacity = (progress + 10) / 100f
                tvOpacityLabel.text = I18n.t("不透明度：{0}%", (item.opacity * 100).toInt())
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        findViewById<Button>(R.id.btnPickNormal).setOnClickListener {
            toast(I18n.t("选择正常态图片"))
            askImageSource(I18n.t("正常态图片"), "normal")
        }
        findViewById<Button>(R.id.btnPickPressed).setOnClickListener {
            toast(I18n.t("选择按下态图片"))
            askImageSource(I18n.t("按下态图片"), "pressed")
        }
        findViewById<android.view.View>(R.id.btnSave).setOnClickListener { save() }
        val btnDelete = findViewById<View>(R.id.btnDelete)
        val btnDeleteLabel = findViewById<TextView>(R.id.tvBtnDeleteLabel)
        val btnDeleteIcon = findViewById<android.widget.ImageView>(R.id.ivBtnDeleteIcon)
        if (isNewItem) {
            // 新建的键还没有落盘的东西可删，这颗按钮改成「取消」：中性描边 + 叉号，点了就退出
            btnDelete.setBackgroundResource(R.drawable.bg_btn_outline)
            btnDeleteLabel.text = I18n.t("取消")
            btnDeleteLabel.setTextColor(resources.getColor(R.color.ink, theme))
            btnDeleteLabel.setTypeface(null, android.graphics.Typeface.BOLD)
            btnDeleteIcon.setImageResource(R.drawable.ic_close_x)
            // 布局里给「删除」的图标上了 on_seal 色的 tint，改成「取消」后要撤掉，
            // 否则浅色模式下就是白图标压在透明底上，直接看不见
            btnDeleteIcon.imageTintList = null
            btnDelete.setOnClickListener {
                // 明确点「取消」：这份草稿直接丢掉，回主页不弹未保存提示
                cancelled = true
                finish()
            }
        } else {
            btnDelete.setOnClickListener { confirmDeleteItem() }
        }

        btnEditActions.setOnClickListener {
            // 进二级页一律不落盘：整条按键留在内存草稿里，映射操作页读的也是它
            EditDraft.hold(item)
            startActivity(
                Intent(this, MappingActionsActivity::class.java)
                    .putExtra(MappingActionsActivity.EXTRA_UID, item.uid),
            )
        }

        // 高级版：长按自动闪烁（按住期间在正常图/按下图之间来回切换）
        val blinkBlock = findViewById<View>(R.id.llBlinkBlock)
        val pro = KeyStore(this).proUnlocked
        if (pro) {
            blinkBlock.visibility = View.VISIBLE
            val cbBlink = findViewById<ToggleSwitch>(R.id.cbBlinkOnHold)
            val tvBlinkLabel = findViewById<TextView>(R.id.tvBlinkLabel)
            val sbBlink = findViewById<SeekBar>(R.id.sbBlink)
            cbBlink.isChecked = item.blinkOnHold
            cbBlink.setOnCheckedChangeListener { _, checked ->
                item.blinkOnHold = checked
                toast(if (checked) I18n.t("已开启长按闪烁") else I18n.t("已关闭长按闪烁"))
            }
            // 延迟 20~500ms，滑条进度 0..480 对应 20..500
            sbBlink.max = 480
            sbBlink.progress = (item.blinkIntervalMs.coerceIn(20, 500) - 20)
            tvBlinkLabel.text = I18n.t("闪烁延迟：{0}ms", item.blinkIntervalMs)
            // 点这行字可以直接用键盘输入延迟，滑条跟着同步
            tvBlinkLabel.setOnClickListener { promptBlinkMs() }
            sbBlink.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = progress + 20
                    item.blinkIntervalMs = value
                    tvBlinkLabel.text = I18n.t("闪烁延迟：{0}ms", value)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        } else {
            blinkBlock.visibility = View.GONE
        }

        val cbOpacityFollow = findViewById<ToggleSwitch>(R.id.cbOpacityFollow)
        cbOpacityFollow.isChecked = item.opacityFollowGlobal
        cbOpacityFollow.setOnCheckedChangeListener { _, checked ->
            item.opacityFollowGlobal = checked
        }

        bindModeSpinner(R.id.spPixelStyle, R.id.tvPixelStyleValue, item.pixelStyleMode) {
            item.pixelStyleMode = it
            refreshPreviews()
        }
        bindModeSpinner(
            R.id.spVibrate,
            R.id.tvVibrateValue,
            item.vibrateMode,
            listOf(I18n.t("跟随主页"), I18n.t("按住时振"), I18n.t("关闭")),
        ) {
            item.vibrateMode = it
        }
        findViewById<android.view.View>(R.id.btnVibrateSettings).setOnClickListener {
            // 同上：振动页也读这份内存草稿，不落盘
            EditDraft.hold(item)
            startActivity(
                Intent(this, VibrateActivity::class.java).putExtra(VibrateActivity.EXTRA_UID, item.uid),
            )
        }

        runCatching { DialogKeeper.restore(this) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        DialogKeeper.onSaveInstanceState(this)
    }

    override fun onResume() {
        super.onResume()
        // 从映射操作页 / 振动页回来：改动都写在同一份内存草稿上，刷一下按钮就行；
        // 读盘反而会把这次还没保存的改动盖回去
        refreshActionButton()
    }

    /** 高级版：状态绑定。勾上 + 选其它键（可多个），这边按下/弹起时那些键的画面状态跟着同步（只同步画面，不替它们出键码） */
    /** 尺寸数值：点标题用键盘输入；抽成方法，旋转重建后由 DialogKeeper 原样重弹（带回已输入的数字） */
    private fun promptSizeDp(typed: Int? = null) {
        NumberInput.show(
            this, I18n.t("尺寸（dp）"), 20, 400,
            typed ?: item.sizeDp,
            keeperKey = "keyedit.size",
            rebuild = { act, v -> (act as? KeyEditActivity)?.promptSizeDp(v) },
        ) { value ->
            sbSize.progress = (value - 20).coerceIn(0, 380)
            item.sizeDp = value
            tvSizeLabel.text = I18n.t("尺寸：{0}dp", value)
        }
    }

    /** 不透明度数值：同上 */
    private fun promptOpacity(typed: Int? = null) {
        NumberInput.show(
            this, I18n.t("不透明度（%）"), 10, 100,
            typed ?: (item.opacity * 100).toInt().coerceIn(10, 100),
            keeperKey = "keyedit.opacity",
            rebuild = { act, v -> (act as? KeyEditActivity)?.promptOpacity(v) },
        ) { value ->
            sbOpacity.progress = (value - 10).coerceIn(0, 90)
            item.opacity = value / 100f
            tvOpacityLabel.text = I18n.t("不透明度：{0}%", value)
        }
    }

    /** 长按闪烁延迟数值：同上（这两颗控件在高级版分支里现取） */
    private fun promptBlinkMs(typed: Int? = null) {
        val tvBlinkLabel = findViewById<TextView>(R.id.tvBlinkLabel)
        val sbBlink = findViewById<android.widget.SeekBar>(R.id.sbBlink)
        NumberInput.show(
            this, I18n.t("闪烁延迟（毫秒）"), 20, 500,
            typed ?: item.blinkIntervalMs,
            keeperKey = "keyedit.blink",
            rebuild = { act, v -> (act as? KeyEditActivity)?.promptBlinkMs(v) },
        ) { value ->
            item.blinkIntervalMs = value
            sbBlink.progress = (value - 20).coerceIn(0, 480)
            tvBlinkLabel.text = I18n.t("闪烁延迟：{0}ms", value)
        }
    }

    private fun setupBindBlock() {
        val block = findViewById<View>(R.id.llBindBlock)
        // 「选择按键」这一块单独放在卡片里，标准版也要一起收起来
        val pickBox = findViewById<View>(R.id.llBindPickBox)
        if (!store.proUnlocked) {
            block.visibility = View.GONE
            pickBox.visibility = View.GONE
            return
        }
        block.visibility = View.VISIBLE
        pickBox.visibility = View.VISIBLE
        val cbBind = findViewById<ToggleSwitch>(R.id.cbBindState)
        val btnPickBind = findViewById<TextView>(R.id.btnPickBind)
        val ivBindPreview = findViewById<android.widget.ImageView>(R.id.ivBindPreview)
        val density = resources.displayMetrics.density

        fun allItems(): MutableList<KeyItem> = store.loadItems()

        /** 按钮文案按宽度逐级收紧：全部名字 → 「左键 等 3 个」 → 「3 个」 */
        fun pickBindLabel(names: List<String>): String {
            val prefix = if (item.bindEnabled) I18n.t("已绑定：{0}") else I18n.t("按键：{0}")
            // 按钮本身是包住文字的胶囊，上限看布局里的 maxWidth=180dp，超过这个宽度才收紧
            val cap = (180 * density - btnPickBind.paddingLeft - btnPickBind.paddingRight).toFloat()
            val paint = btnPickBind.paint
            val full = I18n.t(prefix, names.joinToString("、"))
            if (paint.measureText(full) <= cap) return full
            val short = I18n.t(prefix, I18n.t("{0} 等 {1} 个", names.first(), names.size))
            if (paint.measureText(short) <= cap) return short
            return I18n.t(prefix, I18n.t("{0} 个", names.size))
        }

        fun refreshBindUi() {
            cbBind.isChecked = item.bindEnabled
            val picked = item.bindUids.filter { it.isNotBlank() }
            // 预览图只显示第一个：绑多个的时候不跟文案抢地方
            val boundPath = picked.firstOrNull()?.let { uid ->
                allItems().firstOrNull { it.uid == uid }?.normalPath
            }
            if (!boundPath.isNullOrBlank()) {
                ivBindPreview.setImageDrawable(
                    ImageUtil.previewDrawable(this@KeyEditActivity, boundPath, 96, !store.pixelStyle),
                )
                ivBindPreview.visibility = View.VISIBLE
            } else {
                ivBindPreview.setImageDrawable(null)
                ivBindPreview.visibility = View.GONE
            }
            btnPickBind.text = I18n.t("选择按键")
            if (picked.isNotEmpty()) {
                // 一次读盘把名字全取好：一个键读一次盘，键一多就是几十次 IO
                val loaded = allItems()
                val names = picked.map { uid ->
                    loaded.firstOrNull { it.uid == uid }?.let { KeyItem.displayName(it) }
                        ?: I18n.t("未命名按键")
                }
                // 可用宽度要等布局量完才知道，post 一帧再收紧
                btnPickBind.post { if (!isFinishing) btnPickBind.text = pickBindLabel(names) }
            }
        }
        refreshBindUi()

        cbBind.setOnCheckedChangeListener { _, checked ->
            item.bindEnabled = checked
            if (checked && item.bindUids.isEmpty()) {
                toast(I18n.t("请点「选择按键」选要绑定的按键"))
            } else if (!checked) {
                // 关掉绑定就等于放弃这些绑定：按钮回到「选择按键」，预览图也一起收掉
                item.bindUids = mutableListOf()
            }
            refreshBindUi()
        }

        // 按下 60ms 就缩到位（默认 90ms 在快速轻点时还没缩下去就松手了，看着像没有反馈）
        // 跟「功能操作」页那颗标准「选择按键」按钮同一套：整块胶囊自己可点，按下态交给背景
        // （手指按下去整块变暗、松手复原），不挂缩放动画 —— 缩放动画最容易在卡帧时冻在半路。
        // 以前只有文字那一小条能点，点图标 / 边框不算点，看着像「点了没反应」。
        pickBox.isClickable = true
        pickBox.isFocusable = true
        // 描边走 outline（浅色墨、深色近白），跟旁边两颗大白框「选择」按钮一套；
        // 原来用 primary_border，深色下这颗小胶囊是蓝框
        pickBox.background = pillRippleBackground(
            density,
            android.graphics.Color.TRANSPARENT,
            getColor(R.color.outline),
            Palette.ripple(this@KeyEditActivity),
        )

        /** 真正构建「选择要绑定的按键（可多选）」弹窗 */
        fun openBindPicker() {
            val all = allItems().filter { it.uid != item.uid }
            if (all.isEmpty()) {
                toast(I18n.t("还没有别的按键可以绑定"))
                return
            }
            val groupNames = store.groupNames()
            // 默认落在当前按键自己的分组；分组越界兜回第一组
            var group = item.groupIndex.takeIf { it in groupNames.indices }
                ?: groupNames.indices.firstOrNull() ?: -1
            // 待定勾选：切分组只换列表，勾上的状态跨组保留，点「保存」才写回
            val pending = item.bindUids.filter { uid -> all.any { it.uid == uid } }.toMutableList()
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                // 左右由外层 wrap 统一给 24dp，这里只管上下
                setPadding(0, (4 * density).toInt(), 0, (4 * density).toInt())
            }

            // 每次重建行递增一代：切分组后还没跑到的旧解码任务直接作废，别把后台队列堆满
            val buildGeneration = java.util.concurrent.atomic.AtomicInteger(0)

            fun buildRows(targetGroup: Int) {
                val generation = buildGeneration.incrementAndGet()
                container.removeAllViews()
                val targets = if (targetGroup < 0) all else all.filter { it.groupIndex == targetGroup }
                if (targets.isEmpty()) {
                    container.addView(TextView(this).apply {
                        text = I18n.t("这个组还没有按键可绑定")
                        textSize = 14f
                        setTextColor(resources.getColor(R.color.ink_hint, theme))
                        setPadding(0, (16 * density).toInt(), 0, (16 * density).toInt())
                    })
                    return
                }
                targets.forEachIndexed { index, target ->
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        minimumHeight = (50 * density).toInt()
                        setPadding(0, (9 * density).toInt(), 0, (9 * density).toInt())
                        // 跟主页一样的分割线；最后一行不带线，免得末尾多出一条悬空线
                        setBackgroundResource(
                            if (index == targets.lastIndex) R.drawable.bg_row_ripple
                            else R.drawable.bg_card_item,
                        )
                        isClickable = true
                    }
                    val box = android.widget.CheckBox(this).apply {
                        text = ""
                        setPadding(0, 0, 0, 0)
                        minWidth = 0
                        minimumWidth = 0
                        minHeight = 0
                        minimumHeight = 0
                        isChecked = pending.contains(target.uid)
                    }
                    // 勾选直接记进待定集合，切组重建行后按 uid 回填
                    box.setOnCheckedChangeListener { _, checked ->
                        if (checked) {
                            if (!pending.contains(target.uid)) pending.add(target.uid)
                        } else {
                            pending.remove(target.uid)
                        }
                    }
                    // 先把图标位置占好，图放到后台线程解码、回填：几十张图全在主线程
                    // 解码会把点击那一帧拖住（按钮卡在缩小态、弹窗不出现）
                    val icon = ImageView(this).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            (22 * density).toInt(),
                            (22 * density).toInt(),
                        ).apply {
                            marginStart = (4 * density).toInt()
                            marginEnd = (10 * density).toInt()
                        }
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    }
                    val iconPath = target.normalPath
                    val iconSmooth = !store.pixelStyle
                    val iconOwner = this@KeyEditActivity
                    iconLoader.execute {
                        if (generation != buildGeneration.get()) return@execute
                        val drawable = runCatching {
                            ImageUtil.previewDrawable(iconOwner, iconPath, 96, iconSmooth)
                        }.getOrNull()
                        iconHandler.post {
                            // 切分组会整段重建行，旧的 ImageView 已经从树上摘掉了就不再回填
                            if (!iconOwner.isFinishing && !iconOwner.isDestroyed && icon.parent != null) {
                                icon.setImageDrawable(drawable)
                            }
                        }
                    }
                    val name = TextView(this).apply {
                        text = KeyItem.displayName(target) + (if (target.enabled) "" else I18n.t("（未启用）"))
                        textSize = 15f
                        setTextColor(resources.getColor(R.color.text_primary, theme))
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    row.addView(box)
                    row.addView(icon)
                    row.addView(name)
                    row.setOnClickListener { box.isChecked = !box.isChecked }
                    container.addView(
                        row,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ),
                    )
                }
            }

            // 先按全量量一次，列表区高度定死，切分组时弹窗尺寸不跳
            buildRows(-1)
            val metrics = resources.displayMetrics
            container.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(
                    (metrics.widthPixels * 0.84f).toInt() - (40 * density).toInt(),
                    android.view.View.MeasureSpec.AT_MOST,
                ),
                android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED),
            )
            val listHeight = minOf(container.measuredHeight, (metrics.heightPixels * 0.40f).toInt())
            buildRows(group)

            val scroll = DragScrollView(this).apply {
                addView(
                    container,
                    android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
            val chipsHolder = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                // 上边 11dp：对齐系统列表弹窗的标题间距（原来是 6dp，比那个矮一截）
                setPadding(0, (11 * density).toInt(), 0, (2 * density).toInt())
            }
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                // 左右 24dp：胶囊条、复选框、分割线都从标题那条竖线开始
                setPadding((24 * density).toInt(), 0, (24 * density).toInt(), 0)
                addView(
                    chipsHolder,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ),
                )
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
                            // 再点一下当前这枚胶囊：先把这一组的键全勾上；再点一次取消全选。
                            // 只动这枚胶囊当前列表里的勾，别的组之前勾上的保留。
                            val uids = (if (picked < 0) all
                            else all.filter { it.groupIndex == picked }).map { it.uid }
                            if (uids.isEmpty()) return@groupChipBar
                            if (uids.all { pending.contains(it) }) {
                                pending.removeAll(uids)
                            } else {
                                pending.addAll(uids)
                            }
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

            val pickTitle = I18n.t("选择要绑定的按键（可多选）")
            bindPickerDialog = com.keyskin.app.ui.AccentDialog.Builder(this)
                .setTitle(pickTitle)
                .setView(wrap)
                .setPositiveButton(I18n.t("保存"), null)
                .setNegativeButton(I18n.t("取消"), null)
                .create()
            // 转屏后照原样弹回来（功能停用页那个早就接了，这里补齐）
            bindPickerDialog?.let { d ->
                // openBindPicker 是 setupBindBlock 里的局部函数，外面调不到：
                // 重建时直接点一下绑定框，走的是同一条路径（含「已经开着」的守卫）
                DialogKeeper.track(this, d, "keyedit.bindPicker") { act ->
                    act.findViewById<android.view.View>(R.id.llBindPickBox)?.performClick()
                }
            }
            bindPickerDialog?.setOnShowListener {
                bindPickerDialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                    // 保序：按列表顺序存，不按勾选顺序
                    val ordered = all.filter { it.uid in pending }.map { it.uid }.toMutableList()
                    item.bindUids = ordered
                    item.bindEnabled = ordered.isNotEmpty()
                    refreshBindUi()
                    toast(
                        if (ordered.isEmpty()) I18n.t("已取消全部绑定")
                        else I18n.t("已绑定 {0} 个按键", ordered.size),
                    )
                    bindPickerDialog?.dismiss()
                }
            }
            bindPickerDialog?.fitCard(this)
            bindPickerDialog?.show()
            bindPickerDialog?.apply { applyPillButtonStyle() }
            // 胶囊条、复选框、分割线统一从标题那条竖线开始（写死的 24dp 实测对不准）
            bindPickerDialog?.alignListToTitle(pickTitle, wrap)
        }

        pickBox.setOnClickListener {
            if (bindPickerDialog?.isShowing == true) return@setOnClickListener
            if (isFinishing || isDestroyed) return@setOnClickListener
            // 照标准按钮的做法：点击立刻建弹窗，不排延迟、不动缩放。
            // 行图标已经在后台线程解好，主线程只搭视图，按下去不可能被冻住。
            openBindPicker()
        }
    }

    /** 把预览框、'选择' 按钮的描边统一成当前墨色（跟未激活输入框同一种颜色） */
    private fun applyOutlineInk() {
        val ink = Palette.ink(this)
        val px = (1.2f * resources.displayMetrics.density).toInt().coerceAtLeast(1)
        for (v in listOf<View>(ivNormal, ivPressed)) {
            val d = (v.background?.mutate() as? android.graphics.drawable.GradientDrawable) ?: continue
            d.setStroke(px, ink)
            v.setTag(R.id.tag_no_stroke, true)
        }
        for (id in intArrayOf(R.id.btnPickNormal, R.id.btnPickPressed)) {
            val b = findViewById<Button>(id) ?: continue
            // 系统 Button 的 backgroundTint 会把整圈线染成白色，先摘掉再设描边
            b.backgroundTintList = null
            val rl = b.background as? android.graphics.drawable.RippleDrawable ?: continue
            // 描边在 RippleDrawable 的「内容层」，第 0 层通常是 @android:id/mask（水波纹遮罩）。
            // 以前按固定下标取 0，等于把描边画在遮罩上：真正的描边没被改到，遮罩反而多一圈硬边。
            for (i in 0 until rl.numberOfLayers) {
                if (rl.getId(i) == android.R.id.mask) continue
                val inner = rl.getDrawable(i) as? android.graphics.drawable.GradientDrawable ?: continue
                runCatching { inner.mutate() }
                inner.setStroke(px, ink)
            }
        }
    }

    private fun refreshActionButton() {
        findViewById<TextView>(R.id.tvEditActionsNote).text =
            if (item.actions.isEmpty()) I18n.t("还没挂操作，点进去添加") else I18n.t("共 {0} 条操作，按顺序执行", item.actions.size)
    }

    /**
     * 三态开关：跟随主页 / 开启 / 关闭。
     * 位置 0/1/2 对应 KeyItem.FOLLOW_GLOBAL / ON / OFF。
     *
     * [rowId] 是整行（点它弹菜单），[valueId] 是显示当前选项的那颗文字。
     * 不再用 Spinner：系统弹窗会按 Spinner 自身 padding 再算一次偏移，弹窗整体往右偏。
     */
    private fun bindModeSpinner(
        rowId: Int,
        valueId: Int,
        initial: Int,
        labels: List<String> = listOf(I18n.t("跟随主页"), I18n.t("开启"), I18n.t("关闭")),
        onChange: (Int) -> Unit,
    ) {
        val row = findViewById<View>(rowId)
        val value = findViewById<TextView>(valueId)
        val values = listOf(KeyItem.FOLLOW_GLOBAL, KeyItem.ON, KeyItem.OFF)
        var current = values.indexOf(initial).coerceAtLeast(0)

        fun render() {
            value.text = labels[current]
        }
        render()

        row.setOnClickListener {
            DropDownMenu.show(row, labels, current) { picked ->
                if (picked == current) return@show
                current = picked
                render()
                onChange(values[picked])
            }
        }
    }

    /** 相册：用系统媒体库的 ACTION_PICK，realme / ColorOS 会打开它自家相册 */
    private fun launchGallery() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).apply {
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            pickGallery.launch(intent)
        } catch (e: Throwable) {
            toast(I18n.t("没有找到可用的相册应用"))
        }
    }

    /**
     * 文件：ACTION_OPEN_DOCUMENT 并点名文件管理器（DocumentsUI），
     * 这样即便系统把图片类型默认分给相册，也不会被顶掉。
     */
    private fun launchFilePicker() {
        val base = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val documentsPackages = listOf(
            "com.google.android.documentsui",
            "com.android.documentsui",
            "com.android.filemanager",
        )
        for (pkg in documentsPackages) {
            val probe = Intent(base).setPackage(pkg)
            if (probe.resolveActivity(packageManager) != null) {
                pickFile.launch(probe)
                return
            }
        }

        try {
            pickFile.launch(base)
        } catch (e: Throwable) {
            toast(I18n.t("没有找到可用的文件管理器"))
        }
    }

    /** 选图来源：相册 还是 文件 */
    private fun askImageSource(title: String, slot: String) {
        // 三个来源各带一颗图标：相框（图库）/ 文件夹（文件）/ 键位条（素材库）
        val sourceLabels = arrayOf(
            I18n.t("从相册选择"), I18n.t("从文件选择"), I18n.t("从素材库选择"),
        )
        val sourceIcons = intArrayOf(
            R.drawable.ic_src_gallery, R.drawable.ic_src_file, R.drawable.ic_src_assets,
        )
        val sourceAdapter = object : android.widget.ArrayAdapter<String>(
            this, R.layout.item_dialog_icon, R.id.tvItemLabel, sourceLabels,
        ) {
            override fun getView(
                position: Int,
                convertView: android.view.View?,
                parent: android.view.ViewGroup,
            ): android.view.View {
                val row = super.getView(position, convertView, parent)
                row.findViewById<android.widget.ImageView>(R.id.ivItemIcon)
                    ?.setImageResource(sourceIcons[position])
                return row
            }
        }
        val cardDlg18 = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("{0}：从哪里选", title))
            .setAdapter(sourceAdapter) { _, which ->
                pendingSlot = slot
                when (which) {
                    0 -> launchGallery()
                    1 -> launchFilePicker()
                    else -> {
                        // 每次从「从哪里选」进来都是干净的未选状态；重建弹窗走的是另一条恢复路径，不清
                        libSelectedPath = null
                        showAssetLibrary(slot)
                    }
                }
            }
            .setNegativeButton(I18n.t("取消"), null)
            .create()
        DialogKeeper.track(this, cardDlg18, "keyedit.imageSource") { act ->
            (act as? KeyEditActivity)?.askImageSource(title, slot)
        }
        cardDlg18.fitCard(this)
        cardDlg18.show()
        cardDlg18?.apply { applyPillButtonStyle() }
    }

    /** 内置素材库：每行 3 个方格平铺，不显示名字，不支持增删；点格子只是选中，点「确定」才应用 */
    private fun showAssetLibrary(slot: String) {
        val assets = libraryAssets()
        val smooth = !KeyItem.resolve(item.pixelStyleMode, store.pixelStyle)

        val density = resources.displayMetrics.density
        val gap = (8 * density).toInt()
        // 素材图要铺满一屏看得清：跟「选择键码」弹窗共用同一个宽度常量
        val ratio = WIDE_CARD_RATIO
        // 左右 24dp 只是兜底值，弹窗显示后会按标题实测位置重设
        val padding = (24 * density).toInt()
        val columns = 3
        // 卡片里的可用宽度 = 屏宽 × 比例 − 卡片自身左右内边距（fitCard 各 10dp）
        // − 栅格左右内边距：按这个宽度一次把格子边长算准
        val gridW = (resources.displayMetrics.widthPixels * ratio).toInt() -
            (20 * density).toInt() - padding * 2
        // 每格四周各留 gap/4 的间距，相邻两格合起来正好是 gap
        val gapSlot = gap / 4
        // 边长按可用宽度等分；拿到标题真实位置后还会按新内边距修正一次
        val cellSide = ((gridW - columns * 2 * gapSlot) / columns)
            .coerceAtLeast((32 * density).toInt())
        val primary = Palette.primary(this)
        val primarySoft = Palette.softSurface(this)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // 上边 11dp（原来是 padding / 2 = 8dp），跟系统列表弹窗的标题间距对齐
            setPadding(padding, (11 * density).toInt(), padding, padding)
        }

        val cells = mutableListOf<Pair<ImageView, String>>()

        // 选中用跟主页编辑态同一套语言：浅主色底 + 主色描边；没选保持透明底 + 灰描边
        fun paintCell(cell: ImageView, assetPath: String) {
            val picked = assetPath == libSelectedPath
            cell.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 8f * density
                setColor(if (picked) primarySoft else 0x00000000)
                setStroke((1 * density).toInt(), if (picked) primary else 0x33888888)
            }
        }

        var libraryDialog: AlertDialog? = null
        assets.chunked(columns).forEach { chunk ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            chunk.forEach { assetPath ->
                val cell = ImageView(this)
                // 边长这里一次算准：原来是留 weight 等布局之后再 post 补高度，
                // 而 measure 那一刻格子高度还是 0，量出来的列表高度只有间距那么点，
                // 内容一显示就被裁掉（上一版「首行被切」就是这么来的）
                // 宽度交给 weight 均分：行总宽永远等于可用宽度，右侧不会凭空空出一块；
                // 高度先用估算值，布局完成后再按真实行宽校准成正方形
                cell.layoutParams = LinearLayout.LayoutParams(0, cellSide, 1f).apply {
                    setMargins(gapSlot, gapSlot, gapSlot, gapSlot)
                }
                cell.scaleType = ImageView.ScaleType.FIT_CENTER
                cell.setPadding(gap, gap, gap, gap)
                paintCell(cell, assetPath)
                cell.setImageDrawable(
                    ImageUtil.previewDrawableFromAsset(this, assetPath, smooth),
                )
                cell.contentDescription = I18n.t("素材")
                cell.isClickable = true
                cell.setOnClickListener {
                    // 只记选中并重画一格边框，写入留到「确定」
                    libSelectedPath = assetPath
                    cells.forEach { (c, p) -> paintCell(c, p) }
                }
                cells.add(cell to assetPath)
                row.addView(cell)
            }
            // 最后一行不满 3 个时补占位，保持格子大小一致
            repeat(columns - chunk.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, cellSide, 1f))
            }
            container.addView(row)
        }

        // 列表区固定占屏高 70%：内容少也保持这个高度（窗口上下才长到边），
        // 内容多就在框内滚动。之前取「内容高度 / 44% 屏高的较小值」，
        // 结果素材一多窗口就只长到屏幕中间，上下都是空的
        val listHeight = com.keyskin.app.ui.cardListHeight(this)

        val scroll = DragScrollView(this).apply {
            addView(container, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
            ))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, listHeight,
            )
        }
        // 标题下、按钮上各一条 hairline：内容是可滚的长表，不划线分不清哪一块能滚
        val lineColor = resources.getColor(R.color.hairline, theme)
        val lineH = (1 * density).toInt()
        val headLine = View(this).apply {
            setBackgroundColor(lineColor)
            // 标题下面先让出 10dp 再画线：之前线直接贴着「素材库」三个字
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, lineH)
                .apply { topMargin = (10 * density).toInt() }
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
        libraryDialog = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("素材库"))
            .setView(box)
            .setPositiveButton(I18n.t("确定")) { _, _ ->
                // 没选就什么都不写，直接关掉；选了才把素材复制进这个槽位
                val picked = libSelectedPath
                if (picked != null) copyAssetImage(picked, slot)
            }
            .setNegativeButton(I18n.t("取消"), null)
            .create()
        DialogKeeper.track(this, libraryDialog, "keyedit.library") { act ->
            (act as? KeyEditActivity)?.showAssetLibrary(slot)
        }
        libraryDialog.fitCard(this, ratio)
        libraryDialog.show()
        libraryDialog.applyPillButtonStyle()
        // 容器左边缘对齐标题后内边距会变（24dp → 实测值），格子边长得跟着缩一次，
        // 否则右边会多出十几 dp 溢出去
        container.post {
            val decor = libraryDialog?.window?.decorView ?: return@post
            val tv = findTitleViewForLibrary(decor, I18n.t("素材库")) ?: return@post
            val t = IntArray(2).also { tv.getLocationInWindow(it) }
            val c = IntArray(2).also { container.getLocationInWindow(it) }
            val left = t[0] - c[0]
            if (left > 0 && left != container.paddingLeft) {
                container.setPadding(left, container.paddingTop, left, container.paddingBottom)
            }
            // 宽度由 weight 均分，这里只把高度校准成跟真实格宽一样，保持正方形
            val realLeft = container.paddingLeft
            val usable = container.width - realLeft * 2
            if (usable <= 0) return@post
            val side = ((usable - columns * 2 * gapSlot) / columns)
                .coerceAtLeast((32 * density).toInt())
            if (side == cellSide) return@post
            cells.forEach { (cell, _) ->
                val lp = cell.layoutParams as? LinearLayout.LayoutParams ?: return@forEach
                if (lp.height != side) {
                    lp.height = side
                    cell.layoutParams = lp
                }
            }
            container.requestLayout()
        }
    }

    /** 标题查找：素材库要按实测位置反算格子宽度，所以单独留一份（DialogKeeper 重建时也能用） */
    private fun findTitleViewForLibrary(v: android.view.View, title: String): android.widget.TextView? {
        if (v is android.widget.TextView && v.id == android.R.id.title) return v
        if (v is android.widget.TextView && v.text?.toString() == title) return v
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) {
                findTitleViewForLibrary(v.getChildAt(i), title)?.let { return it }
            }
        }
        return null
    }

    /** 素材库：直接读 assets/library 里的全部 lib_XX.png，按编号排序（以后加图不用改代码） */
    private fun libraryAssets(): List<String> {
        val names = runCatching { assets.list("library")?.toList() }.getOrNull().orEmpty()
        return names
            .filter { it.startsWith("lib_") && it.endsWith(".png") }
            .sorted()
            .map { "library/$it" }
    }

    /** 把内置素材复制成这个键的图片，和相册/文件走的落盘流程完全一致 */
    private fun copyAssetImage(assetPath: String, suffix: String) {
        val dir = draftDir()
        val target = File(dir, "${item.uid}_$suffix.png")
        try {
            assets.open(assetPath).use { input ->
                target.outputStream().use { out -> input.copyTo(out) }
            }
        } catch (e: Throwable) {
            toast(I18n.t("素材导入失败：{0}", e.message))
            return
        }
        applyImageFile(target, suffix)
    }

    /** 预览按“这个键实际生效”的像素风来决定要不要平滑 */
    private fun refreshPreviews() {
        val smooth = !KeyItem.resolve(item.pixelStyleMode, store.pixelStyle)
        ivNormal.setImageDrawable(ImageUtil.previewDrawable(this, item.normalPath, 512, smooth))
        ivPressed.setImageDrawable(ImageUtil.previewDrawable(this, item.pressedPath, 512, smooth))
    }

    private fun save() {
        item.name = etName.text.toString().trim()
        item.locked = cbLock.isChecked
        item.hidden = cbHidden.isChecked
        item.enabled = findViewById<ToggleSwitch>(R.id.cbEnabled).isChecked
        item.visualToggle = findViewById<ToggleSwitch>(R.id.cbVisualToggle).isChecked
        item.opacityFollowGlobal = findViewById<ToggleSwitch>(R.id.cbOpacityFollow).isChecked

        // 映射操作 / 振动设置都改在同一份内存草稿里，不用再从盘上回读
        EditDraft.commitImages(filesDir, item)

        store.upsert(item)
        PendingEdit.clear()
        EditDraft.clear()
        OverlayService.reload()

        when {
            item.normalPath == null && !KeyItem.hasOutput(item.actions) ->
                toast(I18n.t("已保存（还没选图、也没有映射操作，浮层上暂时看不到它）"))
            item.normalPath == null ->
                toast(I18n.t("已保存（还没选图，浮层上暂时看不到它）"))
            !KeyItem.hasOutput(item.actions) ->
                toast(I18n.t("已保存（还没有能输出的映射操作）"))
            else ->
                toast(I18n.t("已保存"))
        }
        finish()
    }

    override fun onBackPressed() {
        finish()
    }

    /** 映射操作 / 振动设置也参与比对：它们改在同一份内存草稿上，盘上还是旧值 */
    private fun actionsSignature(actions: List<MappingAction>): String = actions.joinToString("/") { a ->
        listOf(
            a.id, a.kind, a.funcType, a.keyCode, a.startDelayMs, a.repeatMode, a.repeatCount,
            a.repeatIntervalMs, a.holdMode, a.funcRestoreOnSecondPress, a.name,
            a.funcTargets.joinToString(","),
        ).joinToString(":")
    }

    /**
     * 统计这一页会改的全部字段，映射操作与振动设置也算脏。
     * 基准永远是「已经保存的配置文件」，不是打开页面时的样子：
     * 所以「继续编辑」带着草稿回来、什么都没动又返回，也会再次提示。
     */
    private fun signatureOf(target: KeyItem): String = listOf(
        target.name, target.normalPath, target.pressedPath, target.sizeDp, target.opacity, target.enabled,
        target.locked, target.hidden, target.bindEnabled, target.bindUids.joinToString(","), target.visualToggle,
        target.pixelStyleMode, target.vibrateMode, target.blinkOnHold, target.blinkIntervalMs,
        target.opacityFollowGlobal,
        actionsSignature(target.actions),
        target.vibRepeatMode, target.vibDurationMs, target.vibStartDelayMs, target.vibRepeatCount,
        target.vibIntervalMs,
    ).joinToString("|")

    private fun storedItem(): KeyItem? = store.loadItems().firstOrNull { it.uid == item.uid }

    /**
     * 当前界面上的值（有些开关只改了控件状态、没写回 item，
     * 比如「锁定位置」，所以这里要直接读控件，不能只读 item）
     */
    private fun liveSignature(): String = listOf(
        etName.text.toString().trim(),
        item.normalPath,
        item.pressedPath,
        item.sizeDp,
        item.opacity,
        findViewById<ToggleSwitch>(R.id.cbEnabled).isChecked,
        cbLock.isChecked,
        cbHidden.isChecked,
        item.bindEnabled,
        item.bindUids.joinToString(","),
        findViewById<ToggleSwitch>(R.id.cbVisualToggle).isChecked,
        item.pixelStyleMode,
        item.vibrateMode,
        item.blinkOnHold,
        item.blinkIntervalMs,
        findViewById<ToggleSwitch>(R.id.cbOpacityFollow).isChecked,
        actionsSignature(item.actions),
        item.vibRepeatMode,
        item.vibDurationMs,
        item.vibStartDelayMs,
        item.vibRepeatCount,
        item.vibIntervalMs,
    ).joinToString("|")

    /** 和已保存的配置比：不一样就是有未保存的改动 */
    private fun hasUnsavedEdit(): Boolean {
        if (deleted) return false
        val stored = storedItem()
            ?: // 新建的键磁盘上还没有，就拿「全新按键」当基准：
               // 什么都没动等于没改动，不提示；真填了东西再提示
               if (isNewItem) return signatureOf(KeyItem(locked = false)) != liveSignature()
               else return false
        return signatureOf(stored) != liveSignature()
    }

    /**
     * 返回时不再弹窗、也不注册返回回调，预测动画照常播；
     * 真的改了没保存，就把这一份草稿交给主页，由主页在退回之后再问「放弃还是继续编辑」。
     */
    override fun onPause() {
        super.onPause()
        if (isFinishing) {
            // 真的改了却没保存：先把控件上的值回填进 item（名字只存在输入框里），
            // 再交给主页，由主页弹「放弃 / 继续编辑 / 保存」
            if (!deleted && !cancelled && hasUnsavedEdit()) {
                syncFieldsToItem()
                PendingEdit.hold(item)
            }
            // 退出编辑页（保存 / 取消 / 放弃都算）：内存草稿已经没用了
            EditDraft.clear()
        }
    }

    /** 控件是边点边写 item 的，但名字只在输入框里：交给主页「保存」前先回填一遍 */
    private fun syncFieldsToItem() {
        item.name = etName.text.toString().trim()
        item.locked = cbLock.isChecked
        item.hidden = cbHidden.isChecked
        item.enabled = findViewById<ToggleSwitch>(R.id.cbEnabled).isChecked
        item.visualToggle = findViewById<ToggleSwitch>(R.id.cbVisualToggle).isChecked
        item.opacityFollowGlobal = findViewById<ToggleSwitch>(R.id.cbOpacityFollow).isChecked
    }

    /** 删除按键前先确认：删了配置和图片一起没，不能撤回 */
    private fun confirmDeleteItem() {
        val dialog = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("删除这个按键？"))
            .setMessage(I18n.t("删掉后这个按键的配置和图片一起清空，撤销不了。"))
            .setPositiveButton(I18n.t("取消"), null)
            .setNegativeButton(I18n.t("删除")) { _, _ -> deleteItem() }
            .create()
        DialogKeeper.track(this, dialog, "keyedit.confirmDelete") { act ->
            (act as? KeyEditActivity)?.confirmDeleteItem()
        }
        dialog.fitCard(this)
        dialog.show()
        dialog.apply { applyPillButtonStyle(dangerButtons = setOf(AlertDialog.BUTTON_NEGATIVE)) }
    }

    private fun deleteItem() {
        deleted = true
        PendingEdit.clear()
        EditDraft.clear()
        store.delete(item.uid)
        File(filesDir, "images/${item.uid}_normal.png").delete()
        File(filesDir, "images/${item.uid}_pressed.png").delete()
        File(draftDir(), "${item.uid}_normal.png").delete()
        File(draftDir(), "${item.uid}_pressed.png").delete()
        OverlayService.reload()
        toast(I18n.t("已删除这个按键"))
        finish()
    }

    /**
     * 选图先落在草稿目录（draft_images），只有点「保存」才搬进 images/ 覆盖正式图。
     * 这样选了图直接返回不会偷偷生效，返回时也能正常提示有改动没保存。
     */
    private fun draftDir(): File = File(filesDir, "draft_images").apply { if (!exists()) mkdirs() }

    private fun copyImage(uri: Uri, suffix: String) {
        val dir = draftDir()
        val target = File(dir, "${item.uid}_$suffix.png")

        try {
            val input = contentResolver.openInputStream(uri)
                ?: throw IllegalStateException(I18n.t("无法读取图片"))
            input.use { source ->
                target.outputStream().use { out -> source.copyTo(out) }
            }
        } catch (e: Throwable) {
            toast(I18n.t("图片导入失败：{0}", e.message))
            return
        }

        applyImageFile(target, suffix)
    }

    /** 图片先落到草稿目录：只更新这一路路径和预览，点「保存」才搬进正式图片 */
    private fun applyImageFile(target: File, suffix: String) {
        if (suffix == "normal") {
            item.normalPath = target.absolutePath
            ivNormal.setImageDrawable(ImageUtil.previewDrawable(this, item.normalPath, 512, !store.pixelStyle))
        } else {
            item.pressedPath = target.absolutePath
            ivPressed.setImageDrawable(ImageUtil.previewDrawable(this, item.pressedPath, 512, !store.pixelStyle))
        }

        // 只换草稿路径，不落盘也不刷新浮层：必须点「保存」才真正生效
        toast(I18n.t("已更新图片，记得点“保存”"))
    }

    private fun toast(message: String) {
        Toasts.show(this, message)
    }
}
