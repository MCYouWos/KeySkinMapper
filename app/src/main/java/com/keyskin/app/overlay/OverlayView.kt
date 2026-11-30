package com.keyskin.app.overlay

import com.keyskin.app.data.I18n
import com.keyskin.app.Toasts
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import com.keyskin.app.data.ImageUtil
import com.keyskin.app.data.KeyItem
import com.keyskin.app.data.KeyNames
import com.keyskin.app.data.KeyStore
import kotlin.math.hypot

/**
 * 全屏透明浮层：把每个按键的图按位置和大小画出来。
 * 平时不接收触摸（点击穿透）；只有编辑模式下才处理拖动/缩放。
 */

class OverlayView(
    context: Context,
    private val store: KeyStore,
) : View(context) {

    private val items = mutableListOf<KeyItem>()
    private val bitmapCache = HashMap<String, Bitmap?>()

    /**
     * 图片宽高比缓存：拖动整体缩放时每帧都要用，别每帧再去查位图重算。
     * 必须和 bitmapCache 一样在字段区（init 之前）初始化——init 里会调 load()，
     * 声明在后面的字段那时还是 null，之前 3.4.8 就是这里空指针闪退。
     */
    private val ratioCache = HashMap<String, Float>()
    /** 被手指按住的按键 uid（触摸切换功能用） */
    private val pressedUids = HashSet<String>()

    /** 正在“长按自动闪烁”的按键：它们按下期间会在正常图/按下图之间来回换 */
    private val blinkingUids = HashSet<String>()
    /** 每个闪烁键当前该显示哪一张：true = 显示按下图 */
    private val blinkPhase = HashMap<String, Boolean>()
    /** 每个闪烁键自己的定时任务，停止时只摘掉它自己，不动别的回调 */
    private val blinkTasks = HashMap<String, Runnable>()

    /** 状态绑定：被“连带按下”的按键 uid（只改画哪张图，不触发它自己的映射） */
    private val linkedPressedUids = HashSet<String>()
    /** 每个按下的键连带牵动了谁，松手时按这份记录精确撤回 */
    private val pressLinked = HashMap<String, Set<String>>()
    /** 一次闪烁牵动了哪一组键（自己 + 状态绑定的键），停止时整组一起停 */
    private val blinkGroup = HashMap<String, Set<String>>()

    /** 布局尺寸确定后通知服务重建触摸层 */
    var onLayoutReady: (() -> Unit)? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    var editMode: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var globalScale: Float = store.globalScale

    /** 正常运行模式下正在拖动某个键（这期间不要重载浮层，否则位置会被旧数据顶回去） */
    var isDragging: Boolean = false
        private set

    /** 拖动开始：撤销还没执行的功能操作，避免“挪位置”变成“停用一堆按钮” */
    fun onDragStarted(uid: String) {
        isDragging = true
        // 按下瞬间已经执行过功能操作了，这里把它原样撤回，等于“拖动不触发”
        KeyInjector.cancelPendingFunctions(context, uid)
    }

    fun onDragFinished() {
        isDragging = false
    }

    /** 整体透明度，与每个键自己的透明度相乘 */
    var globalOpacity: Float = store.globalOpacity

    /** 像素风：关闭位图平滑插值，低清图放大保持硬边（每键可单独覆盖总控） */
    var pixelStyle: Boolean = store.pixelStyle

    /** 当前全局开启的其它两个可选功能，用来解释单键的“跟随主页” */

    /** 全局振动反馈 */
    var vibrateGlobal: Boolean = store.vibrate

    /** 注意：这里不要带 FILTER_BITMAP_FLAG，否则放大低分辨率图会糊 */
    private val imagePaint = Paint().apply {
        isAntiAlias = true
        isFilterBitmap = false
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        color = Color.parseColor("#FF2ED3FF")
    }

    private val dashPaint = Paint(borderPaint).apply {
        pathEffect = DashPathEffect(floatArrayOf(dp(6f), dp(4f)), 0f)
    }

    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF2ED3FF") }
    private val lockedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFFFC107") }
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#55303030") }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = dp(11f)
        textAlign = Paint.Align.CENTER
    }

    private val workRect = RectF()

    private var draggingItem: KeyItem? = null
    private var resizingItem: KeyItem? = null
    private var dragOffsetX = 0f
    private var dragOffsetY = 0f
    private var downX = 0f
    private var downY = 0f
    private var longPressItem: KeyItem? = null

    private val longPressAction = Runnable {
        val item = longPressItem ?: return@Runnable
        item.locked = !item.locked
        com.keyskin.app.Toasts.show(
            context,
            if (item.locked) I18n.t("已锁定：{0}", labelOf(item)) else I18n.t("已取消锁定：{0}", labelOf(item)),
        )
        persist()
        invalidate()
    }

    init {
        isClickable = true
        load()
    }

    /** 重新读一遍本地配置（用户改完设置后调用） */
    fun load() {
        items.clear()
        // 在用中的分组全部画出来（可多组同时使用，各按自己的坐标叠在屏幕上）；
        // 编辑时点胶囊只切「当前编辑组」，不再牵动浮层
        val flags = store.enabledGroups()
        items.addAll(store.loadItems().filter { flags.getOrElse(it.groupIndex) { true } })
        globalScale = store.globalScale
        globalOpacity = store.globalOpacity
        pixelStyle = store.pixelStyle
        vibrateGlobal = store.vibrate
        bitmapCache.clear()
        ratioCache.clear()
        invalidate()
    }

    // ---------------- 按键状态 ----------------

    /**
     * 手指（或物理键盘）按住/松开某个键。
     * 真正的输出交给 [KeyInjector]，按每个键自己的延迟 / 重复 / 按住配置执行。
     */
    fun pressItem(uid: String, pressed: Boolean) {
        val item = items.firstOrNull { it.uid == uid }
        if (item != null && !item.enabled) return
        if (pressed) {
            // “按下后保持按下的样子”的键：这一次按下就把状态翻过去并存盘，
            // 之后一直画成翻过去的那个态（停服务、重启、换设备布局都不回退），
            // 跟功能操作（按下即执行、再按就反向）是同一节奏。
            val visualToggle = item?.visualToggle == true
            if (visualToggle && item != null) {
                item.visualToggled = !item.visualToggled
                runCatching { store.setVisualToggled(uid, item.visualToggled) }
            } else {
                pressedUids.add(uid)
            }
            applyBindOnPress(uid)
            item?.let { startBlinkIfNeeded(it) }
            invalidate()
            if (item == null) return
            // “再按一次才停”的开关式振动：这一下只负责停，不再额外震
            val stoppingToggle = item.vibrateMode == KeyItem.ON &&
                item.vibRepeatMode == KeyItem.VIB_TOGGLE &&
                Haptics.isRunning(uid)
            if (stoppingToggle) {
                Haptics.stop(uid)
            } else {
                // 主页的“按下时振动”：每次按下都独立震一下，不受按钮自己的振动设置影响
                if (vibrateGlobal && item.vibrateMode != KeyItem.OFF) {
                    Haptics.buzz(context, store.vibrateMs)
                }
                // 按钮自己的振动只管“按住期间怎么振”
                if (item.vibrateMode == KeyItem.ON) {
                    Haptics.play(
                        uid,
                        context,
                        if (item.vibDurationMs > 0) item.vibDurationMs else store.vibrateMs,
                        item.vibStartDelayMs,
                        item.vibRepeatMode,
                        item.vibRepeatCount,
                        item.vibIntervalMs,
                    )
                }
            }
            KeyInjector.onPress(context, item)
        } else {
            pressedUids.remove(uid)
            releaseBind(uid)
            stopBlink(uid)
            invalidate()
            Haptics.stop(uid)
            if (item == null) return
            KeyInjector.onRelease(context, item)
        }
    }

    /**
     * 状态绑定（高级版）：找按下这个键时应该一起显示按下态的其它键。
     * 双向生效：我绑了别人 → 别人也跟着；别人绑了我 → 我也跟着。
     */
    private fun linkedVisualUids(uid: String): Set<String> {
        if (!store.proUnlocked) return emptySet()
        val result = mutableSetOf<String>()
        val me = items.firstOrNull { it.uid == uid }
        // 正向：我绑了谁，谁就跟着亮（一个键可以绑多个）
        if (me != null && me.bindEnabled) {
            me.bindUids.filter { it.isNotBlank() }.forEach { result.add(it) }
        }
        // 反向：谁绑了我，谁也跟着亮
        items.forEach { other ->
            if (other.uid != uid && other.bindEnabled && other.bindUids.contains(uid)) result.add(other.uid)
        }
        // 目标本身停用 / 隐身时不跟着亮：它本来就不该出现在画面上
        return result.filter { other ->
            items.firstOrNull { it.uid == other }?.let { it.enabled && !it.hidden } == true
        }.toSet()
    }

    private fun applyBindOnPress(uid: String) {
        val linked = linkedVisualUids(uid)
        if (linked.isEmpty()) return
        pressLinked[uid] = linked
        linkedPressedUids.addAll(linked)
    }

    private fun releaseBind(uid: String) {
        val linked = pressLinked.remove(uid) ?: return
        linkedPressedUids.removeAll(linked.toSet())
    }

    /** 高级版功能：按住时按设定延迟在正常图/按下图之间来回切 */
    private fun startBlinkIfNeeded(item: KeyItem) {
        stopBlink(item.uid)
        if (!item.blinkOnHold) return
        if (!store.proUnlocked) return
        if (item.pressedPath.isNullOrBlank() || item.normalPath.isNullOrBlank()) return
        val interval = item.blinkIntervalMs.coerceIn(20, 2000).toLong()
        // 状态绑定的键跟着一起闪：同一组共用一份相位，画面才会整齐地一起翻
        val group = linkedSetOf(item.uid)
        pressLinked[item.uid]?.let { group.addAll(it) }
        blinkGroup[item.uid] = group
        group.forEach {
            blinkingUids.add(it)
            blinkPhase[it] = true
        }
        val task = object : Runnable {
            override fun run() {
                if (!blinkingUids.contains(item.uid)) return
                group.forEach { guid ->
                    blinkPhase[guid] = !(blinkPhase[guid] ?: true)
                    blinkTasks[guid] = this
                }
                invalidate()
                mainHandler.postDelayed(this, interval)
            }
        }
        group.forEach { blinkTasks[it] = task }
        mainHandler.postDelayed(task, interval)
    }

    private fun stopBlink(uid: String) {
        val group = blinkGroup.remove(uid) ?: linkedSetOf(uid)
        group.forEach { guid ->
            blinkingUids.remove(guid)
            blinkPhase.remove(guid)
            blinkTasks.remove(guid)?.let { mainHandler.removeCallbacks(it) }
        }
        if (group.isEmpty()) {
            blinkingUids.remove(uid)
            blinkPhase.remove(uid)
        }
    }

    /** 触摸层被移除时，清掉所有“手指按下”状态 */
    fun clearTouchPress() {
        linkedPressedUids.clear()
        pressLinked.clear()
        blinkingUids.toList().forEach { stopBlink(it) }
        if (pressedUids.isNotEmpty()) {
            pressedUids.clear()
        }
        invalidate()
    }

    /** 每个键当前在屏幕上的矩形，供上层的触摸层定位（坐标与窗口左上角一致） */
    fun itemRects(): List<Pair<String, RectF>> {
        if (width <= 0 || height <= 0) return emptyList()
        return items.map { it.uid to RectF(rectFor(it)) }
    }

    fun itemRect(uid: String): RectF? {
        if (width <= 0 || height <= 0) return null
        val item = items.firstOrNull { it.uid == uid } ?: return null
        return RectF(rectFor(item))
    }

    fun itemByUid(uid: String): KeyItem? = items.firstOrNull { it.uid == uid }

    fun isItemLocked(uid: String): Boolean {
        if (store.layoutLocked) return true
        return items.firstOrNull { it.uid == uid }?.locked ?: true
    }

    /**
     * 需要盖触摸层的情况：这个键要输出键码（要靠点击去注入），
     * 或者浮层上看得见它（有图）——看得见就要能按出按下态、能拖动，哪怕一条映射操作都没配。
     */
    fun needsCatcher(item: KeyItem): Boolean =
        item.enabled &&
            (KeyItem.hasOutput(item.actions) || item.normalPath != null || item.pressedPath != null)

    /** 正常运行模式下拖某个键：按屏幕像素增量移动 */
    fun moveItemByPixels(uid: String, dx: Float, dy: Float) {
        if (width <= 0 || height <= 0) return
        val item = items.firstOrNull { it.uid == uid } ?: return
        item.xFraction = (item.xFraction + dx / width).coerceIn(0f, 1f)
        item.yFraction = (item.yFraction + dy / height).coerceIn(0f, 1f)
        invalidate()
    }

    fun persistNow() {
        persist()
    }

    /** 上一次重绘覆盖的区域：新旧两个区域取并集，缩小/放大的旧位置也能擦干净 */
    private val dirtyLast = android.graphics.Rect()
    private val dirtyUnion = android.graphics.Rect()

    /**
     * 只重画按键覆盖到的区域。
     * 浮层是整屏 MATCH_PARENT 的透明窗口，整屏 invalidate() 等于每帧让 GPU
     * 重新合成 1080×2400 一整屏；改成脏区后拖动缩放 / 透明度明显跟手。
     */
    fun invalidateItems() {
        var has = false
        dirtyUnion.setEmpty()
        items.forEach { item ->
            if (!item.enabled) return@forEach
            if (item.hidden && !editMode) return@forEach
            val b = rectFor(item)
            if (b.width() <= 0 || b.height() <= 0) return@forEach
            val pad = dp(3f).toInt()
            val r = android.graphics.Rect(
                b.left.toInt() - pad, b.top.toInt() - pad,
                b.right.toInt() + pad, b.bottom.toInt() + pad,
            )
            if (has) dirtyUnion.union(r) else { dirtyUnion.set(r); has = true }
        }
        if (!has) {
            dirtyLast.setEmpty()
            invalidate()
            return
        }
        dirtyUnion.union(dirtyLast)
        dirtyLast.set(dirtyUnion)
        invalidate(dirtyUnion.left, dirtyUnion.top, dirtyUnion.right, dirtyUnion.bottom)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        onLayoutReady?.invoke()
    }

    // ---------------- 绘制 ----------------

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        items.forEach { if (it.enabled) drawItem(canvas, it) }
    }

    private fun drawItem(canvas: Canvas, item: KeyItem) {
        if (!item.enabled) return
        // 隐藏的键：正常运行时不画（等于 100% 透明），编辑模式下半透明露出来方便调整
        if (item.hidden && !editMode) return
        val bounds = rectFor(item)
        val isPressed = pressedUids.contains(item.uid) ||
            (item.visualToggle && item.visualToggled) ||
            linkedPressedUids.contains(item.uid)
        val showPressed = if (!isPressed) false else {
            if (blinkingUids.contains(item.uid)) (blinkPhase[item.uid] ?: true) else true
        }

        val bitmap = if (showPressed) {
            bitmapFor(item.pressedPath) ?: bitmapFor(item.normalPath)
        } else {
            bitmapFor(item.normalPath)
        }

        if (bitmap != null) {
            imagePaint.isFilterBitmap = !KeyItem.resolve(item.pixelStyleMode, pixelStyle)
            val hiddenFactor = if (item.hidden) 0.45f else 1f
            val ownOpacity = item.opacity.coerceIn(0.05f, 1f)
            val effectiveOpacity = if (item.opacityFollowGlobal) {
                ownOpacity * globalOpacity.coerceIn(0.1f, 1f)
            } else {
                ownOpacity
            }
            imagePaint.alpha = (effectiveOpacity * hiddenFactor * 255f).toInt()
            canvas.drawBitmap(bitmap, null, bounds, imagePaint)
            imagePaint.alpha = 255
        } else if (editMode) {
            canvas.drawRoundRect(bounds, dp(6f), dp(6f), placeholderPaint)
            canvas.drawText(
                labelOf(item),
                bounds.centerX(),
                bounds.centerY() + textPaint.textSize / 2.5f,
                textPaint,
            )
        }

        if (editMode) {
            canvas.drawRoundRect(bounds, dp(6f), dp(6f), if (item.locked) borderPaint else dashPaint)
            // 右下角缩放手柄
            canvas.drawCircle(
                bounds.right,
                bounds.bottom,
                dp(10f),
                if (item.locked) lockedPaint else handlePaint,
            )
            // 左上角锁定标记
            if (item.locked) {
                canvas.drawCircle(bounds.left, bounds.top, dp(8f), lockedPaint)
            }
        }
    }

    /** 根据 位置比例 + 尺寸 + 图片宽高比 算出绘制矩形 */
    private fun ratioFor(item: KeyItem): Float {
        val key = item.normalPath ?: item.pressedPath ?: return 1f
        ratioCache[key]?.let { return it }
        val bitmap = bitmapFor(item.normalPath) ?: bitmapFor(item.pressedPath)
        val ratio = if (bitmap != null && bitmap.width > 0) {
            bitmap.height.toFloat() / bitmap.width
        } else {
            1f
        }
        ratioCache[key] = ratio
        return ratio
    }

    private fun rectFor(item: KeyItem): RectF {
        val w = item.sizeDp * resources.displayMetrics.density * globalScale
        val ratio = ratioFor(item)
        val h = w * ratio
        val cx = item.xFraction * width
        val cy = item.yFraction * height
        workRect.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        return workRect
    }

    private fun bitmapFor(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        if (bitmapCache.containsKey(path)) return bitmapCache[path]
        val bitmap = ImageUtil.decodeSampled(path, 1024)
        bitmapCache[path] = bitmap
        return bitmap
    }

    private fun labelOf(item: KeyItem): String =
        item.name.ifBlank { KeyItem.actionsSummary(item.actions) }

    // ---------------- 编辑模式下的拖动 / 缩放 ----------------

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!editMode) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = hitTest(event.x, event.y) ?: return true

                // 拖到最上层，避免被别的键盖住
                items.remove(hit)
                items.add(hit)

                longPressItem = hit
                downX = event.x
                downY = event.y
                mainHandler.removeCallbacks(longPressAction)
                mainHandler.postDelayed(longPressAction, 500L)

                // 编辑模式下所有键都可以拖（锁定只约束正常运行时的拖动）
                val bounds = rectFor(hit)
                val handleDistance = hypot(event.x - bounds.right, event.y - bounds.bottom)
                if (handleDistance <= dp(20f)) {
                    resizingItem = hit
                } else {
                    draggingItem = hit
                    dragOffsetX = event.x - bounds.centerX()
                    dragOffsetY = event.y - bounds.centerY()
                }

                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (hypot(event.x - downX, event.y - downY) > dp(8f)) {
                    mainHandler.removeCallbacks(longPressAction)
                }

                draggingItem?.let { item ->
                    if (width > 0 && height > 0) {
                        item.xFraction = ((event.x - dragOffsetX) / width).coerceIn(0f, 1f)
                        item.yFraction = ((event.y - dragOffsetY) / height).coerceIn(0f, 1f)
                        invalidate()
                    }
                    return true
                }

                resizingItem?.let { item ->
                    val left = rectFor(item).left
                    val newWidth = (event.x - left).coerceAtLeast(dp(24f))
                    val density = resources.displayMetrics.density * globalScale
                    item.sizeDp = (newWidth / density).toInt().coerceIn(24, 400)
                    invalidate()
                    return true
                }

                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                mainHandler.removeCallbacks(longPressAction)
                if (draggingItem != null || resizingItem != null) persist()
                draggingItem = null
                resizingItem = null
                longPressItem = null
                return true
            }

            else -> return true
        }
    }

    /** 从最上层往下找，命中哪个按键 */
    private fun hitTest(x: Float, y: Float): KeyItem? {
        for (index in items.indices.reversed()) {
            val item = items[index]
            if (!item.enabled) continue
            if (rectFor(item).contains(x, y)) return item
        }
        return null
    }

    private fun persist() {
        store.saveItems(items.toList())
        store.globalScale = globalScale
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

}
