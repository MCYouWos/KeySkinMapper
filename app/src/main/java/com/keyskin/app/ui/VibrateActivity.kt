package com.keyskin.app.ui

import com.keyskin.app.data.I18n
import com.keyskin.app.Toasts
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.keyskin.app.R
import com.keyskin.app.data.KeyItem
import com.keyskin.app.data.KeyStore
import com.keyskin.app.data.EditDraft
import com.keyskin.app.overlay.Haptics
import com.keyskin.app.overlay.OverlayService

/**
 * 单个按键的振动设置：振多久、开始延迟、振动方式、次数、间隔。
 * 和“输出键码”那套是分开的，这里没有长按，只有重复。
 */
class VibrateActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.keyskin.app.data.ThemeMode.wrap(com.keyskin.app.data.LocaleManager.wrap(newBase)))
    }

    companion object {
        const val EXTRA_UID = "extra_vib_uid"

        /** 试振用的临时标识，和真实按键的 uid 分开 */
        private const val PREVIEW_UID = "preview"
    }

    private lateinit var store: KeyStore
    private lateinit var item: KeyItem

    private lateinit var cbEnable: ToggleSwitch
    private lateinit var etDuration: EditText
    private lateinit var etStartDelay: EditText
    /** 下拉当前选中的位置（原来是 Spinner.selectedItemPosition，现在自己记） */
    private var vibRepeatMode = 0
    /** 进来时的六个振动字段：这个页面的开关是边点边写 item 的，取消要能退回原样 */
    private var savedVib: IntArray? = null
    private lateinit var etCount: EditText
    private lateinit var rowCount: View
    private lateinit var etInterval: EditText
    private lateinit var tvSummary: TextView
    private lateinit var tvDurationHint: TextView

    private val repeatLabels = listOf(
        I18n.t("只振一下"),
        I18n.t("振固定次数"),
        I18n.t("按住期间一直振"),
        I18n.t("按住期间一直振，再点一次停"),
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_vibrate_edit)
        installBackBar()

        store = KeyStore(this)
        val uid = intent.getStringExtra(EXTRA_UID)
        // 编辑会话优先：这一条按键现在住在内存草稿里
        val loaded = uid?.let { id -> EditDraft.find(id) ?: store.loadItems().firstOrNull { it.uid == id } }
        if (loaded == null) {
            Toasts.show(this, I18n.t("这个按键已经不存在了"))
            finish()
            return
        }
        item = loaded
        savedVib = intArrayOf(
            item.vibrateMode, item.vibRepeatMode, item.vibDurationMs,
            item.vibStartDelayMs, item.vibRepeatCount, item.vibIntervalMs,
        )

        cbEnable = findViewById(R.id.cbVibEnable)
        etDuration = findViewById(R.id.etVibDuration)
        etStartDelay = findViewById(R.id.etVibStartDelay)

        etCount = findViewById(R.id.etVibCount)
        rowCount = findViewById(R.id.rowVibCount)
        etInterval = findViewById(R.id.etVibInterval)
        tvSummary = findViewById(R.id.tvVibSummary)
        tvDurationHint = findViewById(R.id.tvVibDurationHint)

        findViewById<TextView>(R.id.tvPageTitle).text = I18n.t("振动设置 · {0}", item.name.ifBlank { I18n.t("未命名按键") })

        cbEnable.isChecked = item.vibrateMode != KeyItem.OFF
        cbEnable.setOnCheckedChangeListener { _, checked ->
            item.vibrateMode = if (checked) KeyItem.ON else KeyItem.OFF
            refreshSummary()
        }

        if (item.vibDurationMs > 0) etDuration.setText(item.vibDurationMs.toString())
        tvDurationHint.text = I18n.t("留空 = 跟随主页的振动时长（现在 {0}ms）", store.vibrateMs)

        etStartDelay.setText(item.vibStartDelayMs.toString())
        etCount.setText(item.vibRepeatCount.toString())
        etInterval.setText(item.vibIntervalMs.toString())

        findViewById<View>(R.id.llVibRepeatBlock).visibility = View.VISIBLE

        // 下拉不再用系统 Spinner：跟编辑按键页同一套自绘弹窗
        vibRepeatMode = item.vibRepeatMode.coerceIn(0, repeatLabels.size - 1)
        bindDropdown(R.id.spVibRepeat, R.id.tvVibRepeatValue, repeatLabels, vibRepeatMode) { picked ->
            vibRepeatMode = picked
            item.vibRepeatMode = picked
            rowCount.visibility = if (picked == 1) View.VISIBLE else View.GONE
            refreshSummary()
        }
        rowCount.visibility = if (item.vibRepeatMode == 1) View.VISIBLE else View.GONE

        findViewById<Button>(R.id.btnVibTry).setOnClickListener { tryVibrate() }
        findViewById<android.view.View>(R.id.btnVibSave).setOnClickListener { save() }
        findViewById<android.view.View>(R.id.btnVibCancel).setOnClickListener { cancel() }

        refreshSummary()
    }

    /**
     * 下拉行：整行点了弹自绘菜单（跟编辑按键页同一套），左边贴齐这一行。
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

    private fun collectValues() {
        item.vibrateMode = if (cbEnable.isChecked) KeyItem.ON else KeyItem.OFF
        item.vibDurationMs = etDuration.text.toString().toIntOrNull()?.coerceIn(1, 1000) ?: -1
        item.vibStartDelayMs = etStartDelay.text.toString().toIntOrNull()?.coerceAtLeast(0) ?: 0
        item.vibRepeatCount = etCount.text.toString().toIntOrNull()?.coerceIn(1, 9999) ?: 3
        item.vibIntervalMs = etInterval.text.toString().toIntOrNull()?.coerceAtLeast(10) ?: 50
    }

    private fun refreshSummary() {
        collectValues()
        val duration = if (item.vibDurationMs > 0) item.vibDurationMs else store.vibrateMs
        val mode = when (item.vibRepeatMode) {
            1 -> I18n.t("固定振 {0} 次，间隔 {1}ms", item.vibRepeatCount, item.vibIntervalMs)
            2 -> I18n.t("按住期间每 {0}ms 振一次，松手停", item.vibIntervalMs)
            3 -> I18n.t("按住期间一直振，再点一次停")
            else -> I18n.t("只振一下")
        }
        tvSummary.text = if (!cbEnable.isChecked) {
            I18n.t("现在只震主页那一下（按下瞬间）；勾上开关可让按住期间也按下面设置振")
        } else {
            I18n.t("当前：延迟 {0}ms → 振 {1}ms，{2}", item.vibStartDelayMs, duration, mode)
        }
    }

    private fun tryVibrate() {
        collectValues()
        if (!cbEnable.isChecked) {
            Toasts.show(this, I18n.t("先勾上“按住期间按下面的设置振动”"))
            return
        }
        // 已经在试振：再点一次就当“停止”，避免按住式一直振个不停
        if (Haptics.isRunning(PREVIEW_UID)) {
            Haptics.stop(PREVIEW_UID)
            Toasts.show(this, I18n.t("已停止振动"))
            return
        }

        val duration = if (item.vibDurationMs > 0) item.vibDurationMs else store.vibrateMs
        Haptics.play(
            PREVIEW_UID,
            this,
            duration,
            item.vibStartDelayMs,
            item.vibRepeatMode,
            item.vibRepeatCount,
            item.vibIntervalMs,
        )
        Toasts.show(this, I18n.t("正在试振动；再点一次“试一下”就停"))
    }

    /** 返回箭头 / 系统返回都等于「取消」：把这几个振动字段退回进来时的值 */
    override fun onBackPressed() {
        cancel()
    }

    override fun onPause() {
        super.onPause()
        // 离开这个页面（返回上一级 / 切后台）就停掉试振，别让它一直振
        Haptics.stop(PREVIEW_UID)
    }

    override fun onDestroy() {
        Haptics.stop(PREVIEW_UID)
        super.onDestroy()
    }

    /** 取消：把进来时的值写回这条（新建按键时 item 就是编辑页的内存草稿，不回滚等于没取消） */
    private fun cancel() {
        savedVib?.let { v ->
            item.vibrateMode = v[0]
            item.vibRepeatMode = v[1]
            item.vibDurationMs = v[2]
            item.vibStartDelayMs = v[3]
            item.vibRepeatCount = v[4]
            item.vibIntervalMs = v[5]
        }
        finish()
    }

    private fun save() {
        collectValues()
        EditDraft.upsert(store, item)
        OverlayService.reload()
        Toasts.show(this, I18n.t("振动设置已保存"))
        finish()
    }
}
