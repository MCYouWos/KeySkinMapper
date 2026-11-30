package com.keyskin.app.ui

import com.keyskin.app.data.I18n
import com.keyskin.app.Toasts
import android.content.Intent
import com.keyskin.app.ui.DialogKeeper
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.keyskin.app.R
import com.keyskin.app.data.KeyItem
import com.keyskin.app.data.KeyStore
import com.keyskin.app.data.EditDraft
import com.keyskin.app.data.MappingAction
import com.keyskin.app.overlay.OverlayService

/**
 * 某个按键的「映射操作」列表：
 * 添加 / 点进去编辑 / 长按拖动排序 / ▲▼ 排序 / 删除。
 */
class MappingActionsActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.keyskin.app.data.ThemeMode.wrap(com.keyskin.app.data.LocaleManager.wrap(newBase)))
    }

    companion object {
        const val EXTRA_UID = "extra_map_uid"
    }

    private lateinit var store: KeyStore
    private lateinit var item: KeyItem
    private lateinit var adapter: ActionAdapter
    private lateinit var rv: RecyclerView
    private lateinit var tvEmpty: TextView
    /** 按键 uid → 名字，功能操作的摘要要用 */
    private var actionsNameCache: List<Pair<String, String>> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mapping_actions)
        installBackBar()

        store = KeyStore(this)
        val uid = intent.getStringExtra(EXTRA_UID)
        // 编辑会话优先：这一条在内存草稿里，二级页改的就是它，不走磁盘
        val loaded = uid?.let { id -> EditDraft.find(id) ?: store.loadItems().firstOrNull { it.uid == id } }
        if (loaded == null) {
            Toasts.show(this, I18n.t("这个按键已经不存在了"))
            finish()
            return
        }
        item = loaded
        actionsNameCache = store.loadItems().map { it.uid to it.name.ifBlank { I18n.t("未命名") } }

        findViewById<TextView>(R.id.tvPageTitle).text =
            I18n.t("映射操作 · {0}", item.name.ifBlank { I18n.t("未命名按键") })
        tvEmpty = findViewById(R.id.tvEmptyActions)
        rv = findViewById(R.id.rvActions)
        rv.layoutManager = LinearLayoutManager(this)

        adapter = ActionAdapter(
            actions = item.actions,
            onClick = { action -> openPanel(action) },
            onMoveUp = { index -> move(index, index - 1) },
            onMoveDown = { index -> move(index, index + 1) },
            onRemove = { index -> confirmRemove(index) },
        )
        rv.adapter = adapter

        // 长按条目即可拖动排序：长按判定与主页列表同一套（DragStyle），不使用系统默认的长按时长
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
                val list = adapter.actions
                if (from >= list.size || to >= list.size) return false
                val moved = list.removeAt(from)
                list.add(to, moved)
                adapter.notifyItemMoved(from, to)
                persist()
                return true
            }

            override fun isLongPressDragEnabled(): Boolean = false

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            // 拖动开始：把被拖的那行抬起来，跟下面的条目分层，不会糊成一片
            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                    viewHolder?.itemView?.let { DragStyle.raise(it) }
                    DragStyle.haptic(this@MappingActionsActivity)
                }
            }

            // 松手后再统一刷新序号与摘要：拖动过程中刷新会让正在拖的行被重新绑定，
            // 出现两行都显示同一个序号（视觉上像贴在一起）
            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                DragStyle.reset(viewHolder.itemView)
                adapter.notifyItemRangeChanged(0, adapter.itemCount)
            }
        })
        touchHelper = helper
        helper.attachToRecyclerView(rv)

        // 英文 / 日文文案比中文长，竖屏下容易折成两行把胶囊撑变形：单行 + 按实测宽度降字号
        fitPillLabel(findViewById(R.id.btnAddAction))
        fitPillLabel(findViewById(R.id.btnAddFunc))
        findViewById<android.view.View>(R.id.btnAddAction).setOnClickListener { addAction() }
        findViewById<android.view.View>(R.id.btnAddFunc).setOnClickListener {
            startActivity(
                Intent(this, FuncActionsActivity::class.java)
                    .putExtra(FuncActionsActivity.EXTRA_UID, item.uid),
            )
        }
        refreshEmpty()

        runCatching { DialogKeeper.restore(this) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        DialogKeeper.onSaveInstanceState(this)
    }

    override fun onResume() {
        super.onResume()
        // 从单条操作面板回来：同一份内存草稿里的内容就是最新的，别再读盘把它盖回去
        (EditDraft.find(item.uid) ?: store.loadItems().firstOrNull { it.uid == item.uid })?.let { latest ->
            item = latest
            adapter.actions = latest.actions
            adapter.notifyDataSetChanged()
            refreshEmpty()
        }
    }

    /**
     * 底栏胶囊里的文字压成一行：先按语言降一档，再按按钮实际宽度逐级缩，
     * 直到量出来放得下（最低 10sp），避免「Add mapping action」这类长文案折成两行。
     */
    private fun fitPillLabel(button: View) {
        val group = button as? ViewGroup ?: return
        val label = (0 until group.childCount)
            .map { group.getChildAt(it) }
            .filterIsInstance<TextView>()
            .firstOrNull() ?: return
        label.isSingleLine = true
        label.maxLines = 1
        val metrics = resources.displayMetrics
        val longText = com.keyskin.app.data.LocaleManager.current(this).let {
            it == com.keyskin.app.data.LocaleManager.EN || it == com.keyskin.app.data.LocaleManager.JA
        }
        if (longText) {
            val sp = (label.textSize / metrics.scaledDensity) - 2.5f
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp.coerceAtLeast(12f))
        }
        button.post {
            // 按钮宽减去图标（15dp）+ 图标左边距（5dp）+ 左右留白
            val avail = button.width - (15 * metrics.density) - (5 * metrics.density) - (12 * metrics.density)
            if (avail <= 0f) return@post
            var sp = label.textSize / metrics.scaledDensity
            while (sp > 10f && label.paint.measureText(label.text.toString()) > avail) {
                sp -= 0.5f
                label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp)
            }
        }
    }

    private fun refreshEmpty() {
        tvEmpty.visibility = if (adapter.actions.isEmpty()) View.VISIBLE else View.GONE
    }

    private var touchHelper: ItemTouchHelper? = null

    private fun startDragFor(holder: RecyclerView.ViewHolder) {
        touchHelper?.startDrag(holder)
    }

    private fun persist() {
        EditDraft.upsert(store, item)
        OverlayService.reload()
    }

    private fun addAction() {
        Toasts.show(this, I18n.t("已添加一条映射操作"))
        val action = MappingAction.default()
        item.actions.add(action)
        adapter.notifyItemInserted(item.actions.size - 1)
        refreshEmpty()
        persist()
        rv.scrollToPosition(item.actions.size - 1)
        // 添加完直接进面板，省得用户再点一次
        openPanel(action, isNew = true)
    }

    private fun move(from: Int, to: Int) {
        if (to < 0 || to >= item.actions.size) return
        val list = item.actions
        val moved = list.removeAt(from)
        list.add(to, moved)
        adapter.notifyItemMoved(from, to)
        adapter.notifyItemRangeChanged(0, list.size)
        persist()
    }

    /** 删除一条映射操作前先确认 */
    private fun confirmRemove(index: Int) {
        if (index < 0 || index >= item.actions.size) return
        val dialog = com.keyskin.app.ui.AccentDialog.Builder(this)
            .setTitle(I18n.t("删除这条映射操作？"))
            .setMessage(I18n.t("删掉这条操作后，这个按键就不会再执行它，撤销不了。"))
            .setPositiveButton(I18n.t("取消"), null)
            .setNegativeButton(I18n.t("删除")) { _, _ -> remove(index) }
            .create()
        DialogKeeper.track(this, dialog, "mapping.remove") { act ->
            (act as? MappingActionsActivity)?.confirmRemove(index)
        }
        dialog.fitCard(this)
        dialog.show()
        dialog.apply { applyPillButtonStyle() }
    }

    private fun remove(index: Int) {
        if (index < 0 || index >= item.actions.size) return
        Toasts.show(this, I18n.t("已删除这条映射操作"))
        item.actions.removeAt(index)
        adapter.notifyItemRemoved(index)
        adapter.notifyItemRangeChanged(0, item.actions.size)
        refreshEmpty()
        persist()
    }

    private fun openPanel(action: MappingAction, isNew: Boolean = false) {
        if (action.kind == MappingAction.KIND_FUNC) {
            startActivity(
                Intent(this, FuncDisableActivity::class.java)
                    .putExtra(FuncDisableActivity.EXTRA_UID, item.uid)
                    .putExtra(FuncDisableActivity.EXTRA_ACTION_ID, action.id),
            )
            return
        }
        startActivity(
            Intent(this, MappingActionEditActivity::class.java)
                .putExtra(MappingActionEditActivity.EXTRA_UID, item.uid)
                .putExtra(MappingActionEditActivity.EXTRA_ACTION_ID, action.id)
                .putExtra(MappingActionEditActivity.EXTRA_INDEX, item.actions.indexOfFirst { it.id == action.id })
                .putExtra(MappingActionEditActivity.EXTRA_IS_NEW, isNew),
        )
    }

    private inner class ActionAdapter(
        var actions: MutableList<MappingAction>,
        private val onClick: (MappingAction) -> Unit,
        private val onMoveUp: (Int) -> Unit,
        private val onMoveDown: (Int) -> Unit,
        private val onRemove: (Int) -> Unit,
    ) : RecyclerView.Adapter<ActionAdapter.Holder>() {

        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val order: TextView = view.findViewById(R.id.tvOrder)
            val title: TextView = view.findViewById(R.id.tvActionTitle)
            val summary: TextView = view.findViewById(R.id.tvActionSummary)
            val up: android.widget.ImageButton = view.findViewById(R.id.btnUp)
            val down: android.widget.ImageButton = view.findViewById(R.id.btnDown)
            val remove: android.widget.ImageButton = view.findViewById(R.id.btnRemove)
        }

        /** 主页按键列表同款：长按 DragStyle.LONG_PRESS_MS 后交给 ItemTouchHelper 拖 */
        private fun attachLongPress(holder: Holder) {
            val view = holder.itemView
            val slop = ViewConfiguration.get(view.context).scaledTouchSlop
            var armed = false
            var downY = 0f
            var downX = 0f
            val startDrag = Runnable {
                armed = true
                startDragFor(holder)
            }
            view.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downY = event.rawY
                        downX = event.rawX
                        armed = false
                        v.postDelayed(startDrag, DragStyle.LONG_PRESS_MS)
                        false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!armed && Math.hypot((event.rawX - downX).toDouble(), (event.rawY - downY).toDouble()) >
                            slop * 2
                        ) {
                            v.removeCallbacks(startDrag)
                        }
                        false
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.removeCallbacks(startDrag)
                        armed
                    }
                    else -> false
                }
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_mapping_action, parent, false)
            return Holder(view).apply {
                // ▲▼ 和红叉三颗图标按钮都带按下缩小 + Q 弹，跟主页按钮同一档手感
                up.attachPressScale(0.94f, 60)
                down.attachPressScale(0.94f, 60)
                remove.attachPressScale(0.94f, 60)
            }
        }

        override fun getItemCount(): Int = actions.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val action = actions[position]
            holder.order.text = "${position + 1}"
            holder.title.text = action.titleOr(position)
            holder.summary.text = action.summary { id ->
                actionsNameCache.firstOrNull { it.first == id }?.second ?: ""
            }
            holder.itemView.setOnClickListener { onClick(action) }
            attachLongPress(holder)
            holder.up.isEnabled = position > 0
            holder.down.isEnabled = position < actions.size - 1
            // 图标按钮没有文字，禁用态用透明度表达
            holder.up.alpha = if (position > 0) 1f else 0.32f
            holder.down.alpha = if (position < actions.size - 1) 1f else 0.32f
            holder.up.setOnClickListener { onMoveUp(holder.bindingAdapterPosition) }
            holder.down.setOnClickListener { onMoveDown(holder.bindingAdapterPosition) }
            holder.remove.setOnClickListener { onRemove(holder.bindingAdapterPosition) }
        }
    }
}
