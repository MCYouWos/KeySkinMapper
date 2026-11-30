package com.keyskin.app.overlay

import com.keyskin.app.Toasts
import android.content.Context
import android.os.Handler
import com.keyskin.app.data.KeyItem
import com.keyskin.app.data.MappingAction

/**
 * 每个键的“输出引擎”：按下时把一串 [MappingAction] 按顺序执行。
 *
 * 时间轴规则：
 * - 第 1 条的 startDelayMs 相对“手指按下”计时；
 * - 之后每一条都相对“上一条开始执行”计时（这就是两个操作之间的那个“时间”）；
 * - 松手时：还没开始的操作全部取消，已经按下的“按住到松手”统一抬起，重复停止。
 *
 * 真正的按键注入由 [RootInjector] 完成（系统注入通道，需要 root）。
 */
object KeyInjector {

    private class Run(val action: MappingAction, val singleOnce: Boolean = false) {
        /** 这条操作已经发出 DOWN 还没发 UP */
        var injectedDown: Boolean = false

        /** 是否已经开始执行（没开始的可以在松手时直接取消） */
        var started: Boolean = false

        /** 已经被撤销（拖动开始时取消功能操作） */
        var cancelled: Boolean = false

        val jobs = mutableListOf<Runnable>()
    }

    private class ItemState {
        var fingerDown: Boolean = false
        val runs = mutableListOf<Run>()

        /** 开关式（按住直到再点一次）当前处于按下状态的操作 id */
        val toggledOn = mutableSetOf<String>()

        /** 这次按下已经执行过的功能操作，用来在“其实是拖动”时原样撤回 */
        val funcUndos = mutableListOf<FuncUndo>()
    }

    private val workerThread = android.os.HandlerThread("keyskin-key").apply { start() }
    private val handler = Handler(workerThread.looper)
    private var warnedNoLongPress = false
    private val states = HashMap<String, ItemState>()

    /** 注入进程那边已经补抬了，这里把内部状态一起清掉（避免下一次按下以为还按着） */
    fun allReleased() {
        handler.post {
            states.values.forEach { st ->
                st.runs.forEach { run ->
                    run.jobs.forEach { runCatching { handler.removeCallbacks(it) } }
                    run.jobs.clear()
                    run.injectedDown = false
                    run.started = false
                }
                st.runs.clear()
                st.funcUndos.clear()
                st.toggledOn.clear()
                st.fingerDown = false
            }
        }
    }

    fun onPress(context: Context, item: KeyItem) {
        if (item.actions.none { it.keyCode > 0 || it.kind == MappingAction.KIND_FUNC }) return

        val st = states.getOrPut(item.uid) { ItemState() }
        st.fingerDown = true

        // 先把上一轮没跑完的收掉（不动 toggle 的按下态，那个要留到再点一次）
        st.runs.forEach { run ->
            run.jobs.forEach { runCatching { handler.removeCallbacks(it) } }
            run.jobs.clear()
        }
        st.runs.clear()
        st.funcUndos.clear()

        if (item.actions.any { it.holdMode == KeyItem.HOLD_UNTIL_RELEASE } &&
            RootInjector.channel.isEmpty()
        ) {
            if (!warnedNoLongPress) {
                warnedNoLongPress = true
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    com.keyskin.app.Toasts.show(
                        context,
                        "当前不是系统注入通道，标了“按住”的操作会退化成连发；原因见抽屉里的注入日志",
                        true,
                    )
                }
            }
        }

        // 未解锁高级版时，带连发/重复的操作降级成单发（单次、非长按的才降）
        val pro = runCatching {
            com.keyskin.app.data.KeyStore(context).proUnlocked
        }.getOrDefault(false)

