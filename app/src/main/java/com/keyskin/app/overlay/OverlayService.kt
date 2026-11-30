package com.keyskin.app.overlay

import com.keyskin.app.data.I18n
import com.keyskin.app.Toasts
import android.content.res.Configuration

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.keyskin.app.MainActivity
import com.keyskin.app.R
import com.keyskin.app.data.KeyStore

/**
 * 常驻前台服务，负责把 [OverlayView] 加到窗口上。
 */
class OverlayService : Service() {

    companion object {
        const val ACTION_SHOW = "com.keyskin.app.SHOW"
        const val ACTION_HIDE = "com.keyskin.app.HIDE"
        const val ACTION_EDIT = "com.keyskin.app.EDIT"
        const val ACTION_DONE = "com.keyskin.app.DONE"
        const val ACTION_RELOAD = "com.keyskin.app.RELOAD"
        const val ACTION_PAUSE = "com.keyskin.app.PAUSE"
        const val ACTION_RESUME = "com.keyskin.app.RESUME"
        const val ACTION_QUIT = "com.keyskin.app.QUIT"

        // 服务状态用内部常量标识，绝不用于展示、也绝不做语言翻译；
        // 展示文案统一走 stateTextLocalized()。这样翻译之后逻辑比较不会断裂。
        const val STATE_STOPPED = "stopped"
        const val STATE_RUNNING = "running"
        const val STATE_PAUSED = "paused"

        /** 服务状态（内部标识）：stopped / running / paused */
        fun stateText(): String {
            val instance = runningInstance ?: return STATE_STOPPED
            // 还没挂上浮层（正在启动 / 正在收窗口）的实例同样不算在跑；
            // 但「暂停」本来就是撤掉浮层、只留前台服务，paused 时不能按这条判成未启动
            if (instance.overlayView == null && !instance.paused) return STATE_STOPPED
            return if (instance.paused) STATE_PAUSED else STATE_RUNNING
        }

        /** 服务状态的展示文案（按当前语言翻译） */
        fun stateTextLocalized(): String = when (stateText()) {
            STATE_RUNNING -> com.keyskin.app.data.I18n.t("运行中")
            STATE_PAUSED -> com.keyskin.app.data.I18n.t("已暂停")
            else -> com.keyskin.app.data.I18n.t("未启动")
        }

        private const val CHANNEL_ID = "keyskin_overlay"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        private var runningInstance: OverlayService? = null

        /** 配置变了以后刷新浮层 */
        fun reload() {
            val live = runningInstance ?: return
            live.refreshOverlay()
        }

        private val reloadHandler: Handler by lazy { Handler(Looper.getMainLooper()) }
        private var reloadPending = false
        private val reloadTask = Runnable {
            reloadPending = false
            reload()
        }

        /**
         * 开关类改动专用：把 160ms 内的多次刷新合并成一次，并且推到控件动画播完之后再做。
         * 重建浮层窗口（WindowManager 增删 view）在主线程上要几十毫秒，
         * 同步跑会把开关的滑块动画整段吃掉，看起来就是“点一下直接跳”。
         */
        fun reloadSmooth() {
            if (reloadPending) return
            reloadPending = true
            reloadHandler.postDelayed(reloadTask, 160)
        }

        /** 立刻执行挂起的平滑刷新（退出/关服务等场景用，避免延迟回调落在已销毁的实例上） */
        fun reloadSmoothNow() {
            if (!reloadPending) return
            reloadHandler.removeCallbacks(reloadTask)
            reloadPending = false
            reload()
        }

        /** 云键自己是不是在前台（勾了「在云键内不显示按键」时按这个隐藏/恢复浮层） */
        fun appForeground(visible: Boolean) {
            runningInstance?.setAppForeground(visible)
        }

        /** 只重画内容、不重建触摸层：按下瞬间让按键立刻消失，又不会把正在接收手指的那层拆掉 */
        fun reloadItemsOnly() {
            runningInstance?.refreshItemsOnly()
        }

        /**
         * 拖「整体缩放 / 整体透明度」滑条时的实时通道：只改两个字段 + 重绘，
         * 不重新读配置、不清图片缓存、不重建触摸层窗口（那三样每格一次就会卡成幻灯片）。
         * 触摸层的对齐交给防抖后的 rebuildTouchWindows。
         */
        fun applyGlobalLive(scale: Float, opacity: Float) {
            runningInstance?.applyGlobalLive(scale, opacity)
        }

        /**
         * 滑条松手（或数字输入框确定）：把最后一格立刻落地并只把触摸层对齐。
         *
         * 这里以前走的是 reloadSmooth() → 全量 refreshOverlay：重读配置 JSON、
         * 清空图片缓存重新解码全部图、再增删所有触摸层窗口，主线程一停就是上百毫秒，
         * 松手后想马上再抓把手会明显“卡住等它渲完”。缩放 / 透明度只改两个字段，
         * 全量 reload 纯属浪费，这里换成轻量收尾。
         */
        fun applyGlobalFinal(scale: Float, opacity: Float) {
            runningInstance?.finalizeGlobalLive(scale, opacity)
        }

        fun isRunning(): Boolean = runningInstance?.hasOverlay() == true

        /** 关闭并退出：服务在跑就让服务收尾，没跑就直接把进程收掉 */
        fun quit(context: Context) {
            if (runningInstance == null) {
                android.os.Process.killProcess(android.os.Process.myPid())
                return
            }
            val intent = Intent(context, OverlayService::class.java).setAction(ACTION_QUIT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private fun hasOverlay(): Boolean = overlayView != null

    private lateinit var windowManager: WindowManager
    private lateinit var store: KeyStore

    private var overlayView: OverlayView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var editMode = false
    internal var paused = false

    private var foregroundStarted = false
    private val touchWindows = HashMap<String, View>()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        com.keyskin.app.data.AppLog.i("Overlay", "服务创建")
        // 注入进程自动补抬（抖动/异常）时，把浮层的按下态一起撤掉，避免“松手了还亮着”
        RootInjector.onAutoRelease = {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                overlayView?.clearTouchPress()
            }
            KeyInjector.allReleased()
        }
        runningInstance = this
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        store = KeyStore(this)
        createChannel()
        // 先按配置决定走 root 还是 Shizuku，再把注入进程拉起来
        Shell.sync(this)
        runCatching { RootInjector.warmUp(this) }

        // 打字（软键盘）状态监听
        TypingState.addListener(typingListener)

        // 熄屏 / 解锁时把按住的键全部松开：屏幕一黑就没有手指了，绝不能留一个悬空的 DOWN
        screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF,
                    Intent.ACTION_USER_PRESENT,
                    -> {
                        runCatching { KeyInjector.releaseAll(this@OverlayService) }
                        Haptics.stopAll()
                    }
                }
            }
        }.also { receiver ->
            registerReceiver(
                receiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_USER_PRESENT)
                },
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foregroundStarted) {
            startForeground(NOTIFICATION_ID, buildNotification())
            foregroundStarted = true
        }

        when (intent?.action) {
            ACTION_SHOW -> {
                com.keyskin.app.data.AppLog.i("Overlay", "指令：显示浮层")
                paused = false
                showOverlay()
                updateNotification()
                applyOrientationRule()
            }
            ACTION_HIDE -> {
                com.keyskin.app.data.AppLog.i("Overlay", "指令：隐藏并停止")
                hideOverlay()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                }
                stopSelf()
            }
            ACTION_PAUSE -> {
                com.keyskin.app.data.AppLog.i("Overlay", "指令：暂停" + if (autoPaused) "（自动）" else "")
                autoPaused = false
                typingPaused = false
                pauseService()
            }
            ACTION_RESUME -> {
                com.keyskin.app.data.AppLog.i("Overlay", "指令：恢复")
                autoPaused = false
                typingPaused = false
                paused = false
                showOverlay()
                updateNotification()
            }
            ACTION_EDIT -> setEditMode(true)
            ACTION_DONE -> setEditMode(false)
            ACTION_RELOAD -> {
                refreshOverlay()
                applyOrientationRule()
            }
            ACTION_QUIT -> {
                quitEverything()
                return START_NOT_STICKY
            }
            else -> showOverlay()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private var screenReceiver: BroadcastReceiver? = null

    /** 竖屏自动暂停标记：只有它暂停的，转回横屏才自动恢复 */
    private var autoPaused = false

    /** 打字（软键盘弹出）自动暂停标记：只有它暂停的，键盘收回才自动恢复 */
    private var typingPaused = false

    /** 软键盘显示状态变化时回调（无障碍服务在另一条线程里发出来的） */
    private val typingListener: (Boolean) -> Unit = { visible -> onTypingChanged(visible) }

    private fun onTypingChanged(visible: Boolean) {
        if (!store.pauseOnTyping) {
            typingPaused = false
            return
        }
        if (visible) {
            // 只有在正常显示中才由“打字”接管暂停；已经被竖屏或手动暂停的，不去碰
            if (!paused && overlayView != null && !editMode) {
                typingPaused = true
                com.keyskin.app.data.AppLog.i("Overlay", "键盘弹出，暂停浮层")
                pauseService()
            }
        } else {
            if (!typingPaused) return
            typingPaused = false
            com.keyskin.app.data.AppLog.i("Overlay", "键盘收回，尝试恢复")
            resumeIfAllowed()
        }
    }

    /** 只有在没有别的暂停理由（竖屏规则）时才真的恢复浮层 */
    private fun resumeIfAllowed() {
        if (autoPaused) {
            com.keyskin.app.data.AppLog.i("Overlay", "仍被竖屏暂停压着，保持暂停")
            return
        }
        // 现在还在竖屏、且开了竖屏暂停：保持不显示，并把标记补上
        if (store.pauseInPortrait && isPortrait()) {
            autoPaused = true
            com.keyskin.app.data.AppLog.i("Overlay", "当前是竖屏且开了竖屏暂停，保持暂停")
            return
        }
        paused = false
        showOverlay()
        updateNotification()
    }

    private fun isPortrait(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT



    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientationRule()
    }

    private fun applyOrientationRule() {
        if (!store.pauseInPortrait) {
            if (autoPaused) {
                autoPaused = false
                paused = false
                showOverlay()
                updateNotification()
            }
            return
        }
        val portrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        if (portrait && !paused) {
            autoPaused = true
            pauseService()
        } else if (!portrait && autoPaused) {
            autoPaused = false
            // 键盘还弹着（正在打字）就先不恢复，等键盘收回再说
            if (typingPaused) return
            paused = false
            showOverlay()
            updateNotification()
        }
    }

    override fun onDestroy() {
        screenReceiver?.let { runCatching { unregisterReceiver(it) } }
        screenReceiver = null
        TypingState.removeListener(typingListener)
        // 停服务就退干净：先把功能操作造成的“停用 / 隐身”原样恢复回去，
        // 再抬起还按着的键，这样下次打开时按键的启用状态和按钮图案是一致的。
        runCatching { KeyInjector.restoreAllFunctions(this) }
        // 关浮层时把还按着的键全部抬起，避免系统里卡住一个按下的键
        runCatching { KeyInjector.releaseAll(this) }
        clearTouchWindows()
        overlayView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        overlayView = null
        layoutParams = null
        runningInstance = null
        super.onDestroy()
    }

    /** 拖动过程中被要求的重载：等手指抬起、位置存盘后再做，否则会被旧位置顶回去 */
    private var pendingReload = false

    // 拖动中的最新目标值：滑条划得再快也只认最后一个，中间那些帧直接丢掉
    private var liveScaleTarget = 1f
    private var liveOpacityTarget = 1f
    private var liveApplyPending = false
    private var lastLiveApplyAt = 0L

    /** 拖动中浮层的刷新上限（约 12 帧/秒）：滑条优先，按键自己慢慢追上来 */
    private val liveApplyTask = Runnable {
        liveApplyPending = false
        lastLiveApplyAt = android.os.SystemClock.uptimeMillis()
        applyGlobalLiveNow(liveScaleTarget, liveOpacityTarget)
    }

    /**
     * 滑条拖动中的实时刷新（见 [applyGlobalLive]）。
     * 和滑条在同一个主线程上，所以这里必须限速：如果每个事件都立刻重绘浮层，
     * 滑条自己的帧就被抢光，划快一点就卡。这里用「最新值覆盖 + 80ms 节流」，
     * 滑条永远只做一次文本更新，浮层按自己的节奏追上去。
     */
    private fun applyGlobalLive(scale: Float, opacity: Float) {
        liveScaleTarget = scale
        liveOpacityTarget = opacity
        if (liveApplyPending) return
        val wait = (lastLiveApplyAt + 80L - android.os.SystemClock.uptimeMillis()).coerceIn(0L, 80L)
        liveApplyPending = true
        mainHandler.postDelayed(liveApplyTask, wait)
    }

    /** 松手收尾：立刻应用最后一格目标值，只把触摸层对齐，不做全量 reload */
    private fun finalizeGlobalLive(scale: Float, opacity: Float) {
        mainHandler.removeCallbacks(liveApplyTask)
        liveApplyPending = false
        liveScaleTarget = scale
        liveOpacityTarget = opacity
        // 松手后对齐得快一点（80ms），而且现在是对齐是用 updateViewLayout，代价很低
        applyGlobalLiveNow(scale, opacity, rebuildDelay = 80L)
    }

    private fun applyGlobalLiveNow(scale: Float, opacity: Float, rebuildDelay: Long = 260L) {
        val view = overlayView
        if (view != null) {
            view.globalScale = scale
            view.globalOpacity = opacity
            view.invalidateItems()
        }
        // 触摸层的位置跟缩放绑定，但重建窗口很贵（每个键都要增删一次 WindowManager 窗口），
        // 快拖时如果每次停顿都重建，拖动过程本身就会一顿一顿。
        // 这里做成「真正的防抖」：每次事件都把计时重置，只在彻底停手 260ms 后统一重建一次。
        mainHandler.removeCallbacks(liveRebuildTask)
        mainHandler.postDelayed(liveRebuildTask, rebuildDelay)
    }

    private var liveRebuildPending = false
    private val liveRebuildTask = Runnable {
        liveRebuildPending = false
        if (overlayView != null && !editMode) rebuildTouchWindows()
        updateNotification()
    }

    private fun refreshItemsOnly() {
        // 完整刷新前先把挂起的节流任务丢掉，避免旧值晚到一步盖掉新值
        mainHandler.removeCallbacks(liveApplyTask)
        liveApplyPending = false
        val view = overlayView ?: return
        if (view.isDragging) {
            pendingReload = true
            return
        }
        view.load()
        updateNotification()
        // 手指抬起后再把触摸层对齐一次（晚一点，避免打断当前手势）
        mainHandler.postDelayed({ if (!view.isDragging) rebuildTouchWindows() }, 600)
    }

    private fun refreshOverlay() {
        mainHandler.removeCallbacks(liveApplyTask)
        liveApplyPending = false
        val view = overlayView
        if (view != null && view.isDragging) {
            pendingReload = true
            return
        }
        runCatching { KeyInjector.releaseAll(this) }
        overlayView?.load()
        rebuildTouchWindows()
        updateNotification()
    }

    // ---------------- 浮层 ----------------

    /** 云键自己的界面是否在前台 */
    private var appInForeground = false

    private fun setAppForeground(visible: Boolean) {
        appInForeground = visible
        if (!store.hideInApp) return
        if (appInForeground) {
            if (overlayView != null) hideOverlay()
        } else if (overlayView == null && !paused) {
            showOverlay()
        }
    }

    private fun showOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            Toasts.show(this, I18n.t("还没有悬浮窗权限，请先在 App 首页授权"), true)
            stopSelf()
            return
        }

        if (overlayView != null) {
            overlayView?.load()
            rebuildTouchWindows()
            return
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            flagsFor(false),
            PixelFormat.TRANSLUCENT,
        )
        params.gravity = Gravity.TOP or Gravity.START
        allowIntoCutout(params)

        val view = OverlayView(this, store)
        // 尺寸确定后才知道每个键在屏幕上的位置，这时再挂触摸层
        view.onLayoutReady = { rebuildTouchWindows() }
        windowManager.addView(view, params)

        overlayView = view
        layoutParams = params
        updateNotification()
    }

    private fun hideOverlay() {
        Haptics.stopAll()
        runCatching { KeyInjector.releaseAll(this) }
        clearTouchWindows()
        overlayView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        overlayView = null
        layoutParams = null
        editMode = false
    }

    /** 暂停：只撤掉浮层，前台服务和通知都留着，点“恢复”即可原样回来 */
    private fun pauseService() {
        paused = true
        hideOverlay()
        updateNotification()
    }

    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    /**
     * 平时不可触摸（点击穿透）；编辑模式下才接管触摸。
     * FLAG_LAYOUT_NO_LIMITS 让浮层坐标与整块屏幕对齐，触摸层才能精确盖在图案上；
     * FLAG_LAYOUT_IN_SCREEN 让系统忽略状态栏/导航栏这些「装饰」，窗口始终按整块屏幕摆放——
     * 少了它，下拉状态栏那一刻系统会把窗口整体下沉一个状态栏的高度，屏幕上的按键就跟着往下跳。
     */
    private fun flagsFor(touchable: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            // 服务窗口默认是软件绘制：整屏 1080p 软件画布上每帧重画十几张缩放位图，
            // 拖动缩放 / 透明度时就会发毛。开硬件加速后交给 GPU 合成，明显跟手
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (!touchable) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return flags
    }

    private fun setEditMode(enabled: Boolean) {
        val view = overlayView
        val params = layoutParams
        if (view == null || params == null) {
            editMode = false
            Toasts.show(this, I18n.t("浮层还没显示，先点“显示浮层”"))
            return
        }

        editMode = enabled
        params.flags = flagsFor(enabled)
        windowManager.updateViewLayout(view, params)
        view.editMode = enabled
        if (enabled) clearTouchWindows() else rebuildTouchWindows()
        updateNotification()
    }

    // ---------------- 触摸层（可选功能） ----------------

    /** 按每个键自己的开关决定要不要盖触摸层（单键可覆盖主页总控） */
    private fun rebuildTouchWindows() {
        val view = overlayView ?: return
        // 手指正压在某颗键上时不动窗口：移除正在接收触摸的 View 会直接崩
        if (view.isDragging) return
        if (editMode) {
            clearTouchWindows()
            return
        }

        val wanted = view.itemRects().toMap()
        // 先把已经不需要的（键被删 / 被停用 / 关掉触摸层）收掉，只收这一部分。
        // 判据必须带 needsCatcher：itemRects() 返回的是全部按键，键被「停用」之后 uid 仍在
        // wanted 里，于是触摸窗口一直留着 —— 看不见，却继续把那一小块点击吃掉。
        touchWindows.keys.filter { uid ->
            val item = view.itemByUid(uid)
            item == null || !wanted.containsKey(uid) || !view.needsCatcher(item)
        }.forEach { uid ->
            touchWindows.remove(uid)?.let { runCatching { windowManager.removeView(it) } }
        }

        wanted.forEach { (uid, rect) ->
            val item = view.itemByUid(uid) ?: return@forEach
            if (!view.needsCatcher(item)) return@forEach

            val width = rect.width().toInt()
            val height = rect.height().toInt()
            if (width <= 1 || height <= 1) return@forEach

            // 已经有一颗同 uid 的触摸层：只改尺寸和位置（一次 updateViewLayout），
            // 不再「全删再全加」，松手后对齐触摸层的代价从每键两次窗口调用降到一次
            touchWindows[uid]?.let { existing ->
                val params = existing.layoutParams as? WindowManager.LayoutParams
                if (params != null) {
                    params.width = width
                    params.height = height
                    params.x = rect.left.toInt()
                    params.y = rect.top.toInt()
                    runCatching { windowManager.updateViewLayout(existing, params) }
                    return@forEach
                }
            }

            val catcher = TouchCatcherView(
                this,
                uid,
                view,
                object : TouchCatcherView.Callbacks {
                    override fun onDragStart(uid: String) {
                        view.onDragStarted(uid)
                    }

                    override fun onDragMove(uid: String, dx: Float, dy: Float) {
                        view.moveItemByPixels(uid, dx, dy)
                        realignCatcher(uid)
                    }

                    override fun onDragEnd(uid: String) {
                        view.persistNow()
                        view.onDragFinished()
                        // 手指抬起后再重建，避免在触摸分发过程中移除正在处理的 View
                        mainHandler.post {
                            rebuildTouchWindows()
                            if (pendingReload) {
                                pendingReload = false
                                refreshOverlay()
                            }
                        }
                    }
                },
            )
            val params = WindowManager.LayoutParams(
                width,
                height,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            )
            params.gravity = Gravity.TOP or Gravity.START
            allowIntoCutout(params)
            params.x = rect.left.toInt()
            params.y = rect.top.toInt()

            runCatching { windowManager.addView(catcher, params) }
                .onSuccess { touchWindows[uid] = catcher }
        }
    }

    private fun clearTouchWindows() {
        touchWindows.values.forEach { catcher ->
            runCatching { windowManager.removeView(catcher) }
        }
        touchWindows.clear()
        overlayView?.clearTouchPress()
    }

    /**
     * 允许浮层铺进刘海/挖孔区域。
     * 不设的话，横屏时系统会把窗口整体躲开侧边刘海（刘海在右就往左缩），
     * 于是同一套坐标在两边的横屏里落点不一样。设为 ALWAYS 后窗口始终占满整块屏幕，
     * 位置只跟屏幕尺寸有关，跟刘海在哪边无关。
     */
    private fun allowIntoCutout(params: WindowManager.LayoutParams) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    }

    /** 拖动时让触摸层跟着按键一起走 */
    private fun realignCatcher(uid: String) {
        val catcher = touchWindows[uid] ?: return
        val rect = overlayView?.itemRect(uid) ?: return
        val params = catcher.layoutParams as? WindowManager.LayoutParams ?: return
        params.x = rect.left.toInt()
        params.y = rect.top.toInt()
        runCatching { windowManager.updateViewLayout(catcher, params) }
    }

    // ---------------- 通知 ----------------

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                I18n.t("云键浮层"),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { setShowBadge(false) }
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    private fun pending(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, OverlayService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** 停掉所有东西：浮层、注入进程、通知，然后退出整个 App */
    private fun quitEverything() {
        paused = true
        runCatching { hideOverlay() }
        runCatching { RootInjector.stop() }
        runCatching {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIFICATION_ID)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
        android.os.Handler(mainLooper).postDelayed({
            android.os.Process.killProcess(android.os.Process.myPid())
        }, 300)
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_keyskin)
            .setContentTitle(com.keyskin.app.data.I18n.t("云键"))
            .setContentText(
                when {
                    paused -> com.keyskin.app.data.I18n.t("已暂停（点“恢复服务”继续）")
                    editMode -> com.keyskin.app.data.I18n.t("编辑模式：拖动/缩放手柄，长按切换锁定")
                    else -> com.keyskin.app.data.I18n.t("浮层运行中")
                },
            )
            .setOngoing(true)
            .setContentIntent(contentIntent)

        if (paused) {
            builder.addAction(NotificationCompat.Action(0, I18n.t("恢复服务"), pending(ACTION_RESUME, 14)))
        } else {
            val editAction = if (editMode) {
                NotificationCompat.Action(0, I18n.t("完成编辑"), pending(ACTION_DONE, 11))
            } else {
                NotificationCompat.Action(0, I18n.t("编辑布局"), pending(ACTION_EDIT, 12))
            }
            builder.addAction(editAction)
            builder.addAction(NotificationCompat.Action(0, I18n.t("暂停服务"), pending(ACTION_PAUSE, 15)))
        }
        builder.addAction(NotificationCompat.Action(0, I18n.t("关闭并退出"), pending(ACTION_QUIT, 17)))

        return builder.build()
    }

    private fun updateNotification() {
        if (!foregroundStarted) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification())
    }
}