        var offset = 0L
        item.actions.forEach { action ->
            offset += action.startDelayMs.coerceAtLeast(0)
            val advanced = action.holdMode == KeyItem.HOLD_SAFE ||
                action.repeatMode != KeyItem.REPEAT_NONE
            val downgrade = !pro && advanced &&
                action.holdMode != KeyItem.HOLD_TOGGLE &&
                action.holdMode != KeyItem.HOLD_UNTIL_RELEASE
            // 功能操作：按下就立刻执行（几乎零延迟），同时留一份“撤回快照”，
            // 万一用户其实是想拖动，就在拖动开始那一刻原样撤回。
            if (action.kind == MappingAction.KIND_FUNC) {
                runFunctionNow(context, item.uid, action)?.let { st.funcUndos.add(it) }
                return@forEach
            }
            val run = Run(action, downgrade)
            st.runs.add(run)
            delayed(run, offset) { start(context, item, st, run) }
        }
    }

    private fun start(context: Context, item: KeyItem, st: ItemState, run: Run) {
        if (run.cancelled) return
        run.started = true
        val action = run.action
        if (action.kind == MappingAction.KIND_FUNC) return
        val key = action.keyCode
        if (key <= 0) return

        // 手指已经松开了、这个操作还没轮到开始：直接作废
        if (!st.fingerDown && action.holdMode != KeyItem.HOLD_TOGGLE) return

        // 标准版：连发/重复属于高级功能，这里只在运行时降级成“只吐一次键码”。
        // 配置本身不动，所以解锁高级版后原来的连点参数会自动恢复。
        if (run.singleOnce) {
            tap(context, key)
            return
        }

        when (action.holdMode) {
            // 开关式：同一个操作再按一次才抬
            KeyItem.HOLD_TOGGLE -> {
                if (action.id in st.toggledOn) {
                    sendUp(context, key)
                    st.toggledOn.remove(action.id)
                    return
                }
                if (RootInjector.channel.isEmpty()) {
                    tap(context, key)
                    return
                }
                if (sendDown(context, key)) {
                    run.injectedDown = true
                    st.toggledOn.add(action.id)
                }
            }

            // 真按住：松手时抬
            KeyItem.HOLD_UNTIL_RELEASE -> {
                if (RootInjector.channel.isEmpty()) {
                    repeatWhileHeld(context, st, run, key, action.repeatIntervalMs.coerceIn(40, 250).toLong())
                    return
                }
                if (sendDown(context, key)) run.injectedDown = true
            }

            // 连发（不依赖真按住）
            KeyItem.HOLD_SAFE -> {
                repeatWhileHeld(context, st, run, key, action.repeatIntervalMs.coerceIn(40, 250).toLong())
            }

            else -> when (action.repeatMode) {
                KeyItem.REPEAT_FIXED -> {
                    val count = action.repeatCount.coerceAtLeast(1)
                    val interval = action.repeatIntervalMs.coerceAtLeast(10)
                    for (i in 0 until count) {
                        delayed(run, i * interval.toLong()) { tap(context, key) }
                    }
                }

                KeyItem.REPEAT_WHILE_HELD -> {
                    repeatWhileHeld(context, st, run, key, action.repeatIntervalMs.coerceAtLeast(10).toLong())
                }

                else -> tap(context, key)
            }
        }
    }

    /** 一次功能操作执行前的快照，用于“其实是拖动”时原样撤回 */
    private class FuncUndo(
        val oldValues: Map<String, Boolean>,
        val stateKey: String,
        val oldState: String?,
        val hiddenFamily: Boolean = false,
    )

    /**
     * 功能操作：停用 / 启用 / 隐身 / 取消隐身。按下瞬间立即执行，并返回一份撤回快照。
     * - 单向模式：直接把选中的键改成目标状态。
     * - 开关模式（funcRestoreOnSecondPress）：第一次按下改成目标状态并记住动过谁；
     *   第二次按下把这些键改回原状态。
     */
    private fun runFunctionNow(context: Context, ownerUid: String, action: MappingAction): FuncUndo? {
        if (action.kind != MappingAction.KIND_FUNC) return null
        val hideFamily = action.funcType == MappingAction.FUNC_HIDE_BUTTONS ||
            action.funcType == MappingAction.FUNC_SHOW_BUTTONS
        val targetValue = when (action.funcType) {
            MappingAction.FUNC_DISABLE_BUTTONS -> false
            MappingAction.FUNC_ENABLE_BUTTONS -> true
            MappingAction.FUNC_HIDE_BUTTONS -> true
            MappingAction.FUNC_SHOW_BUTTONS -> false
            else -> return null
        }
        fun KeyItem.value(): Boolean = if (hideFamily) hidden else enabled
        fun KeyItem.setValue(v: Boolean) {
            if (hideFamily) hidden = v else enabled = v
        }

        val store = com.keyskin.app.data.KeyStore(context)
        val prefs = context.applicationContext
            .getSharedPreferences("keyskin_func", Context.MODE_PRIVATE)
        val stateKey = "restore_" + action.id
        val oldState = prefs.getString(stateKey, null)
        val savedSet: Set<String> = runCatching {
            val raw = oldState ?: return@runCatching emptySet<String>()
            val arr = org.json.JSONArray(raw)
            val set = mutableSetOf<String>()
            for (i in 0 until arr.length()) arr.optString(i, "").takeIf { it.isNotBlank() }?.let {
                set.add(it)
            }
            set
        }.getOrDefault(emptySet())

        // 开关模式：上一次按过且还没还原 → 这一下把那些键改回原来的状态
        if (action.funcRestoreOnSecondPress && savedSet.isNotEmpty()) {
            val items = store.loadItems()
            val oldValues = mutableMapOf<String, Boolean>()
            var changed = false
            items.forEach {
                if (it.uid in savedSet && it.value() == targetValue) {
                    oldValues[it.uid] = it.value()
                    it.setValue(!targetValue)
                    changed = true
                }
            }
            prefs.edit().remove(stateKey).apply()
            if (!changed) return null
            store.saveItems(items)
            reloadOverlaySoon()
            return FuncUndo(oldValues, stateKey, oldState, hideFamily)
        }

        // 排除自己：别把“执行这个功能操作的那个键”也改掉，否则第二次就按不到它了
        val targets = action.funcTargets.filter { it != ownerUid }.toSet()
        if (targets.isEmpty()) return null
        val items = store.loadItems()
        val oldValues = mutableMapOf<String, Boolean>()
        items.forEach {
            if (it.uid in targets && it.value() != targetValue) {
                oldValues[it.uid] = it.value()
                it.setValue(targetValue)
            }
        }
        if (oldValues.isEmpty()) return null
        if (action.funcRestoreOnSecondPress) {
            val arr = org.json.JSONArray()
            oldValues.keys.forEach { arr.put(it) }
            prefs.edit().putString(stateKey, arr.toString()).apply()
        }
        store.saveItems(items)
        reloadOverlaySoon()
        return FuncUndo(oldValues, stateKey, oldState, hideFamily)
    }

    /** 立刻重画浮层内容（不重建触摸层），让被停用的键瞬间消失 */
    private fun reloadOverlaySoon() {
        Handler(android.os.Looper.getMainLooper()).post {
            runCatching { com.keyskin.app.overlay.OverlayService.reloadItemsOnly() }
        }
    }

    fun onRelease(context: Context, item: KeyItem) {
        val st = states[item.uid] ?: return
        st.fingerDown = false
        cancelNotStarted(st)

        st.runs.forEach { run ->
            val action = run.action
            if (run.injectedDown && action.holdMode == KeyItem.HOLD_UNTIL_RELEASE) {
                sendUp(context, action.keyCode)
                run.injectedDown = false
            }
        }
        // 开关式（HOLD_TOGGLE）松手不发 UP：要再点一次才抬
        // 功能操作在按下瞬间已经执行完，这里只需要清掉撤回快照
        st.funcUndos.clear()
    }

    /** 浮层关闭 / 重载时把还按着的键全部抬起，避免系统里卡住一个按下的键 */
    fun releaseAll(context: Context) {
        states.values.forEach { st ->
            st.runs.forEach { run ->
                if (run.injectedDown) {
                    sendUp(context, run.action.keyCode)
                    run.injectedDown = false
                }
                run.jobs.forEach { runCatching { handler.removeCallbacks(it) } }
                run.jobs.clear()
            }
            st.runs.clear()
            st.funcUndos.clear()
            st.toggledOn.clear()
            st.fingerDown = false
        }
        states.clear()
        RootInjector.releaseAll(context)
    }

    /** 取消还没开始执行的操作（已经开始的继续按它自己的逻辑走） */
    /**
     * 拖动开始：把刚才按下瞬间执行过的功能操作原样撤回。
     * 撤回用的是执行前的快照，所以不管是“停用”还是“恢复”，都能精确还原。
     */
    /**
     * 停服务 / 退出前调用：把所有“功能操作”改过的东西原样退回去
     * （被停用的重新启用、被隐身的恢复显示），免得下次打开时
     * 按键的启用状态和按钮图案对不上。
     */
    fun restoreAllFunctions(context: Context) {
        states.keys.toList().forEach { runCatching { cancelPendingFunctions(context, it) } }
    }

    fun cancelPendingFunctions(context: Context, uid: String) {
        val st = states[uid] ?: return
        if (st.funcUndos.isEmpty()) return
        val undos = st.funcUndos.toList()
        st.funcUndos.clear()
        undos.asReversed().forEach { undo ->
            runCatching {
                val store = com.keyskin.app.data.KeyStore(context)
                val items = store.loadItems()
                var changed = false
                items.forEach { it2 ->
                    val old = undo.oldValues[it2.uid] ?: return@forEach
                    val now = if (undo.hiddenFamily) it2.hidden else it2.enabled
                    if (now != old) {
                        if (undo.hiddenFamily) it2.hidden = old else it2.enabled = old
                        changed = true
                    }
                }
                val prefs = context.applicationContext
                    .getSharedPreferences("keyskin_func", Context.MODE_PRIVATE)
                prefs.edit().apply {
                    if (undo.oldState == null) remove(undo.stateKey) else putString(undo.stateKey, undo.oldState)
                }.apply()
                if (changed) {
                    store.saveItems(items)
                    reloadOverlaySoon()
                }
            }
        }
    }

    private fun cancelNotStarted(st: ItemState) {
        st.runs.forEach { run ->
            if (!run.started) {
                run.jobs.forEach { runCatching { handler.removeCallbacks(it) } }
                run.jobs.clear()
            }
        }
    }

    private fun repeatWhileHeld(context: Context, st: ItemState, run: Run, key: Int, interval: Long) {
        if (!st.fingerDown) return
        tap(context, key)
        val job = object : Runnable {
            override fun run() {
                run.jobs.remove(this)
                repeatWhileHeld(context, st, run, key, interval)
            }
        }
        run.jobs.add(job)
        handler.postDelayed(job, interval)
    }

    private fun tap(context: Context, key: Int) {
        if (commitAsText(key)) return
        RootInjector.tap(context, key)
    }

    /** 云键输入法在位时，直接把字符提交进当前输入框：不产生任何按键事件 */
    private fun commitAsText(key: Int): Boolean {
        val ime = com.keyskin.app.ime.KeyskinIME.active ?: return false
        val code = runCatching {
            android.view.KeyCharacterMap.load(android.view.KeyCharacterMap.VIRTUAL_KEYBOARD)
                .get(key, 0)
        }.getOrDefault(0)
        val ch = code.toChar()
        if (code <= 0 || Character.isISOControl(ch)) return false
        return ime.commit(ch.toString())
    }

    private fun sendDown(context: Context, key: Int): Boolean {
        RootInjector.press(context, key)
        return true
    }

    private fun sendUp(context: Context, key: Int) {
        RootInjector.release(context, key)
    }

    private fun delayed(run: Run, ms: Long, action: () -> Unit) {
        val job = object : Runnable {
            override fun run() {
                run.jobs.remove(this)
                action()
            }
        }
        run.jobs.add(job)
        handler.postDelayed(job, ms.coerceAtLeast(0))
    }
}
